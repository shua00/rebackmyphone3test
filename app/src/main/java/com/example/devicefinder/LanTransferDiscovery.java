package com.example.devicefinder;

import android.content.Context;
import android.content.Intent;
import android.net.Network;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Independent, unauthenticated LAN candidate discovery for file transfer.
 * Packets contain identity/address hints only; the TCP mutual-authentication handshake remains
 * the sole authority for peer identity and authorization.
 */
public final class LanTransferDiscovery implements AutoCloseable {
    public interface PortProvider { int getListeningPort(); }
    public interface SnapshotGuard { boolean isCurrent(); }
    public interface BeaconDispatcher {
        void send(LanPathVersion version, LanPathResourceOwner owner, DatagramSocket socket,
                DatagramPacket packet, SnapshotGuard snapshotGuard) throws IOException;
    }

    public static final int UDP_PORT = 38472;
    private static final String MAGIC = "LTFD1";
    // Small periodic beacons refresh candidate leases without high-frequency LAN scanning or port sweeps.
    private static final long BEACON_INTERVAL_MS = 15_000L;
    static final long MIN_BEACON_INTERVAL_MS = 1_000L;
    private final Context context;
    private static final class PathSnapshot {
        final LanNetworkPath path;
        final Inet4Address localAddress;
        final Inet4Address broadcastAddress;
        final String fingerprint;
        PathSnapshot(LanNetworkPath path, String fingerprint) {
            this.path = path;
            this.localAddress = path.localAddress;
            this.broadcastAddress = path.broadcastAddress;
            this.fingerprint = fingerprint;
        }
    }

    private volatile PathSnapshot pathSnapshot;
    private final String localPeerId;
    private final PortProvider portProvider;
    private final LanPathResourceOwner pathOwner;
    private final BeaconDispatcher beaconDispatcher;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicLong lastBeaconAtMs =
            new java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE);
    // Explicit refresh is independent from periodic beacon timing, but still bounded.
    private final java.util.concurrent.atomic.AtomicLong lastManualBeaconAtMs =
            new java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE);
    private volatile DatagramSocket receiver;
    private volatile Thread thread;

    /** Compatibility constructor for callers that have not yet supplied a full path snapshot. */
    public LanTransferDiscovery(Context context, Network network, String localPeerId,
            Inet4Address localAddress, Inet4Address broadcastAddress,
            String networkFingerprint, PortProvider portProvider) {
        this(context, legacyPath(network, localAddress, broadcastAddress), localPeerId,
                localAddress, broadcastAddress, networkFingerprint, portProvider);
    }

    public LanTransferDiscovery(Context context, LanNetworkPath networkPath, String localPeerId,
            Inet4Address localAddress, Inet4Address broadcastAddress,
            String networkFingerprint, PortProvider portProvider) {
        this(context, networkPath, localPeerId, localAddress, broadcastAddress,
                networkFingerprint, portProvider, null, null);
    }

    public LanTransferDiscovery(Context context, LanNetworkPath networkPath, String localPeerId,
            Inet4Address localAddress, Inet4Address broadcastAddress,
            String networkFingerprint, PortProvider portProvider, LanPathResourceOwner pathOwner) {
        this(context, networkPath, localPeerId, localAddress, broadcastAddress,
                networkFingerprint, portProvider, pathOwner, null);
    }

    public LanTransferDiscovery(Context context, LanNetworkPath networkPath, String localPeerId,
            Inet4Address localAddress, Inet4Address broadcastAddress,
            String networkFingerprint, PortProvider portProvider, LanPathResourceOwner pathOwner,
            BeaconDispatcher beaconDispatcher) {
        if (context == null || networkPath == null
                || (networkPath.kind == LanNetworkPath.Kind.ANDROID_NETWORK && networkPath.network == null)
                || localPeerId == null || !localPeerId.matches("[A-Za-z0-9._:-]{1,128}")
                || localAddress == null || !localAddress.equals(networkPath.localAddress)
                || broadcastAddress == null || !broadcastAddress.equals(networkPath.broadcastAddress)
                || networkFingerprint == null || networkFingerprint.isEmpty()
                || portProvider == null
                || (pathOwner != null && beaconDispatcher == null)
                || (pathOwner != null && (!pathOwner.isActive()
                    || !pathOwner.pathVersion().pathIdentity.equals(networkPath.identity())))) {
            throw new IllegalArgumentException("Discovery requires a concrete selected LAN interface path");
        }
        this.context = context.getApplicationContext();
        this.pathSnapshot = new PathSnapshot(networkPath, networkFingerprint);
        this.localPeerId = localPeerId;
        this.portProvider = portProvider;
        this.pathOwner = pathOwner;
        this.beaconDispatcher = beaconDispatcher;
    }

    public LanPathResourceOwner pathOwner() { return pathOwner; }
    public LanPathVersion pathVersion() { return pathOwner == null ? null : pathOwner.pathVersion(); }
    public String snapshotFingerprint() { return pathSnapshot.fingerprint; }
    private boolean ownerActive() { return pathOwner == null || pathOwner.isActive(); }

    /** Update dynamic LinkProperties without replacing the wildcard UDP receive socket. */
    public synchronized void updatePathSnapshot(LanNetworkPath path, String fingerprint) {
        if (closed.get() || !ownerActive() || path == null || fingerprint == null
                || fingerprint.isEmpty()
                || !pathSnapshot.path.identity().equals(path.identity())
                || (pathOwner != null && !pathOwner.pathVersion().pathIdentity.equals(path.identity()))
                || path.broadcastAddress == null) {
            throw new IllegalStateException("Discovery path snapshot cannot be updated for this owner");
        }
        pathSnapshot = new PathSnapshot(path, fingerprint);
    }

    private static LanNetworkPath legacyPath(Network network, Inet4Address localAddress,
            Inet4Address broadcastAddress) {
        return LanNetworkPath.fromAndroidNetwork(network, "legacy-network", localAddress,
                32, broadcastAddress);
    }

    public synchronized void start() throws IOException {
        if (closed.get() || !ownerActive())
            throw new IllegalStateException("Discovery is closed or path owner revoked");
        if (thread != null) return;
        DatagramSocket socket = new DatagramSocket(null);
        boolean ready = false;
        try {
            socket.setReuseAddress(true);
            socket.setBroadcast(true);
            PathSnapshot snapshot = pathSnapshot;
            if (snapshot.path.kind == LanNetworkPath.Kind.ANDROID_NETWORK) {
                LanSocketBinding.bindDatagramSocket(snapshot.path, socket);
            }
            // Receive on the wildcard port so directed-broadcast packets are delivered.
            // AP candidates have no Network handle: inbound beacons are filtered to this
            // exact selected subnet in acceptCandidate(), while outgoing beacons bind
            // their source address before sending.
            socket.bind(new InetSocketAddress(UDP_PORT));
            socket.setSoTimeout(1000);
            if (closed.get() || !ownerActive())
                throw new java.net.SocketException("Discovery path owner revoked during bind");
            receiver = socket;
            Thread worker = new Thread(this::runLoop, "LanTransfer-Discovery");
            worker.setDaemon(true);
            thread = worker;
            worker.start();
            if (closed.get() || !ownerActive())
                throw new java.net.SocketException("Discovery path owner revoked during start");
            ready = true;
        } finally {
            if (!ready) socket.close();
        }
    }

    public boolean isRunning() { return !closed.get() && ownerActive() && thread != null && thread.isAlive(); }

    /** Request an immediate bounded beacon after an explicit user refresh. */
    public void announceNow() {
        if (!closed.get() && ownerActive() && isRunning()) announce(true);
    }

    private void runLoop() {
        long nextBeaconAt = 0L;
        byte[] buffer = new byte[256];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        try {
            while (!closed.get() && ownerActive()) {
                long now = android.os.SystemClock.elapsedRealtime();
                if (now >= nextBeaconAt) {
                    announce(false);
                    nextBeaconAt = now + BEACON_INTERVAL_MS;
                }
                try {
                    packet.setLength(buffer.length);
                    receiver.receive(packet);
                    if (closed.get()) break;
                    acceptCandidate(packet);
                } catch (java.net.SocketTimeoutException timeout) {
                    // Bounded wait lets close() stop the receiver promptly.
                }
            }
        } catch (IOException failure) {
            if (!closed.get()) {
                android.util.Log.w("LanTransferDiscovery",
                        "Independent discovery stopped: " + failure.getClass().getSimpleName());
            }
        } finally {
            DatagramSocket current = receiver;
            if (current != null) current.close();
        }
    }

    static boolean claimBeaconSlot(java.util.concurrent.atomic.AtomicLong lastBeaconAtMs,
            long nowElapsedMs) {
        while (true) {
            long previous = lastBeaconAtMs.get();
            if (previous != Long.MIN_VALUE && nowElapsedMs - previous < MIN_BEACON_INTERVAL_MS) return false;
            if (lastBeaconAtMs.compareAndSet(previous, nowElapsedMs)) return true;
        }
    }

    static boolean claimBeaconSlot(java.util.concurrent.atomic.AtomicLong periodic,
            java.util.concurrent.atomic.AtomicLong manual, boolean userRequested, long nowElapsedMs) {
        return claimBeaconSlot(userRequested ? manual : periodic, nowElapsedMs);
    }

    static final class Beacon {
        final String peerId;
        final int filePort;
        final int pairingPort;
        Beacon(String peerId, int filePort, int pairingPort) {
            this.peerId = peerId; this.filePort = filePort; this.pairingPort = pairingPort;
        }
    }

    /** Strict parser shared by the socket receiver and protocol unit tests. */
    static Beacon parseBeacon(String message, String localPeerId) {
        if (message == null || message.length() < 8 || message.length() > 200
                || localPeerId == null) return null;
        String[] fields = message.split("\\|", -1);
        if ((fields.length != 3 && fields.length != 4) || !MAGIC.equals(fields[0])
                || !fields[1].matches("[A-Za-z0-9._:-]{1,128}")
                || localPeerId.equals(fields[1])) return null;
        try {
            int filePort = Integer.parseInt(fields[2]);
            int pairingPort = fields.length == 4 ? Integer.parseInt(fields[3])
                    : LanTransferPairingControlProtocol.DEFAULT_PORT;
            if (filePort < 0 || filePort > 65535 || pairingPort < 1 || pairingPort > 65535) return null;
            return new Beacon(fields[1], filePort, pairingPort);
        } catch (NumberFormatException invalid) { return null; }
    }

    private void announce(boolean userRequested) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (closed.get() || !ownerActive()
                || !claimBeaconSlot(lastBeaconAtMs, lastManualBeaconAtMs, userRequested, now)) return;

        int port;
        try { port = portProvider.getListeningPort(); }
        catch (RuntimeException unavailable) { port = 0; }
        if (port < 0 || port > 65535) port = 0;
        byte[] payload = (MAGIC + "|" + localPeerId + "|" + port + "|"
                + LanTransferPairingControlProtocol.DEFAULT_PORT)
                .getBytes(StandardCharsets.US_ASCII);
        PathSnapshot snapshot = pathSnapshot;
        DatagramSocket sender = null;
        try {
            sender = new DatagramSocket(null);
            sender.setBroadcast(true);
            LanSocketBinding.bindDatagramSocket(snapshot.path, sender);
            DatagramPacket packet = new DatagramPacket(payload, payload.length,
                    snapshot.broadcastAddress, UDP_PORT);
            if (pathOwner != null) {
                BeaconDispatcher dispatcher = beaconDispatcher;
                if (dispatcher == null) throw new java.net.SocketException(
                        "Owned discovery requires a Gate-authorized beacon dispatcher");
                dispatcher.send(pathOwner.pathVersion(), pathOwner, sender, packet,
                        () -> !closed.get() && ownerActive() && pathSnapshot == snapshot);
            } else {
                // Compatibility-only legacy instance without a Path Owner; production instances are gated.
                sender.send(packet);
            }
            android.util.Log.d("LanTransferDiscovery", "Beacon sent peer=" + localPeerId
                    + " filePort=" + port + " pairingPort="
                    + LanTransferPairingControlProtocol.DEFAULT_PORT);
        } catch (IOException | RuntimeException failure) {
            if (!closed.get()) android.util.Log.d("LanTransferDiscovery",
                    "Beacon unavailable: " + failure.getClass().getSimpleName());
        } finally {
            if (sender != null) sender.close();
        }
    }

    static boolean isOnSelectedSubnet(LanNetworkPath path, InetAddress remoteAddress) {
        return path != null && remoteAddress instanceof Inet4Address
                && !remoteAddress.isLoopbackAddress()
                && LanTransferIpv4Subnet.contains(path.localAddress, path.prefixLength,
                        (Inet4Address) remoteAddress);
    }

    private void acceptCandidate(DatagramPacket packet) {
        PathSnapshot snapshot = pathSnapshot;
        if (closed.get() || !ownerActive()
                || !(packet.getAddress() instanceof Inet4Address)
                || packet.getAddress().equals(snapshot.localAddress)
                || packet.getLength() < 8 || packet.getLength() > 200) return;
        String raw = new String(packet.getData(), packet.getOffset(),
                packet.getLength(), StandardCharsets.US_ASCII);
        Beacon beacon = parseBeacon(raw, localPeerId);
        if (beacon == null) return;
        if (!isOnSelectedSubnet(snapshot.path, packet.getAddress()) || closed.get() || !ownerActive()) {
            FileLogger.log(context, "LAN_TRANSFER", "Discovery candidate rejected subnet peer="
                    + beacon.peerId + " source=" + packet.getAddress().getHostAddress()
                    + " path=" + snapshot.fingerprint);
            return;
        }
        recordBeaconCandidate(context, packet, localPeerId, snapshot.fingerprint,
                System.currentTimeMillis());
    }

    /** Packet-to-directory boundary shared with the real UDP socket integration test. */
    static boolean recordBeaconCandidate(Context context, DatagramPacket packet,
            String localPeerId, String networkFingerprint, long nowWallTimeMs) {
        if (context == null || packet == null || !(packet.getAddress() instanceof Inet4Address)
                || packet.getLength() < 8 || packet.getLength() > 200
                || networkFingerprint == null || networkFingerprint.isEmpty() || nowWallTimeMs <= 0L)
            return false;
        String message = new String(packet.getData(), packet.getOffset(),
                packet.getLength(), StandardCharsets.US_ASCII);
        Beacon beacon = parseBeacon(message, localPeerId);
        if (beacon == null) return false;
        try {
            String host = packet.getAddress().getHostAddress();
            LanTransferPeerDirectory.recordFileDiscoveryCandidate(context, beacon.peerId,
                    host, beacon.filePort, beacon.pairingPort, networkFingerprint, nowWallTimeMs);
            FileLogger.log(context, "LAN_TRANSFER", "Discovery candidate accepted peer="
                    + beacon.peerId + " endpoint=" + host + ":" + beacon.filePort
                    + " path=" + networkFingerprint);
            android.util.Log.d("LanTransferDiscovery", "Candidate received peer=" + beacon.peerId
                    + " endpoint=" + host + ":" + beacon.filePort
                    + " pairingPort=" + beacon.pairingPort);
            context.sendBroadcast(new Intent("ACTION_LAN_TRANSFER_PEERS_UPDATED")
                    .setPackage(context.getPackageName()));
            return true;
        } catch (RuntimeException invalid) {
            // A malformed discovery hint is disposable and never changes authentication state.
            return false;
        }
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        if (pathOwner != null) pathOwner.revoke();
        DatagramSocket current = receiver;
        if (current != null) current.close();
        Thread worker = thread;
        if (worker != null && worker != Thread.currentThread()) {
            try { worker.join(1500L); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
    }
}

package com.example.devicefinder;

import android.net.Network;
import android.net.NetworkCapabilities;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

/**
 * Immutable description of one local IPv4 LAN path.
 *
 * A path may be backed by an Android Network (normal Wi-Fi client path), or may be only a
 * local-interface candidate (for example, an OEM hotspot AP interface not surfaced as a
 * TRANSPORT_WIFI Network). A candidate is diagnostic/discovery input only; it is NOT proof
 * that sockets can be safely bound to that interface or that peers are reachable.
 */
public final class LanNetworkPath {
    public enum Kind {
        ANDROID_NETWORK,
        LOCAL_INTERFACE_CANDIDATE
    }

    public final Kind kind;
    public final Network network; // null for interfaces not represented by ConnectivityManager
    public final String interfaceName;
    public final Inet4Address localAddress;
    public final int prefixLength;
    public final Inet4Address broadcastAddress;

    private LanNetworkPath(Kind kind, Network network, String interfaceName,
            Inet4Address localAddress, int prefixLength, Inet4Address broadcastAddress) {
        if (kind == null || interfaceName == null || interfaceName.isEmpty()
                || localAddress == null || prefixLength < 1 || prefixLength > 32) {
            throw new IllegalArgumentException("Invalid LAN network path");
        }
        this.kind = kind;
        this.network = network;
        this.interfaceName = interfaceName;
        this.localAddress = localAddress;
        this.prefixLength = prefixLength;
        this.broadcastAddress = broadcastAddress;
    }

    public static LanNetworkPath fromAndroidNetwork(Network network, String interfaceName,
            Inet4Address localAddress, int prefixLength, Inet4Address broadcastAddress) {
        if (network == null) throw new IllegalArgumentException("Android Network is required");
        return new LanNetworkPath(Kind.ANDROID_NETWORK, network, interfaceName,
                localAddress, prefixLength, broadcastAddress);
    }

    static LanNetworkPath localInterfaceCandidate(String interfaceName,
            Inet4Address localAddress, int prefixLength, Inet4Address broadcastAddress) {
        return new LanNetworkPath(Kind.LOCAL_INTERFACE_CANDIDATE, null, interfaceName,
                localAddress, prefixLength, broadcastAddress);
    }

    /**
     * Small injectable boundary around OS interface enumeration. A source must either return
     * a complete interface snapshot or throw; partial results must never be published.
     */
    interface InterfaceSnapshotSource {
        List<InterfaceSnapshot> snapshot() throws SocketException;
    }

    static final class InterfaceAddressSnapshot {
        final Inet4Address address;
        final int prefixLength;
        final Inet4Address broadcastAddress;

        InterfaceAddressSnapshot(Inet4Address address, int prefixLength,
                Inet4Address broadcastAddress) {
            this.address = address;
            this.prefixLength = prefixLength;
            this.broadcastAddress = broadcastAddress;
        }
    }

    static final class InterfaceSnapshot {
        final String name;
        final boolean up;
        final boolean loopback;
        final List<InterfaceAddressSnapshot> addresses;

        InterfaceSnapshot(String name, boolean up, boolean loopback,
                List<InterfaceAddressSnapshot> addresses) {
            this.name = name;
            this.up = up;
            this.loopback = loopback;
            this.addresses = addresses == null ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(addresses));
        }
    }

    private static final InterfaceSnapshotSource SYSTEM_INTERFACE_SOURCE = () -> {
        List<InterfaceSnapshot> snapshots = new ArrayList<>();
        Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        if (interfaces == null) return snapshots;
        while (interfaces.hasMoreElements()) {
            NetworkInterface networkInterface = interfaces.nextElement();
            if (networkInterface == null) continue;
            // Do not turn a transient per-interface inspection failure into an apparently
            // complete snapshot: the interface may be the AP path currently being reconciled.
            final boolean up;
            final boolean loopback;
            try {
                up = networkInterface.isUp();
                loopback = networkInterface.isLoopback();
            } catch (SocketException unavailable) {
                throw new SocketException("Unable to inspect interface "
                        + networkInterface.getName() + ": " + unavailable.getMessage());
            }
            List<InterfaceAddressSnapshot> addresses = new ArrayList<>();
            for (InterfaceAddress entry : networkInterface.getInterfaceAddresses()) {
                if (entry == null || !(entry.getAddress() instanceof Inet4Address)) continue;
                InetAddress rawBroadcast = entry.getBroadcast();
                addresses.add(new InterfaceAddressSnapshot((Inet4Address) entry.getAddress(),
                        entry.getNetworkPrefixLength(),
                        rawBroadcast instanceof Inet4Address ? (Inet4Address) rawBroadcast : null));
            }
            snapshots.add(new InterfaceSnapshot(networkInterface.getName(), up, loopback, addresses));
        }
        return snapshots;
    };

    /** Enumerate active, non-loopback, site-local IPv4 interfaces as candidates only. */
    public static List<LanNetworkPath> enumerateLocalInterfaceCandidates() throws SocketException {
        return enumerateLocalInterfaceCandidates(SYSTEM_INTERFACE_SOURCE);
    }

    /** Package-private injectable overload for deterministic completeness and failure tests. */
    static List<LanNetworkPath> enumerateLocalInterfaceCandidates(InterfaceSnapshotSource source)
            throws SocketException {
        if (source == null) throw new SocketException("Interface snapshot source unavailable");
        List<InterfaceSnapshot> snapshots = source.snapshot();
        if (snapshots == null) throw new SocketException("Interface snapshot is incomplete");
        List<LanNetworkPath> result = new ArrayList<>();
        for (InterfaceSnapshot snapshot : snapshots) {
            if (snapshot == null || snapshot.name == null || snapshot.name.isEmpty())
                throw new SocketException("Interface snapshot contains an unidentified interface");
            if (!snapshot.up || snapshot.loopback) continue;
            for (InterfaceAddressSnapshot entry : snapshot.addresses) {
                if (entry == null || !isUsableLanIpv4(entry.address)) continue;
                if (entry.prefixLength < 1 || entry.prefixLength > 32) continue;
                result.add(localInterfaceCandidate(snapshot.name, entry.address,
                        entry.prefixLength, entry.broadcastAddress));
            }
        }
        return Collections.unmodifiableList(result);
    }

    /** A VPN tunnel must never be treated as a Wi-Fi LAN path, even if Android exposes
     * underlying Wi-Fi transport capabilities on the VPN Network. */
    public static boolean isWifiLanNetwork(NetworkCapabilities capabilities) {
        return capabilities != null && isWifiLanTransport(
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN));
    }

    static boolean isWifiLanTransport(boolean wifiTransport, boolean vpnTransport) {
        return wifiTransport && !vpnTransport;
    }

    /**
     * A local interface already owned by a non-Wi-Fi Android Network must not be
     * reclassified as an unrepresented hotspot/AP candidate. Unknown or non-Wi-Fi
     * Network transports are excluded; only a pure Wi-Fi Network is retained here.
     * This does not classify orphan interfaces that ConnectivityManager does not expose.
     */
    static boolean isExcludedLocalCandidateTransport(boolean wifiTransport,
            boolean cellularTransport, boolean vpnTransport, boolean ethernetTransport,
            boolean bluetoothTransport) {
        return !wifiTransport || cellularTransport || vpnTransport
                || ethernetTransport || bluetoothTransport;
    }

    static boolean isExcludedLocalCandidateNetwork(NetworkCapabilities capabilities) {
        return capabilities == null || isExcludedLocalCandidateTransport(
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH));
    }

    static boolean isUsableLanIpv4(Inet4Address address) {
        return address != null && address.isSiteLocalAddress()
                && !address.isAnyLocalAddress() && !address.isLoopbackAddress()
                && !address.isLinkLocalAddress() && !address.isMulticastAddress();
    }

    /**
     * Stable logical identity for this path within the current service lifetime.
     * Dynamic address, prefix, broadcast and route configuration are deliberately excluded.
     * This identity is not persistent and is not an authentication credential.
     */
    public LanPathIdentity identity() {
        return new LanPathIdentity(kind, network, interfaceName);
    }

    /** Fingerprint of the current immutable path snapshot, including dynamic configuration. */
    public String snapshotFingerprint() {
        return kind.name() + "|"
                + (network == null ? "no-network" : network.toString()) + "|"
                + interfaceName + "|" + localAddress.getHostAddress()
                + "/" + prefixLength + "|"
                + (broadcastAddress == null ? "no-broadcast" : broadcastAddress.getHostAddress());
    }

    /**
     * Compatibility alias for existing diagnostics and resource-reconciliation callers.
     * New code should choose explicitly between identity() and snapshotFingerprint().
     */
    @Deprecated
    public String diagnosticFingerprint() {
        return snapshotFingerprint();
    }

    @Override public String toString() {
        return "LanNetworkPath{" + kind + ", interface=" + interfaceName
                + ", address=" + localAddress.getHostAddress() + "/" + prefixLength
                + ", broadcast=" + (broadcastAddress == null ? "none"
                        : broadcastAddress.getHostAddress()) + "}";
    }
}

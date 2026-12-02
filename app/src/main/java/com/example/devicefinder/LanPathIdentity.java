package com.example.devicefinder;

import android.net.Network;
import java.util.Objects;

/**
 * Logical identity of one local LAN attachment within a service lifetime.
 *
 * Android-backed paths are distinguished by the runtime Network and interface name.
 * Local-interface candidates are distinguished by interface name. Address, prefix,
 * broadcast and route configuration belong to LanNetworkPath snapshots and must not
 * change this identity when a DHCP lease or interface configuration changes.
 *
 * This value is intentionally not persistent across process/service lifetimes and
 * must never be used as peer authentication or as a durable authorization token.
 */
public final class LanPathIdentity {
    public final LanNetworkPath.Kind kind;
    public final Network network;
    public final String interfaceName;

    LanPathIdentity(LanNetworkPath.Kind kind, Network network, String interfaceName) {
        if (kind == null || interfaceName == null || interfaceName.isEmpty()) {
            throw new IllegalArgumentException("Invalid LAN path identity");
        }
        if (kind == LanNetworkPath.Kind.ANDROID_NETWORK && network == null) {
            throw new IllegalArgumentException("Android Network identity requires a Network");
        }
        if (kind == LanNetworkPath.Kind.LOCAL_INTERFACE_CANDIDATE && network != null) {
            throw new IllegalArgumentException("Local interface identity cannot contain a Network");
        }
        this.kind = kind;
        this.network = network;
        this.interfaceName = interfaceName;
    }

    /** Runtime-only deterministic ordering/debug key; never persist or transmit as identity. */
    public String stableKey() {
        return kind.name() + "|" + (network == null ? "no-network" : network.toString())
                + "|" + interfaceName;
    }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof LanPathIdentity)) return false;
        LanPathIdentity that = (LanPathIdentity) other;
        return kind == that.kind
                && Objects.equals(network, that.network)
                && interfaceName.equals(that.interfaceName);
    }

    @Override public int hashCode() {
        return Objects.hash(kind, network, interfaceName);
    }

    @Override public String toString() {
        return "LanPathIdentity{" + stableKey() + "}";
    }
}

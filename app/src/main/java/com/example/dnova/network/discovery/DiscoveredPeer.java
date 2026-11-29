package com.example.dnova.network.discovery;

import java.util.Objects;

/**
 * Untrusted local discovery hint produced by either LAN (NsdManager) or Wi-Fi Direct (WifiP2pManager).
 * Discovery metadata is NEVER treated as cryptographic identity proof until PeerSession handshake completes.
 */
public final class DiscoveredPeer {

    public final String id;
    public final String transportType; // LAN or WIFI_DIRECT
    public final String displayName;
    public final String usernameHint;
    public final String fingerprintHint;
    public final String hostAddress;
    public final int port;
    public final String wifiDirectAddress;
    public final int wifiDirectStatus;
    public final long lastSeenMs;

    public DiscoveredPeer(String id, String transportType, String displayName,
                          String usernameHint, String fingerprintHint,
                          String hostAddress, int port,
                          String wifiDirectAddress, int wifiDirectStatus,
                          long lastSeenMs) {
        this.id = id;
        this.transportType = transportType;
        this.displayName = displayName;
        this.usernameHint = usernameHint;
        this.fingerprintHint = fingerprintHint;
        this.hostAddress = hostAddress;
        this.port = port;
        this.wifiDirectAddress = wifiDirectAddress;
        this.wifiDirectStatus = wifiDirectStatus;
        this.lastSeenMs = lastSeenMs;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DiscoveredPeer)) return false;
        DiscoveredPeer that = (DiscoveredPeer) o;
        return port == that.port
                && wifiDirectStatus == that.wifiDirectStatus
                && Objects.equals(id, that.id)
                && Objects.equals(transportType, that.transportType)
                && Objects.equals(displayName, that.displayName)
                && Objects.equals(hostAddress, that.hostAddress);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, transportType, displayName, hostAddress, port);
    }
}

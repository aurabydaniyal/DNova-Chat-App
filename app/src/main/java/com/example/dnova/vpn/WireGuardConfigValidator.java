package com.example.dnova.vpn;

import com.wireguard.config.Config;
import com.wireguard.config.InetEndpoint;
import com.wireguard.config.InetNetwork;
import com.wireguard.config.Interface;
import com.wireguard.config.Peer;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.Arrays;
import java.util.List;

/**
 * Genuine WireGuard profile parser, validator, and optional LAN-exclusion split-tunnel transformer.
 * Uses the official `com.wireguard.config.Config` parser; never invents endpoints or keys.
 */
public final class WireGuardConfigValidator {

    /**
     * Exact IPv4 public CIDR ranges excluding RFC1918 private LANs (10/8, 172.16/12, 192.168/16),
     * loopback (127/8), link-local (169.254/16), and multicast (224/4), allowing LAN NsdManager
     * and Wi-Fi Direct (192.168.49.x) to stay directly reachable while internet routes via WireGuard.
     */
    private static final List<String> PUBLIC_IPV4_EXCLUDE_LOCAL_CIDRS = Arrays.asList(
            "1.0.0.0/8", "2.0.0.0/7", "4.0.0.0/6", "8.0.0.0/7",
            "11.0.0.0/8", "12.0.0.0/6", "16.0.0.0/4", "32.0.0.0/3",
            "64.0.0.0/3", "96.0.0.0/4", "112.0.0.0/5", "120.0.0.0/6", "124.0.0.0/7", "126.0.0.0/8",
            "128.0.0.0/3", "160.0.0.0/5", "168.0.0.0/8",
            "169.0.0.0/9", "169.128.0.0/10", "169.192.0.0/11", "169.224.0.0/12",
            "169.240.0.0/13", "169.248.0.0/14", "169.252.0.0/15", "169.255.0.0/16",
            "170.0.0.0/7", "172.0.0.0/12", "172.32.0.0/11", "172.64.0.0/10",
            "172.128.0.0/9", "173.0.0.0/8", "174.0.0.0/7", "176.0.0.0/4",
            "192.0.0.0/9", "192.128.0.0/11", "192.160.0.0/13", "192.169.0.0/16",
            "192.170.0.0/15", "192.172.0.0/14", "192.176.0.0/12", "192.192.0.0/10",
            "193.0.0.0/8", "194.0.0.0/7", "196.0.0.0/6", "200.0.0.0/5", "208.0.0.0/4"
    );

    private WireGuardConfigValidator() {
    }

    public static final class ValidationResult {
        public final boolean valid;
        public final Config config;
        public final String endpointSummary;
        public final String addressesSummary;
        public final String dnsSummary;
        public final String allowedIpsSummary;
        public final boolean isFullTunnelIpv4;
        public final String errorMessage;

        private ValidationResult(boolean valid, Config config, String endpointSummary,
                                 String addressesSummary, String dnsSummary,
                                 String allowedIpsSummary, boolean isFullTunnelIpv4,
                                 String errorMessage) {
            this.valid = valid;
            this.config = config;
            this.endpointSummary = endpointSummary;
            this.addressesSummary = addressesSummary;
            this.dnsSummary = dnsSummary;
            this.allowedIpsSummary = allowedIpsSummary;
            this.isFullTunnelIpv4 = isFullTunnelIpv4;
            this.errorMessage = errorMessage;
        }

        public static ValidationResult ok(Config cfg, String ep, String addrs, String dns,
                                          String allowed, boolean fullV4) {
            return new ValidationResult(true, cfg, ep, addrs, dns, allowed, fullV4, null);
        }

        public static ValidationResult error(String msg) {
            return new ValidationResult(false, null, "", "", "", "", false, msg);
        }
    }

    public static ValidationResult parseAndValidate(String rawConf) {
        if (rawConf == null || rawConf.trim().isEmpty()) {
            return ValidationResult.error("WireGuard configuration is empty.");
        }
        try {
            Config config = Config.parse(new BufferedReader(new StringReader(rawConf)));
            Interface iface = config.getInterface();
            if (iface.getAddresses().isEmpty()) {
                return ValidationResult.error("[Interface] must specify at least one Address (e.g., 10.0.0.2/32).");
            }
            List<Peer> peers = config.getPeers();
            if (peers.isEmpty()) {
                return ValidationResult.error("Configuration must include at least one [Peer] gateway section.");
            }
            Peer primary = peers.get(0);
            if (!primary.getEndpoint().isPresent()) {
                return ValidationResult.error("[Peer] must define a real gateway Endpoint (host:port).");
            }
            if (primary.getAllowedIps().isEmpty()) {
                return ValidationResult.error("[Peer] must specify AllowedIPs (e.g., 0.0.0.0/0).");
            }

            InetEndpoint ep = primary.getEndpoint().get();
            String endpointStr = ep.getHost() + ":" + ep.getPort();
            StringBuilder addrs = new StringBuilder();
            for (InetNetwork n : iface.getAddresses()) {
                if (addrs.length() > 0) addrs.append(", ");
                addrs.append(n.toString());
            }
            StringBuilder dns = new StringBuilder();
            for (java.net.InetAddress d : iface.getDnsServers()) {
                if (dns.length() > 0) dns.append(", ");
                dns.append(d.getHostAddress());
            }
            boolean fullV4 = false;
            StringBuilder allowed = new StringBuilder();
            for (InetNetwork n : primary.getAllowedIps()) {
                if (allowed.length() > 0) allowed.append(", ");
                allowed.append(n.toString());
                if ("0.0.0.0/0".equals(n.toString())) {
                    fullV4 = true;
                }
            }

            return ValidationResult.ok(
                    config,
                    endpointStr,
                    addrs.toString(),
                    dns.length() > 0 ? dns.toString() : "System default",
                    allowed.toString(),
                    fullV4
            );
        } catch (Exception e) {
            return ValidationResult.error("Invalid WireGuard config: " + e.getMessage());
        }
    }

    /**
     * Applies optional Local-LAN exclusion (split-tunnel) when requested so nearby LAN & Wi-Fi Direct
     * P2P sessions remain reachable while internet traffic routes through the WireGuard gateway.
     */
    public static Config applyLanExclusionIfNeeded(Config baseConfig, boolean excludeLocalLan) throws Exception {
        if (!excludeLocalLan) {
            return baseConfig;
        }
        Config.Builder builder = new Config.Builder();
        builder.setInterface(baseConfig.getInterface());
        for (Peer peer : baseConfig.getPeers()) {
            boolean hasZeroV4 = false;
            for (InetNetwork net : peer.getAllowedIps()) {
                if ("0.0.0.0/0".equals(net.toString())) {
                    hasZeroV4 = true;
                    break;
                }
            }
            if (!hasZeroV4) {
                builder.addPeer(peer);
            } else {
                Peer.Builder pb = new Peer.Builder();
                pb.setPublicKey(peer.getPublicKey());
                if (peer.getPreSharedKey().isPresent()) {
                    pb.setPreSharedKey(peer.getPreSharedKey().get());
                }
                if (peer.getEndpoint().isPresent()) {
                    pb.setEndpoint(peer.getEndpoint().get());
                }
                if (peer.getPersistentKeepalive().isPresent()) {
                    pb.setPersistentKeepalive(peer.getPersistentKeepalive().get());
                }
                for (InetNetwork net : peer.getAllowedIps()) {
                    if (!"0.0.0.0/0".equals(net.toString())) {
                        pb.addAllowedIp(net);
                    }
                }
                for (String pubCidr : PUBLIC_IPV4_EXCLUDE_LOCAL_CIDRS) {
                    pb.addAllowedIp(InetNetwork.parse(pubCidr));
                }
                builder.addPeer(pb.build());
            }
        }
        return builder.build();
    }
}

package com.example.dnova;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.example.dnova.core.SafeLogger;
import com.example.dnova.data.repository.FileTransferRepository;
import com.example.dnova.vpn.WireGuardConfigValidator;
import com.wireguard.config.Config;
import com.wireguard.config.InetNetwork;
import com.wireguard.crypto.KeyPair;

import org.junit.Test;

import java.net.InetAddress;
import java.util.Set;

/**
 * Tests file transfer filename sanitization, SafeLogger secret redaction,
 * and genuine WireGuard configuration parsing + RFC1918 split-tunnel LAN exclusion.
 */
public class FileTransferAndVpnTest {

    @Test
    public void filenameSanitizationPreventsPathTraversal() {
        assertEquals("secret.txt", FileTransferRepository.sanitizeFileName("../../etc/secret.txt"));
        assertEquals("evil.exe", FileTransferRepository.sanitizeFileName("C:\\Windows\\System32\\evil.exe"));
        assertEquals("_hidden", FileTransferRepository.sanitizeFileName("...hidden"));
        assertEquals("file.bin", FileTransferRepository.sanitizeFileName("   "));
        assertEquals("photo (1).jpg", FileTransferRepository.sanitizeFileName("photo (1).jpg"));
    }

    @Test
    public void safeLoggerRedactsTokensAndWireGuardPrivateKeys() {
        String raw = "Authorization: Bearer dnova_at_superSecretToken123\n"
                + "PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=\n"
                + "PresharedKey = BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=";
        String sanitized = SafeLogger.sanitize(raw);
        assertFalse(sanitized.contains("superSecretToken123"));
        assertFalse(sanitized.contains("AAAAAAAAAAA"));
        assertFalse(sanitized.contains("BBBBBBBBBBB"));
        assertTrue(sanitized.contains("[REDACTED]"));
    }

    @Test
    public void wireGuardValidatorParsesRealConfigAndRejectsInvalidConfigs() {
        // Generate ephemeral throwaway WireGuard Curve25519 keys purely for unit testing
        KeyPair clientKp = new KeyPair();
        KeyPair serverKp = new KeyPair();

        String validConf = "[Interface]\n"
                + "PrivateKey = " + clientKp.getPrivateKey().toBase64() + "\n"
                + "Address = 10.66.66.2/32\n"
                + "DNS = 1.1.1.1\n\n"
                + "[Peer]\n"
                + "PublicKey = " + serverKp.getPublicKey().toBase64() + "\n"
                + "Endpoint = vpn.example.com:51820\n"
                + "AllowedIPs = 0.0.0.0/0\n";

        WireGuardConfigValidator.ValidationResult ok = WireGuardConfigValidator.parseAndValidate(validConf);
        assertTrue("Expected valid WireGuard config: " + ok.errorMessage, ok.valid);
        assertNotNull(ok.config);
        assertEquals("vpn.example.com:51820", ok.endpointSummary);
        assertTrue(ok.isFullTunnelIpv4);

        // Missing Endpoint must be rejected
        String missingEndpoint = "[Interface]\n"
                + "PrivateKey = " + clientKp.getPrivateKey().toBase64() + "\n"
                + "Address = 10.66.66.2/32\n\n"
                + "[Peer]\n"
                + "PublicKey = " + serverKp.getPublicKey().toBase64() + "\n"
                + "AllowedIPs = 0.0.0.0/0\n";
        WireGuardConfigValidator.ValidationResult noEp = WireGuardConfigValidator.parseAndValidate(missingEndpoint);
        assertFalse(noEp.valid);

        // Empty config rejected
        assertFalse(WireGuardConfigValidator.parseAndValidate("").valid);
    }

    @Test
    public void splitTunnelExcludesRfc1918LanAndWifiDirectSubnetsWhileRoutingInternet() throws Exception {
        KeyPair clientKp = new KeyPair();
        KeyPair serverKp = new KeyPair();
        String fullTunnelConf = "[Interface]\n"
                + "PrivateKey = " + clientKp.getPrivateKey().toBase64() + "\n"
                + "Address = 10.66.66.2/32\n\n"
                + "[Peer]\n"
                + "PublicKey = " + serverKp.getPublicKey().toBase64() + "\n"
                + "Endpoint = 203.0.113.10:51820\n"
                + "AllowedIPs = 0.0.0.0/0\n";

        WireGuardConfigValidator.ValidationResult res = WireGuardConfigValidator.parseAndValidate(fullTunnelConf);
        assertTrue(res.valid);

        Config split = WireGuardConfigValidator.applyLanExclusionIfNeeded(res.config, true);
        Set<InetNetwork> allowed = split.getPeers().get(0).getAllowedIps();

        // Local LAN, Wi-Fi Direct (192.168.49.x), loopback, link-local MUST NOT be captured by VPN
        assertFalse("192.168.1.42 must stay on LAN", isIpCovered(allowed, "192.168.1.42"));
        assertFalse("192.168.49.1 (Wi-Fi Direct GO) must stay direct", isIpCovered(allowed, "192.168.49.1"));
        assertFalse("10.0.0.5 must stay on LAN", isIpCovered(allowed, "10.0.0.5"));
        assertFalse("172.16.5.10 must stay on LAN", isIpCovered(allowed, "172.16.5.10"));
        assertFalse("169.254.1.1 link-local must stay local", isIpCovered(allowed, "169.254.1.1"));
        assertFalse("127.0.0.1 loopback must stay local", isIpCovered(allowed, "127.0.0.1"));

        // Public internet IPs MUST still route through WireGuard
        assertTrue("1.1.1.1 must route via WireGuard", isIpCovered(allowed, "1.1.1.1"));
        assertTrue("8.8.8.8 must route via WireGuard", isIpCovered(allowed, "8.8.8.8"));
        assertTrue("203.0.113.10 must route via WireGuard", isIpCovered(allowed, "203.0.113.10"));
    }

    private static boolean isIpCovered(Set<InetNetwork> networks, String ipv4) throws Exception {
        byte[] target = InetAddress.getByName(ipv4).getAddress();
        int targetInt = bytesToInt(target);
        for (InetNetwork net : networks) {
            byte[] base = net.getAddress().getAddress();
            if (base.length != 4) continue;
            int prefix = net.getMask();
            int mask = prefix == 0 ? 0 : (int) (0xFFFFFFFFL << (32 - prefix));
            if ((targetInt & mask) == (bytesToInt(base) & mask)) {
                return true;
            }
        }
        return false;
    }

    private static int bytesToInt(byte[] b) {
        return ((b[0] & 0xFF) << 24)
                | ((b[1] & 0xFF) << 16)
                | ((b[2] & 0xFF) << 8)
                | (b[3] & 0xFF);
    }
}

package com.example.dnova.security;

import com.example.dnova.core.DnovaConstants;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Standard JCA authenticated key exchange and transport cipher for DNOVA direct P2P:
 * - Ephemeral secp256r1 ECDH for Perfect Forward Secrecy
 * - Mutual ECDSA (SHA256withECDSA) signature over the full handshake transcript using each
 *   device's registered Android Keystore identity key
 * - RFC 5869 HKDF-SHA256 directional key derivation (separate tx/rx AES-256-GCM keys + IV prefixes)
 * - Strictly monotonic 64-bit counter nonces preventing replay and nonce reuse
 */
public final class PeerCryptoHandshake {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int GCM_TAG_BITS = 128;

    private PeerCryptoHandshake() {
    }

    public static KeyPair generateEphemeralEcKeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"), SECURE_RANDOM);
        return kpg.generateKeyPair();
    }

    public static byte[] generateNonce32() {
        byte[] nonce = new byte[32];
        SECURE_RANDOM.nextBytes(nonce);
        return nonce;
    }

    public static byte[] computeEcdhSharedSecret(PrivateKey localEphemeralPrivate,
                                                 String remoteEphemeralSpkiBase64) throws Exception {
        PublicKey remotePub = DeviceIdentityCrypto.decodeEcPublicKey(remoteEphemeralSpkiBase64);
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(localEphemeralPrivate);
        ka.doPhase(remotePub, true);
        return ka.generateSecret();
    }

    /**
     * Computes a deterministic transcript hash binding both parties' HELLO messages
     * (initiator hello first, responder hello second).
     */
    public static byte[] computeTranscriptHash(String initiatorHelloCanonical,
                                               String responderHelloCanonical) throws Exception {
        MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
        sha256.update(DnovaConstants.P2P_HANDSHAKE_DOMAIN.getBytes(StandardCharsets.UTF_8));
        sha256.update((byte) 0x00);
        sha256.update(initiatorHelloCanonical.getBytes(StandardCharsets.UTF_8));
        sha256.update((byte) 0x00);
        sha256.update(responderHelloCanonical.getBytes(StandardCharsets.UTF_8));
        return sha256.digest();
    }

    public static SessionCipher deriveSessionCipher(byte[] sharedSecret,
                                                    byte[] transcriptHash,
                                                    boolean isInitiator) throws Exception {
        byte[] prk = hkdfExtract(transcriptHash, sharedSecret);
        // 32 bytes i2r key + 32 bytes r2i key + 4 bytes i2r iv prefix + 4 bytes r2i iv prefix = 72 bytes
        byte[] okm = hkdfExpand(prk, DnovaConstants.P2P_SESSION_HKDF_INFO.getBytes(StandardCharsets.UTF_8), 72);

        byte[] i2rKey = Arrays.copyOfRange(okm, 0, 32);
        byte[] r2iKey = Arrays.copyOfRange(okm, 32, 64);
        byte[] i2rPrefix = Arrays.copyOfRange(okm, 64, 68);
        byte[] r2iPrefix = Arrays.copyOfRange(okm, 68, 72);

        Arrays.fill(okm, (byte) 0);
        Arrays.fill(prk, (byte) 0);

        if (isInitiator) {
            return new SessionCipher(i2rKey, i2rPrefix, r2iKey, r2iPrefix);
        } else {
            return new SessionCipher(r2iKey, r2iPrefix, i2rKey, i2rPrefix);
        }
    }

    private static byte[] hkdfExtract(byte[] salt, byte[] ikm) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        return mac.doFinal(ikm);
    }

    private static byte[] hkdfExpand(byte[] prk, byte[] info, int length) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));

        byte[] out = new byte[length];
        byte[] previous = new byte[0];
        int offset = 0;
        byte counter = 1;
        while (offset < length) {
            mac.reset();
            mac.update(previous);
            mac.update(info);
            mac.update(counter);
            previous = mac.doFinal();
            int toCopy = Math.min(previous.length, length - offset);
            System.arraycopy(previous, 0, out, offset, toCopy);
            offset += toCopy;
            counter++;
        }
        return out;
    }

    public static String canonicalHello(int protocolVersion, String usernameKey, String identityPubSpki,
                                        String ephemeralPubSpki, String nonceBase64) {
        return "v=" + protocolVersion
                + "|u=" + usernameKey
                + "|id=" + identityPubSpki
                + "|eph=" + ephemeralPubSpki
                + "|n=" + nonceBase64;
    }

    public static String encodePublicKey(PublicKey publicKey) {
        return Base64.getEncoder().encodeToString(publicKey.getEncoded());
    }

    /**
     * Derives a 32-byte call root key from the ECDH shared secret & transcript hash so the raw ECDH
     * secret can be wiped immediately after handshake while allowing multiple voice calls per session.
     */
    public static byte[] deriveCallRootKey(byte[] sharedSecret, byte[] transcriptHash) throws Exception {
        byte[] prk = hkdfExtract(transcriptHash, sharedSecret);
        byte[] root = hkdfExpand(prk, DnovaConstants.P2P_CALL_HKDF_INFO.getBytes(StandardCharsets.UTF_8), 32);
        Arrays.fill(prk, (byte) 0);
        return root;
    }

    /**
     * Derives directional AES-256-GCM keys + IV prefixes for a specific voice call ID.
     */
    public static VoiceFrameCipher deriveVoiceFrameCipher(byte[] callRootKey,
                                                          String callId,
                                                          boolean isInitiator) throws Exception {
        byte[] info = (DnovaConstants.P2P_CALL_HKDF_INFO + ":" + callId).getBytes(StandardCharsets.UTF_8);
        byte[] okm = hkdfExpand(callRootKey, info, 72);
        byte[] i2rKey = Arrays.copyOfRange(okm, 0, 32);
        byte[] r2iKey = Arrays.copyOfRange(okm, 32, 64);
        byte[] i2rPrefix = Arrays.copyOfRange(okm, 64, 68);
        byte[] r2iPrefix = Arrays.copyOfRange(okm, 68, 72);
        Arrays.fill(okm, (byte) 0);

        if (isInitiator) {
            return new VoiceFrameCipher(i2rKey, i2rPrefix, r2iKey, r2iPrefix);
        } else {
            return new VoiceFrameCipher(r2iKey, r2iPrefix, i2rKey, i2rPrefix);
        }
    }

    /**
     * Thread-safe directional AES-256-GCM transport cipher with monotonic sequence validation.
     */
    public static final class SessionCipher {
        private final SecretKeySpec txKey;
        private final byte[] txIvPrefix;
        private final SecretKeySpec rxKey;
        private final byte[] rxIvPrefix;
        private final Object txLock = new Object();
        private final Object rxLock = new Object();
        private long txSeq = 0L;
        private long expectedRxSeq = 0L;

        public SessionCipher(byte[] txKeyBytes, byte[] txIvPrefix,
                             byte[] rxKeyBytes, byte[] rxIvPrefix) {
            this.txKey = new SecretKeySpec(txKeyBytes, "AES");
            this.txIvPrefix = txIvPrefix.clone();
            this.rxKey = new SecretKeySpec(rxKeyBytes, "AES");
            this.rxIvPrefix = rxIvPrefix.clone();
        }

        public byte[] encrypt(byte[] plaintext) throws Exception {
            synchronized (txLock) {
                long seq = txSeq++;
                byte[] iv = buildIv(txIvPrefix, seq);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, txKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
                byte[] seqHeader = ByteBuffer.allocate(8).putLong(seq).array();
                cipher.updateAAD(seqHeader);
                byte[] ciphertext = cipher.doFinal(plaintext);

                ByteBuffer out = ByteBuffer.allocate(8 + ciphertext.length);
                out.putLong(seq);
                out.put(ciphertext);
                return out.array();
            }
        }

        public byte[] decrypt(byte[] framePayload) throws Exception {
            if (framePayload == null || framePayload.length < 8 + 16) {
                throw new SecurityException("Encrypted frame too short.");
            }
            synchronized (rxLock) {
                ByteBuffer bb = ByteBuffer.wrap(framePayload);
                long seq = bb.getLong();
                if (seq != expectedRxSeq) {
                    throw new SecurityException("Frame sequence mismatch or replay detected.");
                }
                byte[] ciphertext = new byte[bb.remaining()];
                bb.get(ciphertext);

                byte[] iv = buildIv(rxIvPrefix, seq);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, rxKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
                cipher.updateAAD(ByteBuffer.allocate(8).putLong(seq).array());
                byte[] plaintext = cipher.doFinal(ciphertext);
                expectedRxSeq++;
                return plaintext;
            }
        }

        private static byte[] buildIv(byte[] prefix4, long seq) {
            ByteBuffer bb = ByteBuffer.allocate(12);
            bb.put(prefix4, 0, 4);
            bb.putLong(seq);
            return bb.array();
        }
    }

    /**
     * Real-time VoIP AES-256-GCM cipher tolerating UDP packet loss/reordering within a 64-packet
     * sliding anti-replay window while strictly rejecting duplicates, replays, and tampered packets.
     */
    public static final class VoiceFrameCipher {
        private static final int REPLAY_WINDOW = 64;
        private final SecretKeySpec txKey;
        private final byte[] txIvPrefix;
        private final SecretKeySpec rxKey;
        private final byte[] rxIvPrefix;
        private final Object txLock = new Object();
        private final Object rxLock = new Object();
        private long txSeq = 0L;
        private long highestRxSeq = -1L;
        private long replayBitmap = 0L;

        public VoiceFrameCipher(byte[] txKeyBytes, byte[] txIvPrefix,
                                byte[] rxKeyBytes, byte[] rxIvPrefix) {
            this.txKey = new SecretKeySpec(txKeyBytes, "AES");
            this.txIvPrefix = txIvPrefix.clone();
            this.rxKey = new SecretKeySpec(rxKeyBytes, "AES");
            this.rxIvPrefix = rxIvPrefix.clone();
        }

        public byte[] encryptAudio(byte[] pcmPlaintext) throws Exception {
            synchronized (txLock) {
                long seq = txSeq++;
                byte[] iv = SessionCipher.buildIv(txIvPrefix, seq);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, txKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
                byte[] seqHeader = ByteBuffer.allocate(8).putLong(seq).array();
                cipher.updateAAD(seqHeader);
                byte[] ciphertext = cipher.doFinal(pcmPlaintext);

                ByteBuffer out = ByteBuffer.allocate(8 + ciphertext.length);
                out.putLong(seq);
                out.put(ciphertext);
                return out.array();
            }
        }

        public byte[] decryptAudio(byte[] packetPayload) throws Exception {
            if (packetPayload == null || packetPayload.length < 8 + 16) {
                throw new SecurityException("Encrypted voice packet too short.");
            }
            synchronized (rxLock) {
                ByteBuffer bb = ByteBuffer.wrap(packetPayload);
                long seq = bb.getLong();
                if (seq < 0) {
                    throw new SecurityException("Invalid negative voice sequence.");
                }
                if (highestRxSeq >= 0) {
                    if (seq <= highestRxSeq) {
                        long diff = highestRxSeq - seq;
                        if (diff >= REPLAY_WINDOW || ((replayBitmap & (1L << diff)) != 0L)) {
                            throw new SecurityException("Replayed or stale voice packet.");
                        }
                    }
                }
                byte[] ciphertext = new byte[bb.remaining()];
                bb.get(ciphertext);

                byte[] iv = SessionCipher.buildIv(rxIvPrefix, seq);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, rxKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
                cipher.updateAAD(ByteBuffer.allocate(8).putLong(seq).array());
                byte[] plaintext = cipher.doFinal(ciphertext);

                // Update sliding anti-replay window ONLY after GCM authentication succeeds
                if (highestRxSeq < 0) {
                    highestRxSeq = seq;
                    replayBitmap = 1L;
                } else if (seq > highestRxSeq) {
                    long shift = seq - highestRxSeq;
                    replayBitmap = (shift >= REPLAY_WINDOW) ? 1L : ((replayBitmap << shift) | 1L);
                    highestRxSeq = seq;
                } else {
                    long diff = highestRxSeq - seq;
                    replayBitmap |= (1L << diff);
                }
                return plaintext;
            }
        }
    }
}

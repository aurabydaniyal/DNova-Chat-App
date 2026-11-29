package com.example.dnova.security;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import com.example.dnova.core.DnovaConstants;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Locale;

/**
 * Hardware-backed Android Keystore EC P-256 (secp256r1) device identity manager
 * and canonical payload signer matching DNOVA OpenAPI `ECDSA_P256_SHA256`.
 *
 * The private key is created inside Android Keystore and never exported.
 */
public final class DeviceIdentityCrypto {

    private DeviceIdentityCrypto() {
    }

    public static final class GeneratedIdentityKey {
        public final String alias;
        public final String publicKeySpkiBase64;
        public final String fingerprint;
        public final String fingerprintHint;

        public GeneratedIdentityKey(String alias, String publicKeySpkiBase64,
                                    String fingerprint, String fingerprintHint) {
            this.alias = alias;
            this.publicKeySpkiBase64 = publicKeySpkiBase64;
            this.fingerprint = fingerprint;
            this.fingerprintHint = fingerprintHint;
        }
    }

    public static GeneratedIdentityKey generateKeystoreIdentity(String alias) throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_EC, DnovaConstants.KEYSTORE_PROVIDER);

        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build();

        kpg.initialize(spec);
        KeyPair pair = kpg.generateKeyPair();
        byte[] spkiDer = pair.getPublic().getEncoded();
        return fromSpkiBytes(alias, spkiDer);
    }

    public static GeneratedIdentityKey getExistingKeystoreIdentity(String alias) throws Exception {
        KeyStore ks = KeyStore.getInstance(DnovaConstants.KEYSTORE_PROVIDER);
        ks.load(null);
        if (!ks.containsAlias(alias)) {
            return null;
        }
        java.security.cert.Certificate cert = ks.getCertificate(alias);
        if (cert == null || cert.getPublicKey() == null) {
            return null;
        }
        return fromSpkiBytes(alias, cert.getPublicKey().getEncoded());
    }

    public static void deleteKeystoreAlias(String alias) {
        if (alias == null || alias.isEmpty()) {
            return;
        }
        try {
            KeyStore ks = KeyStore.getInstance(DnovaConstants.KEYSTORE_PROVIDER);
            ks.load(null);
            if (ks.containsAlias(alias)) {
                ks.deleteEntry(alias);
            }
        } catch (Exception ignored) {
            // Best-effort cleanup
        }
    }

    public static String signWithKeystore(String alias, String canonicalPayload) throws Exception {
        byte[] data = canonicalPayload.getBytes(StandardCharsets.UTF_8);
        return Base64.getEncoder().encodeToString(signBytesWithKeystore(alias, data));
    }

    public static byte[] signBytesWithKeystore(String alias, byte[] data) throws Exception {
        KeyStore ks = KeyStore.getInstance(DnovaConstants.KEYSTORE_PROVIDER);
        ks.load(null);
        KeyStore.Entry entry = ks.getEntry(alias, null);
        if (!(entry instanceof KeyStore.PrivateKeyEntry)) {
            throw new IllegalStateException("Device identity private key not found in Android Keystore.");
        }
        PrivateKey privateKey = ((KeyStore.PrivateKeyEntry) entry).getPrivateKey();
        return signBytesWithPrivateKey(privateKey, data);
    }

    public static byte[] signBytesWithPrivateKey(PrivateKey privateKey, byte[] data) throws Exception {
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(privateKey);
        signature.update(data);
        return signature.sign();
    }

    public static boolean verifySignature(String spkiPublicKeyBase64, byte[] data, byte[] derSignature) {
        try {
            PublicKey pubKey = decodeEcPublicKey(spkiPublicKeyBase64);
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initVerify(pubKey);
            sig.update(data);
            return sig.verify(derSignature);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean verifySignatureString(String spkiPublicKeyBase64, String canonicalPayload, String signatureBase64) {
        try {
            byte[] sigBytes = Base64.getDecoder().decode(signatureBase64);
            return verifySignature(spkiPublicKeyBase64, canonicalPayload.getBytes(StandardCharsets.UTF_8), sigBytes);
        } catch (Exception e) {
            return false;
        }
    }

    public static PublicKey decodeEcPublicKey(String spkiPublicKeyBase64) throws Exception {
        byte[] spkiDer = Base64.getDecoder().decode(spkiPublicKeyBase64);
        KeyFactory kf = KeyFactory.getInstance("EC");
        return kf.generatePublic(new X509EncodedKeySpec(spkiDer));
    }

    public static GeneratedIdentityKey fromSpkiBytes(String alias, byte[] spkiDer) throws Exception {
        String base64 = Base64.getEncoder().encodeToString(spkiDer);
        String hex = sha256Hex(spkiDer);
        String fp = "sha256:" + hex;
        String hint = hex.substring(0, 16);
        return new GeneratedIdentityKey(alias, base64, fp, hint);
    }

    public static String computeFingerprintFromSpkiBase64(String spkiBase64) throws Exception {
        byte[] der = Base64.getDecoder().decode(spkiBase64);
        return "sha256:" + sha256Hex(der);
    }

    public static String fingerprintHint(String fingerprint) {
        if (fingerprint == null) {
            return "";
        }
        String raw = fingerprint.startsWith("sha256:") ? fingerprint.substring(7) : fingerprint;
        return raw.length() >= 16 ? raw.substring(0, 16) : raw;
    }

    public static String formatReadableSafetyCode(String fingerprint) {
        String hint = fingerprintHint(fingerprint).toUpperCase(Locale.US);
        if (hint.length() < 16) {
            return hint;
        }
        return hint.substring(0, 4) + "-" + hint.substring(4, 8) + "-"
                + hint.substring(8, 12) + "-" + hint.substring(12, 16);
    }

    /**
     * Exact canonical payload matching backend `auth/crypto.js` -> `buildRegistrationSigningPayload`.
     */
    public static String buildRegistrationPayload(String challengeId, String challenge,
                                                  String usernameKey, String canonicalPublicKeyBase64) {
        return DnovaConstants.SIGNING_DOMAIN_REGISTER + "\n"
                + "challengeId:" + challengeId + "\n"
                + "challenge:" + challenge + "\n"
                + "username:" + usernameKey.toLowerCase(Locale.US) + "\n"
                + "publicKey:" + canonicalPublicKeyBase64;
    }

    /**
     * Exact canonical payload matching backend `auth/crypto.js` -> `buildAuthenticationSigningPayload`.
     */
    public static String buildAuthPayload(String challengeId, String challenge, String usernameKey) {
        return DnovaConstants.SIGNING_DOMAIN_AUTH + "\n"
                + "challengeId:" + challengeId + "\n"
                + "challenge:" + challenge + "\n"
                + "username:" + usernameKey.toLowerCase(Locale.US);
    }

    /**
     * Exact canonical payload matching backend `auth/crypto.js` -> `buildKeyRotationSigningPayload`.
     */
    public static String buildKeyRotationPayload(String challengeId, String challenge,
                                                 String usernameKey, String currentPubKeyBase64,
                                                 String newPubKeyBase64) {
        return DnovaConstants.SIGNING_DOMAIN_ROTATE + "\n"
                + "challengeId:" + challengeId + "\n"
                + "challenge:" + challenge + "\n"
                + "username:" + usernameKey.toLowerCase(Locale.US) + "\n"
                + "currentPublicKey:" + currentPubKeyBase64 + "\n"
                + "newPublicKey:" + newPubKeyBase64;
    }

    public static String sha256Hex(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return bytesToHex(digest.digest(data));
    }

    public static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}

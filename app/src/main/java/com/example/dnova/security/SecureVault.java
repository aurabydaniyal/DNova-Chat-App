package com.example.dnova.security;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.SafeLogger;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Hardware-backed Android Keystore AES-256-GCM encrypted vault for sensitive
 * local credentials (Bearer access token, WireGuard configuration with private key,
 * active key alias). Never writes raw secrets to disk in plaintext or logs.
 */
public final class SecureVault {

    private static final String PREFS_NAME = "dnova_secure_vault";
    private static final String SETTINGS_PREFS_NAME = "dnova_app_settings";
    private static final int GCM_IV_LENGTH = 12;
    private static final int GCM_TAG_BITS = 128;

    public static final String KEY_ACCESS_TOKEN = "access_token";
    public static final String KEY_TOKEN_EXPIRES_AT = "token_expires_at";
    public static final String KEY_IDENTITY_ALIAS = "identity_keystore_alias";
    public static final String KEY_WIREGUARD_CONF = "wireguard_conf_encrypted";
    public static final String KEY_WIREGUARD_PROFILE_NAME = "wireguard_profile_name";
    public static final String KEY_WIREGUARD_SPLIT_LAN = "wireguard_split_lan";

    public static final String SETTING_ONBOARDING_DONE = "onboarding_done";
    public static final String SETTING_THEME = "theme_mode";
    public static final String SETTING_NOTIFICATIONS = "notifications_enabled";
    public static final String SETTING_PRESENCE_ENABLED = "presence_enabled";
    public static final String SETTING_LAN_ENABLED = "lan_discovery_enabled";
    public static final String SETTING_P2P_PORT = "p2p_listen_port";

    private final SharedPreferences securePrefs;
    private final SharedPreferences settingsPrefs;

    public SecureVault(Context context) {
        Context app = context.getApplicationContext();
        this.securePrefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.settingsPrefs = app.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE);
    }

    private synchronized SecretKey getOrCreateMasterKey() throws Exception {
        KeyStore ks = KeyStore.getInstance(DnovaConstants.KEYSTORE_PROVIDER);
        ks.load(null);
        if (ks.containsAlias(DnovaConstants.VAULT_KEY_ALIAS)) {
            KeyStore.Entry entry = ks.getEntry(DnovaConstants.VAULT_KEY_ALIAS, null);
            if (entry instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
            }
        }
        KeyGenerator kg = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, DnovaConstants.KEYSTORE_PROVIDER);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                DnovaConstants.VAULT_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    public synchronized void putSecret(String key, String plaintext) {
        if (plaintext == null) {
            removeSecret(key);
            return;
        }
        try {
            SecretKey masterKey = getOrCreateMasterKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, masterKey);
            byte[] iv = cipher.getIV();
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            ByteBuffer bb = ByteBuffer.allocate(4 + iv.length + ciphertext.length);
            bb.putInt(iv.length);
            bb.put(iv);
            bb.put(ciphertext);
            String encoded = Base64.getEncoder().encodeToString(bb.array());
            securePrefs.edit().putString(key, encoded).apply();
        } catch (Exception e) {
            SafeLogger.e("SecureVault", "Failed to encrypt secret for key " + key, e);
            throw new IllegalStateException("Secure storage encryption failed.", e);
        }
    }

    public synchronized String getSecret(String key) {
        String encoded = securePrefs.getString(key, null);
        if (encoded == null || encoded.isEmpty()) {
            return null;
        }
        try {
            byte[] raw = Base64.getDecoder().decode(encoded);
            ByteBuffer bb = ByteBuffer.wrap(raw);
            int ivLen = bb.getInt();
            if (ivLen != GCM_IV_LENGTH || ivLen <= 0 || ivLen > 32) {
                return null;
            }
            byte[] iv = new byte[ivLen];
            bb.get(iv);
            byte[] ciphertext = new byte[bb.remaining()];
            bb.get(ciphertext);

            SecretKey masterKey = getOrCreateMasterKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, masterKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plain = cipher.doFinal(ciphertext);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            SafeLogger.e("SecureVault", "Failed to decrypt secret for key " + key, e);
            return null;
        }
    }

    public synchronized void removeSecret(String key) {
        securePrefs.edit().remove(key).apply();
    }

    public synchronized void clearIdentitySecrets() {
        securePrefs.edit()
                .remove(KEY_ACCESS_TOKEN)
                .remove(KEY_TOKEN_EXPIRES_AT)
                .remove(KEY_IDENTITY_ALIAS)
                .apply();
    }

    public synchronized void clearVpnSecrets() {
        securePrefs.edit()
                .remove(KEY_WIREGUARD_CONF)
                .remove(KEY_WIREGUARD_PROFILE_NAME)
                .apply();
    }

    public boolean isOnboardingDone() {
        return settingsPrefs.getBoolean(SETTING_ONBOARDING_DONE, false);
    }

    public void setOnboardingDone(boolean done) {
        settingsPrefs.edit().putBoolean(SETTING_ONBOARDING_DONE, done).apply();
    }

    public String getThemeMode() {
        return settingsPrefs.getString(SETTING_THEME, DnovaConstants.THEME_DARK);
    }

    public void setThemeMode(String mode) {
        settingsPrefs.edit().putString(SETTING_THEME, mode).apply();
    }

    public boolean isNotificationsEnabled() {
        return settingsPrefs.getBoolean(SETTING_NOTIFICATIONS, true);
    }

    public void setNotificationsEnabled(boolean enabled) {
        settingsPrefs.edit().putBoolean(SETTING_NOTIFICATIONS, enabled).apply();
    }

    public boolean isPresenceEnabled() {
        return settingsPrefs.getBoolean(SETTING_PRESENCE_ENABLED, true);
    }

    public void setPresenceEnabled(boolean enabled) {
        settingsPrefs.edit().putBoolean(SETTING_PRESENCE_ENABLED, enabled).apply();
    }

    public boolean isLanDiscoveryEnabled() {
        return settingsPrefs.getBoolean(SETTING_LAN_ENABLED, true);
    }

    public void setLanDiscoveryEnabled(boolean enabled) {
        settingsPrefs.edit().putBoolean(SETTING_LAN_ENABLED, enabled).apply();
    }

    public boolean isWireGuardSplitLanEnabled() {
        return settingsPrefs.getBoolean(KEY_WIREGUARD_SPLIT_LAN, true);
    }

    public void setWireGuardSplitLanEnabled(boolean enabled) {
        settingsPrefs.edit().putBoolean(KEY_WIREGUARD_SPLIT_LAN, enabled).apply();
    }

    public String getWireGuardProfileName() {
        return settingsPrefs.getString(KEY_WIREGUARD_PROFILE_NAME, null);
    }

    public void setWireGuardProfileName(String name) {
        if (name == null) {
            settingsPrefs.edit().remove(KEY_WIREGUARD_PROFILE_NAME).apply();
        } else {
            settingsPrefs.edit().putString(KEY_WIREGUARD_PROFILE_NAME, name).apply();
        }
    }

    public int getP2pListenPort(int defaultPort) {
        return settingsPrefs.getInt(SETTING_P2P_PORT, defaultPort);
    }

    public void setP2pListenPort(int port) {
        settingsPrefs.edit().putInt(SETTING_P2P_PORT, port).apply();
    }
}

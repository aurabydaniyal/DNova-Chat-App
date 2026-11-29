package com.example.dnova.core;

import android.util.Log;

import java.util.regex.Pattern;

/**
 * Privacy-conscious logger that redacts Bearer tokens, signatures, private keys,
 * and WireGuard secrets before emitting anything to Logcat or local diagnostics.
 */
public final class SafeLogger {

    private static final String TAG_PREFIX = "DNOVA/";
    private static final Pattern BEARER_PATTERN = Pattern.compile("(?i)(Bearer\\s+)[A-Za-z0-9._\\-+/=]+");
    private static final Pattern TOKEN_PATTERN = Pattern.compile("dnova_at_[A-Za-z0-9._\\-]+");
    private static final Pattern WG_PRIV_PATTERN = Pattern.compile("(?i)(PrivateKey\\s*=\\s*)[^\\r\\n]+");
    private static final Pattern WG_PSK_PATTERN = Pattern.compile("(?i)(PresharedKey\\s*=\\s*)[^\\r\\n]+");

    private SafeLogger() {
    }

    public static String sanitize(String input) {
        if (input == null) {
            return "";
        }
        String out = BEARER_PATTERN.matcher(input).replaceAll("$1[REDACTED]");
        out = TOKEN_PATTERN.matcher(out).replaceAll("dnova_at_[REDACTED]");
        out = WG_PRIV_PATTERN.matcher(out).replaceAll("$1[REDACTED]");
        out = WG_PSK_PATTERN.matcher(out).replaceAll("$1[REDACTED]");
        return out;
    }

    public static void i(String tag, String msg) {
        Log.i(TAG_PREFIX + tag, sanitize(msg));
    }

    public static void w(String tag, String msg) {
        Log.w(TAG_PREFIX + tag, sanitize(msg));
    }

    public static void e(String tag, String msg, Throwable t) {
        String err = t != null ? t.getClass().getSimpleName() + ": " + sanitize(t.getMessage()) : "";
        Log.e(TAG_PREFIX + tag, sanitize(msg) + (err.isEmpty() ? "" : " | " + err));
    }
}

package com.example.dnova.core;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Exact client-side parity with DNOVA backend `validation/username.js` and `openapi.yaml`.
 * Backend remains authoritative; client validates immediately for responsive UX.
 */
public final class UsernameValidator {

    public static final int MIN_LENGTH = 3;
    public static final int MAX_LENGTH = 20;
    private static final Pattern USERNAME_REGEX = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{2,19}$");
    private static final Pattern SEARCH_QUERY_REGEX = Pattern.compile("^[A-Za-z0-9_]{0,20}$");

    public static final Set<String> RESERVED_USERNAMES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "account",
            "admin",
            "administrator",
            "anonymous",
            "api",
            "auth",
            "bot",
            "dnova",
            "dnova_official",
            "guest",
            "health",
            "help",
            "identity",
            "local",
            "localhost",
            "login",
            "logout",
            "me",
            "mod",
            "moderator",
            "null",
            "official",
            "presence",
            "profile",
            "register",
            "registrations",
            "revoke",
            "root",
            "search",
            "security",
            "self",
            "server",
            "settings",
            "status",
            "support",
            "system",
            "undefined",
            "unknown",
            "users",
            "verify",
            "vpn",
            "wireguard"
    )));

    private UsernameValidator() {
    }

    public static final class ValidationResult {
        public final boolean valid;
        public final String errorCode;
        public final String errorMessage;
        public final String normalizedDisplay;
        public final String usernameKey;

        private ValidationResult(boolean valid, String errorCode, String errorMessage,
                                 String normalizedDisplay, String usernameKey) {
            this.valid = valid;
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
            this.normalizedDisplay = normalizedDisplay;
            this.usernameKey = usernameKey;
        }

        public static ValidationResult ok(String display, String key) {
            return new ValidationResult(true, null, null, display, key);
        }

        public static ValidationResult error(String code, String message) {
            return new ValidationResult(false, code, message, null, null);
        }
    }

    public static boolean isStrictVisibleAscii(String value) {
        if (value == null) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x21 || c > 0x7E) {
                return false;
            }
        }
        return true;
    }

    public static ValidationResult validateForRegistration(String rawUsername) {
        if (rawUsername == null || rawUsername.isEmpty()) {
            return ValidationResult.error("USERNAME_INVALID", "Enter a username.");
        }

        String nfc = Normalizer.normalize(rawUsername, Normalizer.Form.NFC);
        if (!rawUsername.equals(nfc) || !isStrictVisibleAscii(rawUsername)) {
            return ValidationResult.error("USERNAME_INVALID",
                    "Use only ASCII letters, digits, and underscores with no spaces or Unicode characters.");
        }

        if (rawUsername.length() < MIN_LENGTH || rawUsername.length() > MAX_LENGTH) {
            return ValidationResult.error("USERNAME_INVALID",
                    "Username must be between 3 and 20 characters long.");
        }

        if (!USERNAME_REGEX.matcher(rawUsername).matches()) {
            return ValidationResult.error("USERNAME_INVALID",
                    "Username must start with a letter (A-Z) and use only letters, digits, or underscores.");
        }

        String usernameKey = rawUsername.toLowerCase(Locale.US);
        if (RESERVED_USERNAMES.contains(usernameKey)) {
            return ValidationResult.error("USERNAME_RESERVED",
                    "That username is reserved and cannot be registered.");
        }

        return ValidationResult.ok(rawUsername, usernameKey);
    }

    public static boolean isValidSyntaxOnly(String rawUsername) {
        if (rawUsername == null) {
            return false;
        }
        String nfc = Normalizer.normalize(rawUsername, Normalizer.Form.NFC);
        return rawUsername.equals(nfc)
                && isStrictVisibleAscii(rawUsername)
                && rawUsername.length() >= MIN_LENGTH
                && rawUsername.length() <= MAX_LENGTH
                && USERNAME_REGEX.matcher(rawUsername).matches();
    }

    public static boolean isValidSearchQuery(String query) {
        if (query == null) {
            return true;
        }
        return SEARCH_QUERY_REGEX.matcher(query).matches();
    }

    public static String toKey(String username) {
        return username == null ? "" : username.toLowerCase(Locale.US);
    }
}

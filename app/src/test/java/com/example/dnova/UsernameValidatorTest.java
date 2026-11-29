package com.example.dnova;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.example.dnova.core.UsernameValidator;

import org.junit.Test;

/**
 * Verifies exact client/server username policy parity with DNOVA backend (`validation/username.js`).
 */
public class UsernameValidatorTest {

    @Test
    public void acceptsValidAsciiUsernamesAndNormalizesCaseKey() {
        UsernameValidator.ValidationResult r1 = UsernameValidator.validateForRegistration("Alice_01");
        assertTrue(r1.valid);
        assertEquals("Alice_01", r1.normalizedDisplay);
        assertEquals("alice_01", r1.usernameKey);

        UsernameValidator.ValidationResult r2 = UsernameValidator.validateForRegistration("bob_dev_2026");
        assertTrue(r2.valid);
        assertEquals("bob_dev_2026", r2.normalizedDisplay);
        assertEquals("bob_dev_2026", r2.usernameKey);

        // Leading/trailing whitespace is strictly rejected to match backend policy
        assertFalse(UsernameValidator.validateForRegistration("  bob_dev_2026  ").valid);

        // Exact boundary lengths: 3 and 20
        assertTrue(UsernameValidator.validateForRegistration("abc").valid);
        assertTrue(UsernameValidator.validateForRegistration("a1234567890123456789").valid);
    }

    @Test
    public void rejectsTooShortTooLongAndBadLeadingChar() {
        assertFalse(UsernameValidator.validateForRegistration("").valid);
        assertFalse(UsernameValidator.validateForRegistration("ab").valid);
        assertFalse(UsernameValidator.validateForRegistration("a12345678901234567890").valid); // 21 chars
        assertFalse(UsernameValidator.validateForRegistration("1alice").valid);
        assertFalse(UsernameValidator.validateForRegistration("_alice").valid);
        assertFalse(UsernameValidator.validateForRegistration("alice-bob").valid);
        assertFalse(UsernameValidator.validateForRegistration("alice bob").valid);
        assertFalse(UsernameValidator.validateForRegistration("alice.bob").valid);
    }

    @Test
    public void rejectsNonAsciiHomoglyphsAndControlCharacters() {
        // Cyrillic 'а' (U+0430) homoglyph attack
        assertFalse(UsernameValidator.validateForRegistration("\u0430lice_1").valid);
        // Zero-width space / control character
        assertFalse(UsernameValidator.validateForRegistration("alice\u200B1").valid);
        assertFalse(UsernameValidator.validateForRegistration("alice\n1").valid);
        // Emoji
        assertFalse(UsernameValidator.validateForRegistration("alice🚀").valid);
    }

    @Test
    public void rejectsReservedNamesCaseInsensitively() {
        String[] reservedSamples = {
                "admin", "ADMIN", "Administrator", "root", "system", "support",
                "dnova", "DNOVA", "api", "auth", "presence", "wireguard", "vpn",
                "localhost", "null", "undefined", "security", "moderator", "official"
        };
        for (String name : reservedSamples) {
            UsernameValidator.ValidationResult res = UsernameValidator.validateForRegistration(name);
            assertFalse("Expected reserved username to be rejected: " + name, res.valid);
            assertEquals("USERNAME_RESERVED", res.errorCode);
        }
    }

    @Test
    public void validatesOnlineSearchQuerySafety() {
        assertTrue(UsernameValidator.isValidSearchQuery(""));
        assertTrue(UsernameValidator.isValidSearchQuery("ali_01"));
        assertFalse(UsernameValidator.isValidSearchQuery("ali; DROP TABLE"));
        assertFalse(UsernameValidator.isValidSearchQuery("ali%"));
        assertFalse(UsernameValidator.isValidSearchQuery("a12345678901234567890")); // > 20
    }
}

package com.example.dnova.data.remote;

import java.util.List;

/**
 * Exact Gson DTOs matching DNOVA Backend OpenAPI 3.1 contract (`openapi/openapi.yaml`).
 */
public final class ApiModels {

    private ApiModels() {
    }

    public static class HealthResponse {
        public String status;
        public String service;
        public String version;
        public String apiVersion;
        public String timestamp;
    }

    public static class IdentityChallengeRequest {
        public String purpose;

        public IdentityChallengeRequest(String purpose) {
            this.purpose = purpose;
        }
    }

    public static class AuthChallengeRequest {
        public String username;

        public AuthChallengeRequest(String username) {
            this.username = username;
        }
    }

    public static class SigningSpec {
        public String domain;
        public List<String> supportedAlgorithms;
    }

    public static class ChallengeResponse {
        public String challengeId;
        public String challenge;
        public String purpose;
        public String issuedAt;
        public String expiresAt;
        public SigningSpec signingSpec;
    }

    public static class DeviceKeyInput {
        public String algorithm;
        public String publicKey;

        public DeviceKeyInput(String algorithm, String publicKey) {
            this.algorithm = algorithm;
            this.publicKey = publicKey;
        }
    }

    public static class RegistrationRequest {
        public String username;
        public String challengeId;
        public String signature;
        public DeviceKeyInput deviceKey;

        public RegistrationRequest(String username, String challengeId, String signature, DeviceKeyInput deviceKey) {
            this.username = username;
            this.challengeId = challengeId;
            this.signature = signature;
            this.deviceKey = deviceKey;
        }
    }

    public static class AuthVerifyRequest {
        public String username;
        public String challengeId;
        public String signature;

        public AuthVerifyRequest(String username, String challengeId, String signature) {
            this.username = username;
            this.challengeId = challengeId;
            this.signature = signature;
        }
    }

    public static class RotateKeyRequest {
        public String challengeId;
        public DeviceKeyInput newDeviceKey;
        public String currentKeySignature;
        public String newKeySignature;

        public RotateKeyRequest(String challengeId, DeviceKeyInput newDeviceKey,
                                String currentKeySignature, String newKeySignature) {
            this.challengeId = challengeId;
            this.newDeviceKey = newDeviceKey;
            this.currentKeySignature = currentKeySignature;
            this.newKeySignature = newKeySignature;
        }
    }

    public static class SelfUserView {
        public String userId;
        public String username;
        public String usernameKey;
        public String deviceKeyId;
        public String keyAlgorithm;
        public String deviceFingerprint;
        public String status;
        public String createdAt;
    }

    public static class DeviceCredential {
        public String accessToken;
        public String tokenType;
        public String expiresAt;
    }

    public static class EnrollmentAuthResponse {
        public SelfUserView user;
        public DeviceCredential credential;
    }

    public static class RevokeResponse {
        public boolean revoked;
        public String revokedAt;
    }

    public static class PresenceHeartbeatResponse {
        public String status;
        public String username;
        public String expiresAt;
        public int ttlSeconds;
        public int recommendedIntervalSeconds;
    }

    public static class PresenceOfflineResponse {
        public String status;
        public String updatedAt;
    }

    public static class OnlineSearchUserItem {
        public String username;
        public String fingerprintHint;
        public String presence;
    }

    public static class UserSearchResponse {
        public List<OnlineSearchUserItem> items;
        public String nextCursor;
    }

    public static class PublicUserProfile {
        public String username;
        public String status;
        public String keyAlgorithm;
        public String devicePublicKey;
        public String deviceFingerprint;
        public String fingerprintHint;
        public String presence;
    }

    public static class PublicUserProfileResponse {
        public PublicUserProfile user;
    }

    public static class ErrorDetail {
        public String code;
        public String message;
    }

    public static class ErrorResponse {
        public ErrorDetail error;
    }
}

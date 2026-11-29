package com.example.dnova.data.repository;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.dnova.core.AppExecutors;
import com.example.dnova.core.DnovaConstants;
import com.example.dnova.core.SafeLogger;
import com.example.dnova.core.UsernameValidator;
import com.example.dnova.data.db.DnovaDatabase;
import com.example.dnova.data.db.entity.LocalIdentityEntity;
import com.example.dnova.data.db.entity.PeerEntity;
import com.example.dnova.data.remote.ApiModels;
import com.example.dnova.data.remote.DnovaApiClient;
import com.example.dnova.network.transport.PeerConnectionManager;
import com.example.dnova.security.DeviceIdentityCrypto;
import com.example.dnova.security.SecureVault;

import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Manages DNOVA cryptographic device identity, automatic username registration,
 * Bearer token authentication/refresh/revocation, dual-signed key rotation,
 * ephemeral presence heartbeats (30s interval / 90s TTL), online directory search,
 * and peer public-key verification.
 */
public class IdentityRepository {

    public interface Callback<T> {
        void onSuccess(T result);
        void onError(String code, String message);
    }

    private final DnovaDatabase db;
    private final DnovaApiClient apiClient;
    private final SecureVault vault;
    private final AppExecutors executors;
    private final PeerConnectionManager connectionManager;

    private final MutableLiveData<String> presenceStatusLive = new MutableLiveData<>("Offline");
    private final MutableLiveData<Boolean> onlinePresenceActiveLive = new MutableLiveData<>(false);

    private ScheduledFuture<?> heartbeatTask;
    private volatile boolean presenceRunning = false;

    public IdentityRepository(DnovaDatabase db,
                              DnovaApiClient apiClient,
                              SecureVault vault,
                              AppExecutors executors,
                              PeerConnectionManager connectionManager) {
        this.db = db;
        this.apiClient = apiClient;
        this.vault = vault;
        this.executors = executors;
        this.connectionManager = connectionManager;
    }

    public LiveData<LocalIdentityEntity> observeIdentity() {
        return db.localIdentityDao().observe();
    }

    public LocalIdentityEntity getIdentitySync() {
        return db.localIdentityDao().getSync();
    }

    public LiveData<String> observePresenceStatus() {
        return presenceStatusLive;
    }

    public LiveData<Boolean> observeOnlinePresenceActive() {
        return onlinePresenceActiveLive;
    }

    public void checkHealth(Callback<ApiModels.HealthResponse> callback) {
        executors.networkIO().execute(() -> {
            try {
                ApiModels.HealthResponse resp = apiClient.getHealth();
                postSuccess(callback, resp);
            } catch (DnovaApiClient.ApiException e) {
                postError(callback, e.errorCode, e.getMessage());
            }
        });
    }

    /**
     * Full automatic registration flow:
     * 1. Validate username locally with exact backend parity
     * 2. Ensure Android Keystore EC P-256 identity keypair exists
     * 3. Request short-lived server challenge (POST /api/v1/identity/challenge)
     * 4. Sign canonical DNOVA-REGISTER-V1 payload inside Android Keystore
     * 5. Submit POST /api/v1/registrations (immediate automatic activation)
     * 6. Persist non-secret identity in Room and encrypted Bearer token in SecureVault
     */
    public void registerUsername(String desiredUsername, Callback<LocalIdentityEntity> callback) {
        UsernameValidator.ValidationResult validation =
                UsernameValidator.validateForRegistration(desiredUsername);
        if (!validation.valid) {
            postError(callback, validation.errorCode, validation.errorMessage);
            return;
        }

        executors.networkIO().execute(() -> {
            try {
                String alias = vault.getSecret(SecureVault.KEY_IDENTITY_ALIAS);
                DeviceIdentityCrypto.GeneratedIdentityKey keyInfo = null;
                if (alias != null && !alias.isEmpty()) {
                    keyInfo = DeviceIdentityCrypto.getExistingKeystoreIdentity(alias);
                }
                if (keyInfo == null) {
                    alias = DnovaConstants.IDENTITY_KEY_ALIAS_PREFIX
                            + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
                    keyInfo = DeviceIdentityCrypto.generateKeystoreIdentity(alias);
                    vault.putSecret(SecureVault.KEY_IDENTITY_ALIAS, alias);
                }

                ApiModels.ChallengeResponse challenge = apiClient.issueIdentityChallenge("registration");
                String canonical = DeviceIdentityCrypto.buildRegistrationPayload(
                        challenge.challengeId,
                        challenge.challenge,
                        validation.usernameKey,
                        keyInfo.publicKeySpkiBase64
                );
                String signature = DeviceIdentityCrypto.signWithKeystore(alias, canonical);

                ApiModels.RegistrationRequest req = new ApiModels.RegistrationRequest(
                        validation.normalizedDisplay,
                        challenge.challengeId,
                        signature,
                        new ApiModels.DeviceKeyInput(
                                DnovaConstants.KEY_ALGORITHM_ECDSA_P256,
                                keyInfo.publicKeySpkiBase64)
                );

                ApiModels.EnrollmentAuthResponse resp = apiClient.registerUsername(req);

                LocalIdentityEntity entity = new LocalIdentityEntity();
                entity.id = 1;
                entity.userId = resp.user.userId;
                entity.username = resp.user.username;
                entity.usernameKey = resp.user.usernameKey;
                entity.deviceKeyId = resp.user.deviceKeyId;
                entity.keyAlgorithm = resp.user.keyAlgorithm;
                entity.keystoreAlias = alias;
                entity.devicePublicKey = keyInfo.publicKeySpkiBase64;
                entity.deviceFingerprint = resp.user.deviceFingerprint;
                entity.status = resp.user.status;
                entity.createdAt = resp.user.createdAt;

                db.localIdentityDao().upsert(entity);
                vault.putSecret(SecureVault.KEY_ACCESS_TOKEN, resp.credential.accessToken);
                vault.putSecret(SecureVault.KEY_TOKEN_EXPIRES_AT, resp.credential.expiresAt);

                connectionManager.logDiagnostic("API", "INFO",
                        "Registered & automatically activated @" + entity.username);
                postSuccess(callback, entity);
            } catch (DnovaApiClient.ApiException e) {
                connectionManager.logDiagnostic("API", "WARN",
                        "Registration failed (" + e.errorCode + "): " + e.getMessage());
                postError(callback, e.errorCode, e.getMessage());
            } catch (Exception e) {
                SafeLogger.e("IdentityRepo", "Registration crypto/storage failure", e);
                postError(callback, "KEYSTORE_ERROR",
                        "Device key error: " + (e.getMessage() != null ? e.getMessage() : "unknown"));
            }
        });
    }

    /**
     * Re-authenticates the enrolled device via POST /api/v1/auth/challenge -> sign DNOVA-AUTH-V1 -> POST /api/v1/auth/verify.
     */
    public String refreshAccessTokenSync() throws DnovaApiClient.ApiException {
        LocalIdentityEntity id = db.localIdentityDao().getSync();
        if (id == null || id.username.isEmpty() || id.keystoreAlias.isEmpty()) {
            throw new DnovaApiClient.ApiException(401, "NOT_REGISTERED",
                    "No enrolled device identity found.", false);
        }
        try {
            ApiModels.ChallengeResponse challenge = apiClient.issueAuthChallenge(id.username);
            String payload = DeviceIdentityCrypto.buildAuthPayload(
                    challenge.challengeId, challenge.challenge, id.usernameKey);
            String signature = DeviceIdentityCrypto.signWithKeystore(id.keystoreAlias, payload);

            ApiModels.EnrollmentAuthResponse resp = apiClient.verifyDeviceAuth(
                    new ApiModels.AuthVerifyRequest(id.username, challenge.challengeId, signature));

            vault.putSecret(SecureVault.KEY_ACCESS_TOKEN, resp.credential.accessToken);
            vault.putSecret(SecureVault.KEY_TOKEN_EXPIRES_AT, resp.credential.expiresAt);
            connectionManager.logDiagnostic("API", "INFO", "Refreshed device session token.");
            return resp.credential.accessToken;
        } catch (DnovaApiClient.ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new DnovaApiClient.ApiException(0, "SIGNING_ERROR",
                    "Failed to sign authentication challenge with Android Keystore.", false);
        }
    }

    public void refreshAccessToken(Callback<String> callback) {
        executors.networkIO().execute(() -> {
            try {
                String token = refreshAccessTokenSync();
                postSuccess(callback, token);
            } catch (DnovaApiClient.ApiException e) {
                postError(callback, e.errorCode, e.getMessage());
            }
        });
    }

    public void revokeCurrentSession(Callback<Boolean> callback) {
        executors.networkIO().execute(() -> {
            try {
                String token = vault.getSecret(SecureVault.KEY_ACCESS_TOKEN);
                if (token != null && !token.isEmpty()) {
                    apiClient.revokeCredential(token);
                }
                vault.removeSecret(SecureVault.KEY_ACCESS_TOKEN);
                vault.removeSecret(SecureVault.KEY_TOKEN_EXPIRES_AT);
                stopPresenceHeartbeat(false);
                connectionManager.logDiagnostic("API", "INFO", "Revoked current device session token.");
                postSuccess(callback, true);
            } catch (DnovaApiClient.ApiException e) {
                postError(callback, e.errorCode, e.getMessage());
            }
        });
    }

    /**
     * Securely rotates the device key using dual Keystore signatures (current + new) over DNOVA-ROTATE-KEY-V1.
     */
    public void rotateDeviceKey(Callback<LocalIdentityEntity> callback) {
        executors.networkIO().execute(() -> {
            String newAlias = null;
            try {
                LocalIdentityEntity current = db.localIdentityDao().getSync();
                if (current == null) {
                    postError(callback, "NOT_REGISTERED", "No identity enrolled.");
                    return;
                }
                String token = ensureValidTokenSync();
                newAlias = DnovaConstants.IDENTITY_KEY_ALIAS_PREFIX
                        + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
                DeviceIdentityCrypto.GeneratedIdentityKey newKey =
                        DeviceIdentityCrypto.generateKeystoreIdentity(newAlias);

                ApiModels.ChallengeResponse challenge = apiClient.issueIdentityChallenge("key_rotation");
                String canonical = DeviceIdentityCrypto.buildKeyRotationPayload(
                        challenge.challengeId,
                        challenge.challenge,
                        current.usernameKey,
                        current.devicePublicKey,
                        newKey.publicKeySpkiBase64
                );

                String currentSig = DeviceIdentityCrypto.signWithKeystore(current.keystoreAlias, canonical);
                String newSig = DeviceIdentityCrypto.signWithKeystore(newAlias, canonical);

                ApiModels.RotateKeyRequest req = new ApiModels.RotateKeyRequest(
                        challenge.challengeId,
                        new ApiModels.DeviceKeyInput(DnovaConstants.KEY_ALGORITHM_ECDSA_P256, newKey.publicKeySpkiBase64),
                        currentSig,
                        newSig
                );

                ApiModels.EnrollmentAuthResponse resp = apiClient.rotateDeviceKey(token, req);

                String oldAlias = current.keystoreAlias;
                current.deviceKeyId = resp.user.deviceKeyId;
                current.devicePublicKey = newKey.publicKeySpkiBase64;
                current.deviceFingerprint = resp.user.deviceFingerprint;
                current.keystoreAlias = newAlias;
                db.localIdentityDao().upsert(current);

                vault.putSecret(SecureVault.KEY_IDENTITY_ALIAS, newAlias);
                vault.putSecret(SecureVault.KEY_ACCESS_TOKEN, resp.credential.accessToken);
                vault.putSecret(SecureVault.KEY_TOKEN_EXPIRES_AT, resp.credential.expiresAt);
                DeviceIdentityCrypto.deleteKeystoreAlias(oldAlias);

                connectionManager.logDiagnostic("SECURITY", "INFO", "Rotated enrolled Android Keystore identity key.");
                postSuccess(callback, current);
            } catch (DnovaApiClient.ApiException e) {
                if (newAlias != null) {
                    DeviceIdentityCrypto.deleteKeystoreAlias(newAlias);
                }
                postError(callback, e.errorCode, e.getMessage());
            } catch (Exception e) {
                if (newAlias != null) {
                    DeviceIdentityCrypto.deleteKeystoreAlias(newAlias);
                }
                postError(callback, "KEY_ROTATION_FAILED",
                        "Key rotation failed: " + (e.getMessage() != null ? e.getMessage() : "unknown"));
            }
        });
    }

    public void searchOnlineUsers(String query, int limit, String cursor,
                                  Callback<ApiModels.UserSearchResponse> callback) {
        if (!UsernameValidator.isValidSearchQuery(query)) {
            postError(callback, "VALIDATION_ERROR",
                    "Search query may contain only ASCII letters, digits, or underscores.");
            return;
        }
        executors.networkIO().execute(() -> {
            try {
                ApiModels.UserSearchResponse resp = executeWithAutoRefresh(
                        token -> apiClient.searchOnlineUsers(token, query, limit, cursor));
                postSuccess(callback, resp);
            } catch (DnovaApiClient.ApiException e) {
                postError(callback, e.errorCode, e.getMessage());
            }
        });
    }

    public void lookupAndVerifyPeer(String username, Callback<PeerEntity> callback) {
        executors.networkIO().execute(() -> {
            try {
                ApiModels.PublicUserProfileResponse resp = executeWithAutoRefresh(
                        token -> apiClient.getUserByUsername(token, username));
                ApiModels.PublicUserProfile profile = resp.user;
                String key = UsernameValidator.toKey(profile.username);

                PeerEntity existing = db.peerDao().getByKeySync(key);
                PeerEntity peer = existing != null ? existing : new PeerEntity();
                peer.usernameKey = key;
                peer.username = profile.username;
                peer.keyAlgorithm = profile.keyAlgorithm;
                peer.devicePublicKey = profile.devicePublicKey;
                peer.deviceFingerprint = profile.deviceFingerprint;
                peer.fingerprintHint = profile.fingerprintHint;
                if (!DnovaConstants.TRUST_BLOCKED.equals(peer.trustState)) {
                    peer.trustState = DnovaConstants.TRUST_VERIFIED_DIRECTORY;
                }
                peer.mismatchedFingerprint = null;
                if ("online".equals(profile.presence)) {
                    peer.lastSeenOnlineMs = System.currentTimeMillis();
                }
                db.peerDao().upsert(peer);

                connectionManager.logDiagnostic("API", "INFO",
                        "Verified public key for @" + profile.username + " from directory.");
                postSuccess(callback, peer);
            } catch (DnovaApiClient.ApiException e) {
                postError(callback, e.errorCode, e.getMessage());
            }
        });
    }

    public synchronized void startPresenceHeartbeat() {
        if (!vault.isPresenceEnabled()) {
            presenceStatusLive.postValue("Offline (paused in settings)");
            onlinePresenceActiveLive.postValue(false);
            return;
        }
        if (presenceRunning) {
            return;
        }
        presenceRunning = true;
        heartbeatTask = executors.scheduler().scheduleWithFixedDelay(
                this::sendSingleHeartbeatInternal,
                0L,
                DnovaConstants.PRESENCE_HEARTBEAT_INTERVAL_MS,
                TimeUnit.MILLISECONDS
        );
    }

    public synchronized void stopPresenceHeartbeat(boolean sendOfflineDelete) {
        presenceRunning = false;
        if (heartbeatTask != null) {
            heartbeatTask.cancel(false);
            heartbeatTask = null;
        }
        onlinePresenceActiveLive.postValue(false);
        presenceStatusLive.postValue("Offline");

        if (sendOfflineDelete) {
            executors.networkIO().execute(() -> {
                try {
                    String token = vault.getSecret(SecureVault.KEY_ACCESS_TOKEN);
                    if (token != null && !token.isEmpty()) {
                        apiClient.clearPresence(token);
                    }
                } catch (Exception ignored) {
                    // Best-effort offline signal; server 90s TTL is automatic fallback
                }
            });
        }
    }

    private void sendSingleHeartbeatInternal() {
        try {
            if (!vault.isPresenceEnabled()) {
                return;
            }
            LocalIdentityEntity id = db.localIdentityDao().getSync();
            if (id == null) {
                return;
            }
            ApiModels.PresenceHeartbeatResponse resp = executeWithAutoRefresh(apiClient::sendHeartbeat);
            onlinePresenceActiveLive.postValue(true);
            presenceStatusLive.postValue("Online in directory (TTL " + resp.ttlSeconds + "s)");
        } catch (DnovaApiClient.ApiException e) {
            onlinePresenceActiveLive.postValue(false);
            if (e.isNetworkError) {
                presenceStatusLive.postValue("Offline (no internet — local P2P unaffected)");
            } else {
                presenceStatusLive.postValue("Presence paused (" + e.errorCode + ")");
            }
        }
    }

    /**
     * Explicit identity reset: revokes active session best-effort, deletes the local Android Keystore
     * private key, wipes local identity, conversations, messages, peers, and transfers.
     * The old username remains permanently bound to the deleted key (no insecure takeover).
     */
    public void resetLocalIdentity(Runnable onComplete) {
        executors.networkIO().execute(() -> {
            stopPresenceHeartbeat(true);
            try {
                String token = vault.getSecret(SecureVault.KEY_ACCESS_TOKEN);
                if (token != null && !token.isEmpty()) {
                    apiClient.revokeCredential(token);
                }
            } catch (Exception ignored) {
            }

            connectionManager.disconnectAll("Identity reset");
            LocalIdentityEntity current = db.localIdentityDao().getSync();
            if (current != null && !current.keystoreAlias.isEmpty()) {
                DeviceIdentityCrypto.deleteKeystoreAlias(current.keystoreAlias);
            }
            String storedAlias = vault.getSecret(SecureVault.KEY_IDENTITY_ALIAS);
            if (storedAlias != null) {
                DeviceIdentityCrypto.deleteKeystoreAlias(storedAlias);
            }

            vault.clearIdentitySecrets();
            db.localIdentityDao().clear();
            db.messageDao().deleteAll();
            db.conversationDao().deleteAll();
            db.fileTransferDao().deleteAll();
            db.peerDao().deleteAll();
            db.diagnosticLogDao().deleteAll();

            if (onComplete != null) {
                executors.mainThread().execute(onComplete);
            }
        });
    }

    private interface TokenAction<T> {
        T run(String token) throws DnovaApiClient.ApiException;
    }

    private String ensureValidTokenSync() throws DnovaApiClient.ApiException {
        String token = vault.getSecret(SecureVault.KEY_ACCESS_TOKEN);
        if (token == null || token.isEmpty()) {
            return refreshAccessTokenSync();
        }
        return token;
    }

    private <T> T executeWithAutoRefresh(TokenAction<T> action) throws DnovaApiClient.ApiException {
        String token = ensureValidTokenSync();
        try {
            return action.run(token);
        } catch (DnovaApiClient.ApiException e) {
            if (e.httpStatus == 401
                    && ("TOKEN_EXPIRED".equals(e.errorCode)
                    || "TOKEN_REVOKED".equals(e.errorCode)
                    || "UNAUTHORIZED".equals(e.errorCode))) {
                String refreshed = refreshAccessTokenSync();
                return action.run(refreshed);
            }
            throw e;
        }
    }

    private <T> void postSuccess(Callback<T> cb, T val) {
        if (cb != null) {
            executors.mainThread().execute(() -> cb.onSuccess(val));
        }
    }

    private <T> void postError(Callback<T> cb, String code, String msg) {
        if (cb != null) {
            executors.mainThread().execute(() -> cb.onError(code, msg));
        }
    }
}

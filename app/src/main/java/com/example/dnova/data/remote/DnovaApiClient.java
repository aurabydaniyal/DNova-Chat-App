package com.example.dnova.data.remote;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.TimeUnit;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Authoritative REST v1 client for the DNOVA Node.js Directory & Identity API.
 * Strictly follows `openapi/openapi.yaml`. Never logs Bearer tokens, signatures,
 * or sensitive response payloads.
 */
public class DnovaApiClient {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private final String baseUrl;
    private final OkHttpClient httpClient;
    private final Gson gson;

    public static class ApiException extends Exception {
        public final int httpStatus;
        public final String errorCode;
        public final boolean isNetworkError;

        public ApiException(int httpStatus, String errorCode, String message, boolean isNetworkError) {
            super(message);
            this.httpStatus = httpStatus;
            this.errorCode = errorCode;
            this.isNetworkError = isNetworkError;
        }
    }

    public DnovaApiClient(String baseUrl) {
        this(baseUrl, new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build());
    }

    public DnovaApiClient(String baseUrl, OkHttpClient httpClient) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.httpClient = httpClient;
        this.gson = new GsonBuilder().create();
    }

    public ApiModels.HealthResponse getHealth() throws ApiException {
        Request request = new Request.Builder()
                .url(baseUrl + "/health")
                .get()
                .header("Accept", "application/json")
                .build();
        return execute(request, ApiModels.HealthResponse.class);
    }

    public ApiModels.ChallengeResponse issueIdentityChallenge(String purpose) throws ApiException {
        String bodyJson = gson.toJson(new ApiModels.IdentityChallengeRequest(
                purpose == null ? "registration" : purpose));
        Request request = new Request.Builder()
                .url(baseUrl + "/api/v1/identity/challenge")
                .post(RequestBody.create(bodyJson, JSON))
                .header("Accept", "application/json")
                .build();
        return execute(request, ApiModels.ChallengeResponse.class);
    }

    public ApiModels.EnrollmentAuthResponse registerUsername(ApiModels.RegistrationRequest payload)
            throws ApiException {
        String bodyJson = gson.toJson(payload);
        Request request = new Request.Builder()
                .url(baseUrl + "/api/v1/registrations")
                .post(RequestBody.create(bodyJson, JSON))
                .header("Accept", "application/json")
                .build();
        return execute(request, ApiModels.EnrollmentAuthResponse.class);
    }

    public ApiModels.ChallengeResponse issueAuthChallenge(String username) throws ApiException {
        String bodyJson = gson.toJson(new ApiModels.AuthChallengeRequest(username));
        Request request = new Request.Builder()
                .url(baseUrl + "/api/v1/auth/challenge")
                .post(RequestBody.create(bodyJson, JSON))
                .header("Accept", "application/json")
                .build();
        return execute(request, ApiModels.ChallengeResponse.class);
    }

    public ApiModels.EnrollmentAuthResponse verifyDeviceAuth(ApiModels.AuthVerifyRequest payload)
            throws ApiException {
        String bodyJson = gson.toJson(payload);
        Request request = new Request.Builder()
                .url(baseUrl + "/api/v1/auth/verify")
                .post(RequestBody.create(bodyJson, JSON))
                .header("Accept", "application/json")
                .build();
        return execute(request, ApiModels.EnrollmentAuthResponse.class);
    }

    public ApiModels.RevokeResponse revokeCredential(String accessToken) throws ApiException {
        Request request = new Request.Builder()
                .url(baseUrl + "/api/v1/auth/revoke")
                .post(RequestBody.create("{}", JSON))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + accessToken)
                .build();
        return execute(request, ApiModels.RevokeResponse.class);
    }

    public ApiModels.EnrollmentAuthResponse rotateDeviceKey(String accessToken,
                                                            ApiModels.RotateKeyRequest payload)
            throws ApiException {
        String bodyJson = gson.toJson(payload);
        Request request = new Request.Builder()
                .url(baseUrl + "/api/v1/auth/rotate-key")
                .post(RequestBody.create(bodyJson, JSON))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + accessToken)
                .build();
        return execute(request, ApiModels.EnrollmentAuthResponse.class);
    }

    public ApiModels.PresenceHeartbeatResponse sendHeartbeat(String accessToken) throws ApiException {
        Request request = new Request.Builder()
                .url(baseUrl + "/api/v1/presence/heartbeat")
                .post(RequestBody.create("{}", JSON))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + accessToken)
                .build();
        return execute(request, ApiModels.PresenceHeartbeatResponse.class);
    }

    public ApiModels.PresenceOfflineResponse clearPresence(String accessToken) throws ApiException {
        Request request = new Request.Builder()
                .url(baseUrl + "/api/v1/presence")
                .delete()
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + accessToken)
                .build();
        return execute(request, ApiModels.PresenceOfflineResponse.class);
    }

    public ApiModels.UserSearchResponse searchOnlineUsers(String accessToken, String query,
                                                          int limit, String cursor) throws ApiException {
        HttpUrl parsed = HttpUrl.parse(baseUrl + "/api/v1/users/search");
        if (parsed == null) {
            throw new ApiException(0, "INVALID_URL", "Invalid API base URL.", false);
        }
        HttpUrl.Builder urlBuilder = parsed.newBuilder();
        if (query != null && !query.isEmpty()) {
            urlBuilder.addQueryParameter("q", query);
        }
        urlBuilder.addQueryParameter("limit", String.valueOf(Math.max(1, Math.min(50, limit))));
        if (cursor != null && !cursor.isEmpty()) {
            urlBuilder.addQueryParameter("cursor", cursor);
        }

        Request request = new Request.Builder()
                .url(urlBuilder.build())
                .get()
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + accessToken)
                .build();
        return execute(request, ApiModels.UserSearchResponse.class);
    }

    public ApiModels.PublicUserProfileResponse getUserByUsername(String accessToken, String username)
            throws ApiException {
        HttpUrl parsed = HttpUrl.parse(baseUrl + "/api/v1/users");
        if (parsed == null) {
            throw new ApiException(0, "INVALID_URL", "Invalid API base URL.", false);
        }
        HttpUrl url = parsed.newBuilder().addPathSegment(username).build();
        Request request = new Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + accessToken)
                .build();
        return execute(request, ApiModels.PublicUserProfileResponse.class);
    }

    private <T> T execute(Request request, Class<T> responseType) throws ApiException {
        try (Response response = httpClient.newCall(request).execute()) {
            ResponseBody body = response.body();
            String raw = body != null ? body.string() : "";

            if (response.isSuccessful()) {
                T parsed = gson.fromJson(raw, responseType);
                if (parsed == null) {
                    throw new ApiException(response.code(), "EMPTY_RESPONSE",
                            "Server returned an empty response.", false);
                }
                return parsed;
            }

            String errorCode = "HTTP_" + response.code();
            String errorMsg = "Request failed (HTTP " + response.code() + ").";
            try {
                ApiModels.ErrorResponse err = gson.fromJson(raw, ApiModels.ErrorResponse.class);
                if (err != null && err.error != null) {
                    if (err.error.code != null && !err.error.code.isEmpty()) {
                        errorCode = err.error.code;
                    }
                    if (err.error.message != null && !err.error.message.isEmpty()) {
                        errorMsg = err.error.message;
                    }
                }
            } catch (Exception ignored) {
                // Non-JSON error body
            }

            if (response.code() == 429 && "HTTP_429".equals(errorCode)) {
                errorCode = "RATE_LIMITED";
                errorMsg = "Too many requests. Please wait a moment and try again.";
            }

            throw new ApiException(response.code(), errorCode, errorMsg, false);
        } catch (ApiException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new ApiException(0, "TIMEOUT",
                    "Connection timed out. Check your internet connection and retry.", true);
        } catch (UnknownHostException e) {
            throw new ApiException(0, "OFFLINE",
                    "No internet connection available. Local LAN and Wi-Fi Direct remain usable if registered.", true);
        } catch (IOException e) {
            throw new ApiException(0, "NETWORK_ERROR",
                    "Network error while contacting DNOVA directory service.", true);
        }
    }
}

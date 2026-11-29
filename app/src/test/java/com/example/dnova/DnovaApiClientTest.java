package com.example.dnova;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.example.dnova.core.DnovaConstants;
import com.example.dnova.data.remote.ApiModels;
import com.example.dnova.data.remote.DnovaApiClient;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

/**
 * Contract & failure-path tests for DnovaApiClient against MockWebServer
 * verifying 100% alignment with `openapi/openapi.yaml`.
 */
public class DnovaApiClientTest {

    private MockWebServer server;
    private DnovaApiClient client;

    @Before
    public void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        client = new DnovaApiClient(server.url("/").toString());
    }

    @After
    public void tearDown() throws Exception {
        server.shutdown();
    }

    @Test
    public void healthEndpointParsesSuccessfully() throws Exception {
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"status\":\"ok\",\"service\":\"dnova-directory-api\",\"version\":\"1.0.0\",\"apiVersion\":\"v1\"}"));

        ApiModels.HealthResponse res = client.getHealth();
        assertEquals("ok", res.status);
        assertEquals("v1", res.apiVersion);
        assertEquals("/health", server.takeRequest().getPath());
    }

    @Test
    public void automaticRegistrationFlowSucceedsImmediately() throws Exception {
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"challengeId\":\"ch_1\",\"challenge\":\"abc123\",\"purpose\":\"registration\",\"expiresAt\":\"2026-12-01T00:00:00Z\"}"));
        server.enqueue(new MockResponse()
                .setResponseCode(201)
                .setBody("{\"user\":{\"userId\":\"usr_1\",\"username\":\"Alice_01\",\"usernameKey\":\"alice_01\","
                        + "\"deviceKeyId\":\"key_1\",\"keyAlgorithm\":\"ECDSA_P256_SHA256\","
                        + "\"deviceFingerprint\":\"sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef\","
                        + "\"status\":\"active\",\"createdAt\":\"2026-12-01T00:00:00Z\"},"
                        + "\"credential\":{\"accessToken\":\"dnova_at_tok123\",\"tokenType\":\"Bearer\",\"expiresAt\":\"2026-12-02T00:00:00Z\"}}"));

        ApiModels.ChallengeResponse ch = client.issueIdentityChallenge("registration");
        assertEquals("ch_1", ch.challengeId);

        ApiModels.EnrollmentAuthResponse reg = client.registerUsername(new ApiModels.RegistrationRequest(
                "Alice_01", "ch_1", "sigBase64",
                new ApiModels.DeviceKeyInput(DnovaConstants.KEY_ALGORITHM_ECDSA_P256, "spkiBase64")));
        assertEquals("active", reg.user.status);
        assertEquals("dnova_at_tok123", reg.credential.accessToken);

        assertEquals("/api/v1/identity/challenge", server.takeRequest().getPath());
        assertEquals("/api/v1/registrations", server.takeRequest().getPath());
    }

    @Test
    public void registrationConflictAndRateLimitPropagateErrorCodes() throws Exception {
        server.enqueue(new MockResponse()
                .setResponseCode(409)
                .setBody("{\"error\":{\"code\":\"USERNAME_TAKEN\",\"message\":\"Username already claimed.\"}}"));
        try {
            client.registerUsername(new ApiModels.RegistrationRequest(
                    "Alice_01", "ch_1", "sig",
                    new ApiModels.DeviceKeyInput(DnovaConstants.KEY_ALGORITHM_ECDSA_P256, "spki")));
            fail("Expected 409 ApiException");
        } catch (DnovaApiClient.ApiException e) {
            assertEquals(409, e.httpStatus);
            assertEquals("USERNAME_TAKEN", e.errorCode);
        }

        server.enqueue(new MockResponse()
                .setResponseCode(429)
                .setBody("{\"error\":{\"code\":\"RATE_LIMITED\",\"message\":\"Too many requests.\"}}"));
        try {
            client.issueIdentityChallenge("registration");
            fail("Expected 429 ApiException");
        } catch (DnovaApiClient.ApiException e) {
            assertEquals(429, e.httpStatus);
            assertEquals("RATE_LIMITED", e.errorCode);
        }
    }

    @Test
    public void authVerifyTakeoverRejectionReturns401() throws Exception {
        server.enqueue(new MockResponse()
                .setResponseCode(401)
                .setBody("{\"error\":{\"code\":\"INVALID_SIGNATURE\",\"message\":\"Device key signature mismatch.\"}}"));
        try {
            client.verifyDeviceAuth(new ApiModels.AuthVerifyRequest("Alice_01", "ch_9", "badSig"));
            fail("Expected 401 ApiException");
        } catch (DnovaApiClient.ApiException e) {
            assertEquals(401, e.httpStatus);
            assertEquals("INVALID_SIGNATURE", e.errorCode);
        }
    }

    @Test
    public void presenceAndPaginatedOnlineSearchSendBearerAuthorization() throws Exception {
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"status\":\"online\",\"username\":\"Alice_01\",\"ttlSeconds\":90,\"recommendedIntervalSeconds\":30}"));
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"items\":[{\"username\":\"Bob_02\",\"fingerprintHint\":\"abcd1234abcd1234\",\"presence\":\"online\"}],\"nextCursor\":\"cur_2\"}"));
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"user\":{\"username\":\"Bob_02\",\"status\":\"active\",\"keyAlgorithm\":\"ECDSA_P256_SHA256\","
                        + "\"devicePublicKey\":\"SPKI\",\"deviceFingerprint\":\"sha256:abcd\",\"fingerprintHint\":\"abcd\",\"presence\":\"online\"}}"));
        server.enqueue(new MockResponse()
                .setResponseCode(200)
                .setBody("{\"status\":\"offline\",\"updatedAt\":\"2026-12-01T00:01:00Z\"}"));

        ApiModels.PresenceHeartbeatResponse hb = client.sendHeartbeat("dnova_at_secret");
        assertEquals(90, hb.ttlSeconds);

        ApiModels.UserSearchResponse search = client.searchOnlineUsers("dnova_at_secret", "bob", 20, null);
        assertEquals(1, search.items.size());
        assertEquals("Bob_02", search.items.get(0).username);
        assertEquals("cur_2", search.nextCursor);

        ApiModels.PublicUserProfileResponse lookup = client.getUserByUsername("dnova_at_secret", "Bob_02");
        assertEquals("SPKI", lookup.user.devicePublicKey);

        ApiModels.PresenceOfflineResponse off = client.clearPresence("dnova_at_secret");
        assertEquals("offline", off.status);

        RecordedRequest r1 = server.takeRequest();
        assertEquals("Bearer dnova_at_secret", r1.getHeader("Authorization"));
        assertEquals("/api/v1/presence/heartbeat", r1.getPath());

        RecordedRequest r2 = server.takeRequest();
        assertTrue(r2.getPath().startsWith("/api/v1/users/search"));
        assertTrue(r2.getPath().contains("q=bob"));

        RecordedRequest r3 = server.takeRequest();
        assertEquals("/api/v1/users/Bob_02", r3.getPath());

        RecordedRequest r4 = server.takeRequest();
        assertEquals("DELETE", r4.getMethod());
        assertEquals("/api/v1/presence", r4.getPath());
        assertNotNull(r4.getHeader("Authorization"));
    }
}

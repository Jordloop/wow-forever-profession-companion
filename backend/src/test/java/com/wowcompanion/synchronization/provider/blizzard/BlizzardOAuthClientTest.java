package com.wowcompanion.synchronization.provider.blizzard;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlizzardOAuthClientTest {
    private static final Instant NOW = Instant.parse("2026-12-04T16:00:00Z");
    private static final String CLIENT_ID = "synthetic-client-id";
    private static final String CLIENT_SECRET = "synthetic-client-secret";

    @Test
    void exchangesBackendCredentialsAndReusesTokenUntilRefreshWindow() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            server.enqueue(200, tokenResponse("first-token", 100));
            server.enqueue(200, tokenResponse("second-token", 100));
            MutableClock clock = new MutableClock(NOW);
            BlizzardOAuthClient client = oauthClient(server, clock, credentials());

            assertEquals("first-token", client.accessToken());
            clock.setInstant(NOW.plusSeconds(89));
            assertEquals("first-token", client.accessToken());
            clock.setInstant(NOW.plusSeconds(90));
            assertEquals("second-token", client.accessToken());

            assertEquals(2, server.requests().size());
            MockBlizzardServer.RecordedRequest request = server.requests().getFirst();
            String basicCredentials = Base64.getEncoder().encodeToString(
                    (CLIENT_ID + ":" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));
            assertEquals("POST", request.method());
            assertEquals("/token", request.path());
            assertEquals("Basic " + basicCredentials, request.authorization());
            assertTrue(request.contentType().startsWith("application/x-www-form-urlencoded"));
            assertEquals("grant_type=client_credentials", request.body());
            assertFalse(credentials().toString().contains(CLIENT_SECRET));
        }
    }

    @Test
    void doesNotCallTokenEndpointWhenCredentialsAreMissing() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            BlizzardProviderProperties missing = new BlizzardProviderProperties("", "");
            BlizzardOAuthClient client = oauthClient(server, new MutableClock(NOW), missing);

            SyncProviderException exception = assertThrows(
                    SyncProviderException.class, client::accessToken);

            assertEquals(FailureClassification.UNAUTHORIZED, exception.classification());
            assertEquals("BLIZZARD_CREDENTIALS_NOT_CONFIGURED", exception.code());
            assertTrue(server.requests().isEmpty());
        }
    }

    @Test
    void mapsUnauthorizedAndRateLimitedResponsesWithoutLeakingResponseBodies() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            server.enqueue(401, "synthetic-client-secret must not escape");
            BlizzardOAuthClient unauthorized = oauthClient(
                    server, new MutableClock(NOW), credentials());
            SyncProviderException unauthorizedFailure = assertThrows(
                    SyncProviderException.class, unauthorized::accessToken);
            assertEquals(FailureClassification.UNAUTHORIZED, unauthorizedFailure.classification());
            assertFalse(unauthorizedFailure.toString().contains(CLIENT_SECRET));

            server.enqueue(429, "synthetic rate-limit body", java.util.Map.of("Retry-After", "5"));
            BlizzardOAuthClient rateLimited = oauthClient(
                    server, new MutableClock(NOW), credentials());
            SyncProviderException rateLimitFailure = assertThrows(
                    SyncProviderException.class, rateLimited::accessToken);
            assertEquals(FailureClassification.RATE_LIMITED, rateLimitFailure.classification());
            assertEquals(NOW.plusSeconds(5), rateLimitFailure.retryAfter());
        }
    }

    @Test
    void ignoresUnrepresentableRetryAfterWithoutLosingRateLimitClassification() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            server.enqueue(429, "synthetic rate-limit body",
                    Map.of("Retry-After", "9223372036854775807"));
            BlizzardOAuthClient client = oauthClient(
                    server, new MutableClock(NOW), credentials());

            SyncProviderException exception = assertThrows(
                    SyncProviderException.class, client::accessToken);

            assertEquals(FailureClassification.RATE_LIMITED, exception.classification());
            assertEquals("BLIZZARD_OAUTH_RATE_LIMITED", exception.code());
            assertNull(exception.retryAfter());
        }
    }

    @Test
    void rejectsMalformedTokenPayloadWithoutExposingIt() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            server.enqueue(200, "{\"access_token\":\"synthetic-client-secret\"");
            BlizzardOAuthClient client = oauthClient(
                    server, new MutableClock(NOW), credentials());

            SyncProviderException exception = assertThrows(
                    SyncProviderException.class, client::accessToken);

            assertEquals(FailureClassification.INVALID_DATA, exception.classification());
            assertEquals("BLIZZARD_OAUTH_RESPONSE_INVALID", exception.code());
            assertFalse(exception.toString().contains(CLIENT_SECRET));
        }
    }

    @Test
    void rejectsEmptyAndNonObjectTokenPayloads() throws Exception {
        for (String body : List.of("", "null", "[]")) {
            try (MockBlizzardServer server = new MockBlizzardServer()) {
                server.enqueue(200, body);
                BlizzardOAuthClient client = oauthClient(
                        server, new MutableClock(NOW), credentials());

                SyncProviderException exception = assertThrows(
                        SyncProviderException.class, client::accessToken);

                assertEquals("BLIZZARD_OAUTH_RESPONSE_INVALID", exception.code());
            }
        }
    }

    @Test
    void classifiesServerAndTransportFailuresWithoutExposingResponseData() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            server.enqueue(503, "synthetic-client-secret must not escape",
                    Map.of("Retry-After", "Fri, 4 Dec 2026 16:00:12 GMT"));
            BlizzardOAuthClient client = oauthClient(
                    server, new MutableClock(NOW), credentials());

            SyncProviderException unavailable = assertThrows(
                    SyncProviderException.class, client::accessToken);

            assertEquals(FailureClassification.TRANSIENT, unavailable.classification());
            assertEquals("BLIZZARD_OAUTH_TEMPORARILY_UNAVAILABLE", unavailable.code());
            assertEquals(NOW.plusSeconds(12), unavailable.retryAfter());
            assertFalse(unavailable.toString().contains(CLIENT_SECRET));

            server.enqueue(408, "synthetic-client-secret must not escape");
            BlizzardOAuthClient timedOut = oauthClient(
                    server, new MutableClock(NOW), credentials());
            SyncProviderException timeout = assertThrows(
                    SyncProviderException.class, timedOut::accessToken);

            assertEquals(FailureClassification.TRANSIENT, timeout.classification());
            assertEquals("BLIZZARD_OAUTH_REQUEST_TIMEOUT", timeout.code());
            assertNull(timeout.retryAfter());
            assertFalse(timeout.toString().contains(CLIENT_SECRET));
        }

        MockBlizzardServer unavailableServer = new MockBlizzardServer();
        URI tokenEndpoint = unavailableServer.baseUri().resolve("/token");
        unavailableServer.close();
        BlizzardOAuthClient unavailableClient = new BlizzardOAuthClient(
                credentials(),
                HttpClient.newHttpClient(),
                new ObjectMapper(),
                new MutableClock(NOW),
                tokenEndpoint);

        SyncProviderException transportFailure = assertThrows(
                SyncProviderException.class, unavailableClient::accessToken);

        assertEquals(FailureClassification.TRANSIENT, transportFailure.classification());
        assertEquals("BLIZZARD_OAUTH_TRANSPORT_FAILED", transportFailure.code());
    }

    private static BlizzardOAuthClient oauthClient(
            MockBlizzardServer server, MutableClock clock, BlizzardProviderProperties properties) {
        HttpClient httpClient = HttpClient.newHttpClient();
        return new BlizzardOAuthClient(
                properties,
                httpClient,
                new ObjectMapper(),
                clock,
                server.baseUri().resolve("/token"));
    }

    private static BlizzardProviderProperties credentials() {
        return new BlizzardProviderProperties(CLIENT_ID, CLIENT_SECRET);
    }

    private static String tokenResponse(String token, long expiresIn) {
        return "{\"access_token\":\"" + token
                + "\",\"token_type\":\"bearer\",\"expires_in\":" + expiresIn + "}";
    }
}

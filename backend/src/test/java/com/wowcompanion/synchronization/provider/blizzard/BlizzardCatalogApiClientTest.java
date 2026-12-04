package com.wowcompanion.synchronization.provider.blizzard;

import java.net.http.HttpClient;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.wowcompanion.synchronization.application.NormalizedBatchValidator;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.provider.SyncProvider.SyncRequest;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlizzardCatalogApiClientTest {
    private static final Instant NOW = Instant.parse("2026-12-04T16:00:00Z");
    private static final Instant SOURCE_OBSERVED_AT = Instant.parse("2026-12-04T15:58:00Z");
    private static final List<Long> RUNTIME_SELECTION = List.of(101L, 102L, 103L, 104L, 105L, 106L, 107L);
    private static final String CLIENT_ID = "synthetic-client-id";
    private static final String CLIENT_SECRET = "synthetic-client-secret";
    private static final String ACCESS_TOKEN = "synthetic-access-token";

    @Test
    void fetchesOnlyRuntimeSelectionAndNormalizesCompleteCatalogBatch() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            server.enqueue(200, tokenResponse());
            Instant retrievedAt = NOW.plusSeconds(120);
            for (int index = 0; index < RUNTIME_SELECTION.size(); index++) {
                Long itemId = RUNTIME_SELECTION.get(index);
                String payload = switch (itemId.intValue()) {
                    case 101 -> item(itemId, "Mock Ore", 5);
                    case 102 -> item(itemId, "Mock Bar", 0);
                    case 103 -> "{\"id\":103,\"name\":\"Unknown Sell Value\"}";
                    default -> item(itemId, "Mock Item " + itemId, 20 + itemId);
                };
                server.enqueue(200, payload, catalogHeaders(index, false));
            }
            MutableClock clock = new MutableClock(retrievedAt);
            BlizzardCatalogApiClient client = catalogClient(server, clock);

            NormalizedBatch.CatalogBatch batch = client.fetch(new ArrayList<>(RUNTIME_SELECTION));

            assertEquals("BLIZZARD", batch.provider());
            assertEquals("Blizzard World of Warcraft Game Data API (static-forever-us)",
                    batch.provenance());
            assertEquals(SOURCE_OBSERVED_AT, batch.sourceObservedAt());
            assertEquals(retrievedAt, batch.retrievedAt());
            assertTrue(batch.complete());
            assertFalse(batch.cached());
            assertEquals(RUNTIME_SELECTION.size(), batch.items().size());
            assertEquals(101L, batch.items().getFirst().canonicalId());
            assertEquals("101", batch.items().getFirst().providerItemId());
            assertEquals("Mock Ore", batch.items().getFirst().name());
            assertEquals(5L, batch.items().getFirst().vendorSellCopper());
            assertEquals(0L, batch.items().get(1).vendorSellCopper());
            assertNull(batch.items().get(2).vendorSellCopper());
            assertTrue(batch.items().stream()
                    .allMatch(item -> item.verificationStatus().equals("PROVIDER_OBSERVED")));
            assertEquals(
                    batch,
                    new NormalizedBatchValidator(100, 100000).validate(
                            SyncWorkflow.CATALOG,
                            "BLIZZARD",
                            new SyncRequest("GLOBAL", null, "execution", "correlation"),
                            batch,
                            batch.retrievedAt()));

            List<MockBlizzardServer.RecordedRequest> requests = server.requests();
            assertEquals(8, requests.size());
            for (int index = 0; index < RUNTIME_SELECTION.size(); index++) {
                MockBlizzardServer.RecordedRequest request = requests.get(index + 1);
                assertEquals("GET", request.method());
                assertEquals("/data/wow/item/" + RUNTIME_SELECTION.get(index)
                        + "?namespace=static-forever-us&locale=en_US", request.path());
                assertEquals("Bearer " + ACCESS_TOKEN, request.authorization());
                assertFalse(request.path().contains("access_token"));
            }
        }
    }

    @Test
    void marksBatchCachedWhenHttpAgeMetadataIsPresent() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            server.enqueue(200, tokenResponse());
            for (int index = 0; index < RUNTIME_SELECTION.size(); index++) {
                long itemId = RUNTIME_SELECTION.get(index);
                server.enqueue(200, item(itemId, "Mock Item " + itemId, 1),
                        catalogHeaders(index, index == 0));
            }
            BlizzardCatalogApiClient client = catalogClient(server, new MutableClock(NOW.plusSeconds(120)));

            NormalizedBatch.CatalogBatch batch = client.fetch(RUNTIME_SELECTION);

            assertTrue(batch.cached());
        }
    }

    @Test
    void rejectsInvalidRuntimeSelectionBeforeRequestingCredentialsOrProviderData() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            BlizzardCatalogApiClient client = catalogClient(
                    server, new MutableClock(NOW));

            SyncProviderException tooSmall = assertThrows(
                    SyncProviderException.class, () -> client.fetch(List.of(101L)));
            SyncProviderException duplicate = assertThrows(
                    SyncProviderException.class,
                    () -> client.fetch(List.of(101L, 101L, 103L, 104L, 105L, 106L, 107L)));
            SyncProviderException invalid = assertThrows(
                    SyncProviderException.class,
                    () -> client.fetch(List.of(0L, 102L, 103L, 104L, 105L, 106L, 107L)));

            assertEquals("BLIZZARD_CATALOG_SELECTION_INVALID", tooSmall.code());
            assertEquals("BLIZZARD_CATALOG_SELECTION_INVALID", duplicate.code());
            assertEquals("BLIZZARD_CATALOG_SELECTION_INVALID", invalid.code());
            assertTrue(server.requests().isEmpty());
        }
    }

    @Test
    void rejectsMismatchedProviderItemIdAndDoesNotReturnPartialBatch() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            server.enqueue(200, tokenResponse());
            server.enqueue(200, item(999L, "Wrong Item", 1), catalogHeaders(0, false));
            BlizzardCatalogApiClient client = catalogClient(
                    server, new MutableClock(NOW));

            SyncProviderException exception = assertThrows(
                    SyncProviderException.class, () -> client.fetch(RUNTIME_SELECTION));

            assertEquals(FailureClassification.INVALID_DATA, exception.classification());
            assertEquals("BLIZZARD_CATALOG_RESPONSE_INVALID", exception.code());
            assertEquals(2, server.requests().size());
        }
    }

    @Test
    void surfacesApiAuthorizationAndRateLimitFailuresWithoutProviderBodies() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            server.enqueue(200, tokenResponse());
            server.enqueue(401, "synthetic-access-token must not escape");
            BlizzardCatalogApiClient unauthorized = catalogClient(
                    server, new MutableClock(NOW));
            SyncProviderException unauthorizedFailure = assertThrows(
                    SyncProviderException.class, () -> unauthorized.fetch(RUNTIME_SELECTION));
            assertEquals(FailureClassification.UNAUTHORIZED, unauthorizedFailure.classification());
            assertFalse(unauthorizedFailure.toString().contains(ACCESS_TOKEN));

            server.enqueue(200, tokenResponse());
            server.enqueue(429, "synthetic rate-limit body", Map.of("Retry-After", "8"));
            BlizzardCatalogApiClient rateLimited = catalogClient(
                    server, new MutableClock(NOW));
            SyncProviderException rateLimitFailure = assertThrows(
                    SyncProviderException.class, () -> rateLimited.fetch(RUNTIME_SELECTION));
            assertEquals(FailureClassification.RATE_LIMITED, rateLimitFailure.classification());
            assertEquals(NOW.plusSeconds(8), rateLimitFailure.retryAfter());
        }
    }

    @Test
    void classifiesCatalogServerFailuresWithoutExposingProviderBodies() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            server.enqueue(200, tokenResponse());
            server.enqueue(408, "synthetic-access-token must not escape");
            BlizzardCatalogApiClient client = catalogClient(
                    server, new MutableClock(NOW));

            SyncProviderException timeout = assertThrows(
                    SyncProviderException.class, () -> client.fetch(RUNTIME_SELECTION));

            assertEquals(FailureClassification.TRANSIENT, timeout.classification());
            assertEquals("BLIZZARD_CATALOG_REQUEST_TIMEOUT", timeout.code());
            assertNull(timeout.retryAfter());
            assertFalse(timeout.toString().contains(ACCESS_TOKEN));

            server.enqueue(200, tokenResponse());
            server.enqueue(503, "synthetic-access-token must not escape",
                    Map.of("Retry-After", "Fri, 4 Dec 2026 16:00:12 GMT"));
            BlizzardCatalogApiClient unavailable = catalogClient(
                    server, new MutableClock(NOW));
            SyncProviderException serviceUnavailable = assertThrows(
                    SyncProviderException.class, () -> unavailable.fetch(RUNTIME_SELECTION));

            assertEquals(FailureClassification.TRANSIENT, serviceUnavailable.classification());
            assertEquals("BLIZZARD_CATALOG_TEMPORARILY_UNAVAILABLE", serviceUnavailable.code());
            assertEquals(NOW.plusSeconds(12), serviceUnavailable.retryAfter());
            assertFalse(serviceUnavailable.toString().contains(ACCESS_TOKEN));
        }
    }

    @Test
    void rejectsMalformedAndNegativeVendorSellValuesInsteadOfCoercingThem() throws Exception {
        for (String sellPrice : List.of("1.5", "-1")) {
            try (MockBlizzardServer server = new MockBlizzardServer()) {
                server.enqueue(200, tokenResponse());
                server.enqueue(200,
                        "{\"id\":101,\"name\":\"Malformed\",\"sell_price\":" + sellPrice + "}",
                        catalogHeaders(0, false));
                BlizzardCatalogApiClient client = catalogClient(
                        server, new MutableClock(NOW));

                SyncProviderException exception = assertThrows(
                        SyncProviderException.class, () -> client.fetch(RUNTIME_SELECTION));

                assertEquals(FailureClassification.INVALID_DATA, exception.classification());
                assertEquals("BLIZZARD_CATALOG_RESPONSE_INVALID", exception.code());
            }
        }
    }

    @Test
    void rejectsEmptyAndNonObjectCatalogPayloads() throws Exception {
        for (String body : List.of("", "null", "[]")) {
            try (MockBlizzardServer server = new MockBlizzardServer()) {
                server.enqueue(200, tokenResponse());
                server.enqueue(200, body, catalogHeaders(0, false));
                BlizzardCatalogApiClient client = catalogClient(
                        server, new MutableClock(NOW));

                SyncProviderException exception = assertThrows(
                        SyncProviderException.class, () -> client.fetch(RUNTIME_SELECTION));

                assertEquals("BLIZZARD_CATALOG_RESPONSE_INVALID", exception.code());
            }
        }
    }

    @Test
    void rejectsCatalogResponsesWithoutSourceModificationTimeInsteadOfUsingResponseDate() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            server.enqueue(200, tokenResponse());
            server.enqueue(200, item(101L, "Mock Ore", 5),
                    Map.of("Date", httpDate(NOW.plusSeconds(5))));
            BlizzardCatalogApiClient client = catalogClient(server, new MutableClock(NOW.plusSeconds(10)));

            SyncProviderException exception = assertThrows(
                    SyncProviderException.class, () -> client.fetch(RUNTIME_SELECTION));

            assertEquals(FailureClassification.INVALID_DATA, exception.classification());
            assertEquals("BLIZZARD_CATALOG_SOURCE_TIMESTAMP_UNAVAILABLE", exception.code());
            assertEquals(2, server.requests().size());
        }
    }

    @Test
    void rejectsSourceModificationTimesLaterThanRetrievalTime() throws Exception {
        try (MockBlizzardServer server = new MockBlizzardServer()) {
            server.enqueue(200, tokenResponse());
            for (int index = 0; index < RUNTIME_SELECTION.size(); index++) {
                long itemId = RUNTIME_SELECTION.get(index);
                Map<String, String> headers = new HashMap<>(catalogHeaders(index, false));
                if (index == RUNTIME_SELECTION.size() - 1) {
                    headers.put("Last-Modified", httpDate(NOW.plusSeconds(1)));
                }
                server.enqueue(200, item(itemId, "Mock Item " + itemId, 1), Map.copyOf(headers));
            }
            BlizzardCatalogApiClient client = catalogClient(server, new MutableClock(NOW));

            SyncProviderException exception = assertThrows(
                    SyncProviderException.class, () -> client.fetch(RUNTIME_SELECTION));

            assertEquals("BLIZZARD_CATALOG_SOURCE_TIMESTAMP_INVALID", exception.code());
        }
    }

    private static BlizzardCatalogApiClient catalogClient(
            MockBlizzardServer server, MutableClock clock) {
        HttpClient httpClient = HttpClient.newHttpClient();
        BlizzardProviderProperties properties =
                new BlizzardProviderProperties(CLIENT_ID, CLIENT_SECRET);
        BlizzardOAuthClient oauthClient = new BlizzardOAuthClient(
                properties,
                httpClient,
                new ObjectMapper(),
                clock,
                server.baseUri().resolve("/token"));
        return new BlizzardCatalogApiClient(
                oauthClient,
                httpClient,
                new ObjectMapper(),
                clock,
                server.baseUri(),
                "static-forever-us",
                "en_US");
    }

    private static String tokenResponse() {
        return "{\"access_token\":\"" + ACCESS_TOKEN
                + "\",\"token_type\":\"bearer\",\"expires_in\":3600}";
    }

    private static String item(long id, String name, long sellPrice) {
        return "{\"id\":" + id + ",\"name\":\"" + name
                + "\",\"sell_price\":" + sellPrice + "}";
    }

    private static Map<String, String> catalogHeaders(int offsetSeconds, boolean cached) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Date", httpDate(NOW.plusSeconds(offsetSeconds)));
        headers.put("Last-Modified", httpDate(SOURCE_OBSERVED_AT.plusSeconds(offsetSeconds)));
        if (cached) {
            headers.put("Age", "0");
        }
        return Map.copyOf(headers);
    }

    private static String httpDate(Instant instant) {
        return DateTimeFormatter.RFC_1123_DATE_TIME.format(instant.atZone(ZoneOffset.UTC));
    }
}

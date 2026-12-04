package com.wowcompanion.synchronization.provider.blizzard;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.synchronization.domain.FailureClassification;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.SyncProviderException;

public final class BlizzardCatalogApiClient {
    private static final URI API_BASE_URI = URI.create("https://us.api.blizzard.com");
    private static final String NAMESPACE = "static-forever-us";
    private static final String LOCALE = "en_US";
    private static final String PROVIDER = "BLIZZARD";
    private static final String ITEM_PROVENANCE = "Blizzard World of Warcraft Game Data API";
    private static final int PILOT_ITEM_COUNT = 7;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private final BlizzardOAuthClient oauthClient;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final URI apiBaseUri;
    private final String namespace;
    private final String locale;

    public BlizzardCatalogApiClient(
            BlizzardOAuthClient oauthClient,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock) {
        this(oauthClient, httpClient, objectMapper, clock, API_BASE_URI, NAMESPACE, LOCALE);
    }

    BlizzardCatalogApiClient(
            BlizzardOAuthClient oauthClient,
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Clock clock,
            URI apiBaseUri,
            String namespace,
            String locale) {
        this.oauthClient = oauthClient;
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.apiBaseUri = apiBaseUri;
        this.namespace = namespace;
        this.locale = locale;
    }

    public NormalizedBatch.CatalogBatch fetch(List<Long> runtimeItemSelection) {
        List<Long> itemIds = validateSelection(runtimeItemSelection);
        String accessToken = oauthClient.accessToken();
        List<CatalogPublication.Item> items = new ArrayList<>(PILOT_ITEM_COUNT);
        List<Instant> sourceDates = new ArrayList<>(PILOT_ITEM_COUNT);
        boolean cached = false;
        for (long itemId : itemIds) {
            HttpResponse<String> response = fetchItem(itemId, accessToken);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw BlizzardHttpResponses.failure(
                        response.statusCode(),
                        "CATALOG",
                        response.headers().firstValue("Retry-After"),
                        clock);
            }
            items.add(normalizeItem(itemId, response.body()));
            Instant lastModified = BlizzardHttpResponses.lastModified(
                    response.headers().firstValue("Last-Modified"))
                    .orElseThrow(BlizzardCatalogApiClient::sourceTimestampUnavailable);
            sourceDates.add(lastModified);
            cached |= BlizzardHttpResponses.sourceCached(response.headers().firstValue("Age"));
        }

        Instant retrievedAt = clock.instant();
        if (sourceDates.stream().anyMatch(date -> date.isAfter(retrievedAt))) {
            throw invalidSourceTimestamp();
        }
        Instant sourceObservedAt = sourceDates.stream()
                .min(Comparator.naturalOrder())
                .orElseThrow(BlizzardCatalogApiClient::sourceTimestampUnavailable);
        String batchProvenance = ITEM_PROVENANCE + " (" + namespace + ")";
        return new NormalizedBatch.CatalogBatch(
                PROVIDER,
                batchProvenance,
                sourceObservedAt,
                retrievedAt,
                true,
                cached,
                items);
    }

    private HttpResponse<String> fetchItem(long itemId, String accessToken) {
        URI itemUri = apiBaseUri.resolve("/data/wow/item/" + itemId
                + "?namespace=" + URLEncoder.encode(namespace, StandardCharsets.UTF_8)
                + "&locale=" + URLEncoder.encode(locale, StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(itemUri)
                .timeout(REQUEST_TIMEOUT)
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/json")
                .GET()
                .build();
        try {
            return httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SyncProviderException(
                    FailureClassification.TRANSIENT,
                    "BLIZZARD_CATALOG_REQUEST_INTERRUPTED",
                    null);
        } catch (IOException exception) {
            throw new SyncProviderException(
                    FailureClassification.TRANSIENT,
                    "BLIZZARD_CATALOG_TRANSPORT_FAILED",
                    null);
        }
    }

    private CatalogPublication.Item normalizeItem(long requestedId, String body) {
        JsonNode payload;
        try {
            payload = objectMapper.readTree(body);
        } catch (JacksonException exception) {
            throw invalidItem();
        }
        if (payload == null || !payload.isObject()) {
            throw invalidItem();
        }
        JsonNode id = payload.get("id");
        JsonNode name = payload.get("name");
        JsonNode sellPrice = payload.get("sell_price");
        if (id == null || !id.isIntegralNumber() || !id.canConvertToLong()
                || id.longValue() != requestedId
                || name == null || !name.isString() || name.stringValue().isBlank()) {
            throw invalidItem();
        }

        Long vendorSellCopper = null;
        if (sellPrice != null && !sellPrice.isNull()) {
            if (!sellPrice.isIntegralNumber() || !sellPrice.canConvertToLong()
                    || sellPrice.longValue() < 0) {
                throw invalidItem();
            }
            vendorSellCopper = sellPrice.longValue();
        }

        return new CatalogPublication.Item(
                requestedId,
                Long.toString(requestedId),
                name.stringValue(),
                vendorSellCopper,
                "PROVIDER_OBSERVED",
                ITEM_PROVENANCE);
    }

    private static List<Long> validateSelection(List<Long> runtimeItemSelection) {
        if (runtimeItemSelection == null || runtimeItemSelection.size() != PILOT_ITEM_COUNT) {
            throw invalidSelection();
        }
        Set<Long> uniqueIds = new HashSet<>();
        for (Long itemId : runtimeItemSelection) {
            if (itemId == null || itemId < 1 || !uniqueIds.add(itemId)) {
                throw invalidSelection();
            }
        }
        return List.copyOf(runtimeItemSelection);
    }

    private static SyncProviderException invalidSelection() {
        return new SyncProviderException(
                FailureClassification.INVALID_DATA,
                "BLIZZARD_CATALOG_SELECTION_INVALID",
                null);
    }

    private static SyncProviderException invalidItem() {
        return new SyncProviderException(
                FailureClassification.INVALID_DATA,
                "BLIZZARD_CATALOG_RESPONSE_INVALID",
                null);
    }

    private static SyncProviderException sourceTimestampUnavailable() {
        return new SyncProviderException(
                FailureClassification.INVALID_DATA,
                "BLIZZARD_CATALOG_SOURCE_TIMESTAMP_UNAVAILABLE",
                null);
    }

    private static SyncProviderException invalidSourceTimestamp() {
        return new SyncProviderException(
                FailureClassification.INVALID_DATA,
                "BLIZZARD_CATALOG_SOURCE_TIMESTAMP_INVALID",
                null);
    }
}

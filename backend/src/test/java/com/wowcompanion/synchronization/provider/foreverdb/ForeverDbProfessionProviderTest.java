package com.wowcompanion.synchronization.provider.foreverdb;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.provider.SyncProvider.SyncRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ForeverDbProfessionProviderTest {
    private static final Instant RETRIEVED_AT = Instant.parse("2026-01-01T12:00:00Z");
    private HttpServer server;
    private final List<String> requestedPaths = new ArrayList<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/api/v1/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requestedPaths.add(path);
            respond(exchange, response(path));
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void filtersRightsRequiresUsableRelationshipsAndPreservesRecipeSkillEvidence() {
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        when(catalogLookup.findByProviderItemIds(eq("FOREVERDB"), anySet()))
                .thenReturn(Map.of(
                        "1001", new CatalogLookup.Item(
                                11L, 1001L, "Licensed Bar", "FOREVERDB",
                                null, RETRIEVED_AT, null, "FOREVERDB", RETRIEVED_AT)));
        var properties = new ForeverDbProviderProperties("synthetic-key");
        URI baseUri = URI.create(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1");
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        Clock clock = Clock.fixed(RETRIEVED_AT, ZoneOffset.UTC);
        var client = new ForeverDbApiClient(
                properties, httpClient, new ObjectMapper(), clock, baseUri, Duration.ZERO);
        var provider = new ForeverDbProfessionProvider(
                properties, client, new ForeverDbRightsPolicy(), catalogLookup, clock);

        NormalizedBatch.ProfessionReferenceBatch batch =
                (NormalizedBatch.ProfessionReferenceBatch) provider.fetch(
                        new SyncRequest("GLOBAL", null, "execution", "correlation"),
                        (phase, current, total) -> {});

        assertNull(batch.sourceObservedAt());
        assertEquals(RETRIEVED_AT, batch.retrievedAt());
        assertTrue(batch.complete());
        assertEquals(Set.of(
                "Mining:training", "Mining:recipes", "Mining:gathering",
                "Herbalism:training", "Herbalism:recipes", "Herbalism:gathering"),
                batch.completedScopes());
        assertEquals(new com.wowcompanion.shared.domain.SyncCoverage(7, 5, 5, 2, 0),
                batch.coverage());

        assertEquals(2, batch.recipes().size());
        var recipe = batch.recipes().stream()
                .filter(value -> value.providerRecipeId().equals("7001"))
                .findFirst()
                .orElseThrow();
        assertEquals("7001", recipe.providerRecipeId());
        assertEquals(20, recipe.learnedSkill());
        assertEquals(25, recipe.skillOrange());
        assertEquals(35, recipe.skillYellow());
        assertEquals("1001", recipe.outputProviderItemId());
        assertEquals(1, recipe.outputQuantityMin());
        assertEquals(1, recipe.outputQuantityMax());
        assertEquals(List.of("TRAINERS"), recipe.trainingRequirements());
        assertEquals("1002", recipe.materials().getFirst().providerItemId());
        assertEquals(2, recipe.materials().getFirst().quantity());
        var unknownLearnedSkill = batch.recipes().stream()
                .filter(value -> value.providerRecipeId().equals("7003"))
                .findFirst()
                .orElseThrow();
        assertNull(unknownLearnedSkill.learnedSkill());

        assertEquals(2, batch.records().size());
        assertTrue(batch.records().stream().anyMatch(record ->
                record.subjectType().equals("training")
                        && record.minimumSkill() == 1
                        && record.rankCap() == 75));
        var gathering = batch.records().stream()
                .filter(record -> record.subjectType().equals("gathering"))
                .findFirst()
                .orElseThrow();
        assertEquals("1002", gathering.subjectKey());
        assertEquals(5, gathering.minimumSkill());
        assertEquals("FOREVER_VERIFIED", gathering.verificationStatus());
        assertEquals("UNKNOWN", gathering.eligibilityStatus());
        assertEquals(1, batch.relatedCatalogItems().size());
        var relatedItem = batch.relatedCatalogItems().getFirst();
        assertEquals("1002", relatedItem.providerItemId());
        assertTrue(relatedItem.vendorSellPricePresent());
        assertEquals(0L, relatedItem.vendorSellCopper());

        verify(catalogLookup).findByProviderItemIds(
                "FOREVERDB", Set.of("1001", "1002"));
        assertEquals(List.of(
                "/api/v1/professions/mining",
                "/api/v1/gathering/mining",
                "/api/v1/professions/herbalism",
                "/api/v1/gathering/herbalism",
                "/api/v1/items/1002"), requestedPaths);
        assertFalse(requestedPaths.contains("/api/v1/items/1001"));
        assertFalse(requestedPaths.contains("/api/v1/items/1003"));
    }

    private static String response(String path) {
        return switch (path) {
            case "/api/v1/professions/mining" -> """
                {"data":{
                  "ranks":[{"id":1,"name":"Apprentice","minimumSkill":1,"skillCap":75,
                    "seenInForever":true,"sources":[FOREVER_SOURCE]}],
                  "trainers":[],
                  "recipes":[
                    {"id":7001,"name":"Licensed Smelt",
                     "skill":{"orange":25,"yellow":35,"green":45,"grey":55},
                     "learnedSkill":20,"makes":{"itemId":1001,"count":1},
                     "reagents":[{"itemId":1002,"quantity":2}],
                     "learnedFrom":{"sources":{"trainers":[{"id":1}]}},
                     "seenInForever":true,"sources":[FOREVER_SOURCE]},
                    {"id":7002,"name":"Unresolved Smelt",
                     "skill":{"orange":30},"makes":{"itemId":1003,"count":1},
                     "reagents":[{"itemId":1002,"quantity":1}],
                     "learnedFrom":{"sources":{"trainers":[{"id":1}]}},
                     "sources":[UNRESOLVED_SOURCE]},
                    {"id":7003,"name":"Unknown Skill Smelt",
                     "skill":{"orange":40},"makes":{"itemId":1001,"count":1},
                     "reagents":[{"itemId":1002,"quantity":2}],
                     "learnedFrom":{"sources":{"trainers":[{"id":1}]}},
                     "seenInForever":true,"sources":[FOREVER_SOURCE]}
                  ]
                },"meta":{"total":3,"offset":0,"limit":100,"next":null}}
                """.replace("FOREVER_SOURCE", foreverSource())
                        .replace("UNRESOLVED_SOURCE", unresolvedSource());
            case "/api/v1/professions/herbalism" -> """
                {"data":{"ranks":[],"trainers":[],"recipes":[]},
                 "meta":{"total":0,"offset":0,"limit":100,"next":null}}
                """;
            case "/api/v1/gathering/mining" -> """
                {"data":{"nodes":[
                  {"itemId":1002,"itemName":"Copper Ingredient","minimumSkill":5,
                   "seenInForever":true,"sources":[FOREVER_SOURCE]},
                  {"itemId":1003,"itemName":"Unresolved Ingredient","minimumSkill":10,
                   "sources":[UNRESOLVED_SOURCE]}
                ],"zones":[],"bestZones":[]},"meta":{}}
                """.replace("FOREVER_SOURCE", foreverSource())
                        .replace("UNRESOLVED_SOURCE", unresolvedSource());
            case "/api/v1/gathering/herbalism" ->
                "{\"data\":{\"nodes\":[],\"zones\":[],\"bestZones\":{}},\"meta\":{}}";
            case "/api/v1/items/1002" -> """
                {"data":{"id":1002,"name":"Copper Ingredient","sellPrice":0,
                 "seenInForever":true,"sources":[FOREVER_SOURCE]},"meta":{}}
                """.replace("FOREVER_SOURCE", foreverSource());
            default -> throw new IllegalArgumentException("Unexpected test request: " + path);
        };
    }

    private static String foreverSource() {
        return """
                {"key":"foreverdb","licence":"GPL-3.0","label":"ForeverDB",
                 "url":"https://foreverdb.net"}
                """.trim();
    }

    private static String unresolvedSource() {
        return """
                {"key":"unknown","licence":"UNKNOWN","label":"Unknown source",
                 "url":"https://example.org"}
                """.trim();
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        byte[] content = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, content.length);
        try (var output = exchange.getResponseBody()) {
            output.write(content);
        }
    }
}

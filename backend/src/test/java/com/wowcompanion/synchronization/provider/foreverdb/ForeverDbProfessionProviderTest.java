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
import java.util.concurrent.ConcurrentHashMap;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.wowcompanion.catalog.application.CatalogLookup;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.provider.SyncProvider.SyncRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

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
    private final Map<String, Integer> failedStatuses = new ConcurrentHashMap<>();
    private boolean diagnosticFixture;
    private boolean duplicateGatheringFixture;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/api/v1/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requestedPaths.add(path);
            Integer status = failedStatuses.get(path);
            if (status != null) {
                respond(exchange, status, "synthetic capability failure");
            } else {
                respond(exchange, 200, diagnosticFixture ? diagnosticResponse(path)
                        : duplicateGatheringFixture ? duplicateGatheringResponse(path) : response(path));
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void acceptsOptionalSourceAndSkillMetadataButPreservesRequiredRecipeRelationships() {
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        when(catalogLookup.findByProviderItemIds(eq("FOREVERDB"), anySet()))
                .thenReturn(Map.of(
                        "1001", new CatalogLookup.Item(
                                11L, 1001L, "Licensed Bar", "FOREVERDB",
                                null, RETRIEVED_AT, null, "FOREVERDB", RETRIEVED_AT)));
        Clock clock = Clock.fixed(RETRIEVED_AT, ZoneOffset.UTC);
        var provider = provider(catalogLookup, clock);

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
        assertEquals(new com.wowcompanion.shared.domain.SyncCoverage(8, 6, 5, 2, 1),
                batch.coverage());

        assertEquals(2, batch.recipes().size());
        var recipe = batch.recipes().stream()
                .filter(value -> value.providerRecipeId().equals("spell-7001"))
                .findFirst()
                .orElseThrow();
        assertEquals("spell-7001", recipe.providerRecipeId());
        assertEquals("Smelting", recipe.categoryParent());
        assertEquals(20, recipe.learnedSkill());
        assertEquals(25, recipe.skillOrange());
        assertEquals(35, recipe.skillYellow());
        assertEquals("1001", recipe.outputProviderItemId());
        assertEquals(1, recipe.outputQuantityMin());
        assertEquals(1, recipe.outputQuantityMax());
        assertEquals(List.of("TRAINERS"), recipe.trainingRequirements());
        assertEquals("1002", recipe.materials().getFirst().providerItemId());
        assertEquals(2, recipe.materials().getFirst().quantity());
        assertEquals("GPL-3.0", recipe.sources().getFirst().licence());
        var unknownLearnedSkill = batch.recipes().stream()
                .filter(value -> value.providerRecipeId().equals("7003"))
                .findFirst()
                .orElseThrow();
        assertNull(unknownLearnedSkill.learnedSkill());
        assertNull(unknownLearnedSkill.skillOrange());
        assertTrue(unknownLearnedSkill.trainingRequirements().isEmpty());
        assertTrue(unknownLearnedSkill.materials().isEmpty());

        assertEquals(2, batch.records().size());
        var training = batch.records().stream()
                .filter(record -> record.subjectType().equals("training"))
                .findFirst()
                .orElseThrow();
        assertNull(training.minimumSkill());
        assertEquals(75, training.rankCap());
        var gathering = batch.records().stream()
                .filter(record -> record.subjectType().equals("gathering"))
                .findFirst()
                .orElseThrow();
        assertEquals("1002", gathering.subjectKey());
        assertEquals(5, gathering.minimumSkill());
        assertEquals("Copper Ingredient", gathering.displayName());
        assertEquals("FOREVER_VERIFIED", gathering.verificationStatus());
        assertEquals("UNKNOWN", gathering.eligibilityStatus());
        assertEquals(1, batch.relatedCatalogItems().size());
        var relatedItem = batch.relatedCatalogItems().getFirst();
        assertEquals("1002", relatedItem.providerItemId());
        assertTrue(relatedItem.vendorSellPricePresent());
        assertEquals(0L, relatedItem.vendorSellCopper());
        assertTrue(relatedItem.sources().isEmpty());

        new com.wowcompanion.synchronization.application.NormalizedBatchValidator(
                100_000, 33_554_432).validate(
                        com.wowcompanion.synchronization.domain.SyncWorkflow.PROFESSION_REFERENCE,
                        "FOREVERDB",
                        new SyncRequest("GLOBAL", null, "execution", "correlation"),
                        batch,
                        RETRIEVED_AT);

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

    @Test
    void publishesOnlyIndependentlyCompleteScopesAfterCapabilityFailure() {
        failedStatuses.put("/api/v1/professions/mining", 500);
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        when(catalogLookup.findByProviderItemIds(eq("FOREVERDB"), anySet()))
                .thenReturn(Map.of());
        Clock clock = Clock.fixed(RETRIEVED_AT, ZoneOffset.UTC);

        NormalizedBatch.ProfessionReferenceBatch batch =
                (NormalizedBatch.ProfessionReferenceBatch) provider(catalogLookup, clock).fetch(
                        new SyncRequest("GLOBAL", null, "execution", "correlation"),
                        (phase, current, total) -> {});

        assertFalse(batch.complete());
        assertEquals(Map.of(
                "Mining:training", "FOREVERDB_TEMPORARILY_UNAVAILABLE",
                "Mining:recipes", "FOREVERDB_TEMPORARILY_UNAVAILABLE"),
                batch.incompleteScopes());
        assertEquals(Set.of(
                "Mining:gathering",
                "Herbalism:training", "Herbalism:recipes", "Herbalism:gathering"),
                batch.completedScopes());
        assertTrue(batch.records().stream().allMatch(
                entry -> entry.profession().equals("Mining")
                        && entry.subjectType().equals("gathering")));
        assertTrue(batch.recipes().isEmpty());

        new com.wowcompanion.synchronization.application.NormalizedBatchValidator(
                100_000, 33_554_432).validate(
                        com.wowcompanion.synchronization.domain.SyncWorkflow.PROFESSION_REFERENCE,
                        "FOREVERDB",
                        new SyncRequest("GLOBAL", null, "execution", "correlation"),
                        batch,
                        RETRIEVED_AT);
        assertEquals(List.of(
                "/api/v1/professions/mining",
                "/api/v1/gathering/mining",
                "/api/v1/professions/herbalism",
                "/api/v1/gathering/herbalism",
                "/api/v1/items/1002"), requestedPaths);
    }

    @Test
    void stopsAllCapabilityRequestsAfterGlobalRateLimit() {
        failedStatuses.put("/api/v1/professions/mining", 429);
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        Clock clock = Clock.fixed(RETRIEVED_AT, ZoneOffset.UTC);

        var exception = org.junit.jupiter.api.Assertions.assertThrows(
                com.wowcompanion.synchronization.domain.SyncProviderException.class,
                () -> provider(catalogLookup, clock).fetch(
                        new SyncRequest("GLOBAL", null, "execution", "correlation"),
                        (phase, current, total) -> {}));

        assertEquals("FOREVERDB_RATE_LIMITED", exception.code());
        assertEquals(List.of("/api/v1/professions/mining"), requestedPaths);
    }

    @Test
    void reportsDistinctSanitizedContractExclusionReasons() {
        diagnosticFixture = true;
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        when(catalogLookup.findByProviderItemIds(eq("FOREVERDB"), anySet()))
                .thenReturn(Map.of());
        Logger logger = (Logger) LoggerFactory.getLogger(ForeverDbProfessionProvider.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            NormalizedBatch.ProfessionReferenceBatch batch =
                    (NormalizedBatch.ProfessionReferenceBatch) provider(
                            catalogLookup, Clock.fixed(RETRIEVED_AT, ZoneOffset.UTC)).fetch(
                            new SyncRequest("GLOBAL", null, "execution", "correlation"),
                            (phase, current, total) -> {});
            assertEquals(3, batch.coverage().excludedContractRecords());
            String message = appender.list.getLast().getFormattedMessage();
            assertTrue(message.contains("unsupported_trainer=1"));
            assertTrue(message.contains("recipe_missing_identity=1"));
            assertTrue(message.contains("gathering_missing_item_identity=1"));
            assertFalse(message.contains("private-record-name"));
            String shape = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .filter(value -> value.contains("Mining recipe record fields and types"))
                    .findFirst().orElseThrow();
            assertTrue(shape.contains("makes.itemId:NUMBER"));
            assertTrue(shape.contains("reagents:ARRAY"));
            assertFalse(shape.contains("private-record-name"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void preservesScopesThatDependOnAnUnavailableCatalogIdentity() {
        failedStatuses.put("/api/v1/items/1002", 404);
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        when(catalogLookup.findByProviderItemIds(eq("FOREVERDB"), anySet()))
                .thenReturn(Map.of(
                        "1001", new CatalogLookup.Item(
                                11L, 1001L, "Licensed Bar", "FOREVERDB",
                                null, RETRIEVED_AT, null, "FOREVERDB", RETRIEVED_AT)));
        Clock clock = Clock.fixed(RETRIEVED_AT, ZoneOffset.UTC);

        NormalizedBatch.ProfessionReferenceBatch batch =
                (NormalizedBatch.ProfessionReferenceBatch) provider(catalogLookup, clock).fetch(
                        new SyncRequest("GLOBAL", null, "execution", "correlation"),
                        (phase, current, total) -> {});

        assertFalse(batch.complete());
        assertEquals(Map.of(
                "Mining:recipes", "FOREVERDB_RECORD_NOT_FOUND",
                "Mining:gathering", "FOREVERDB_RECORD_NOT_FOUND"),
                batch.incompleteScopes());
        assertTrue(batch.recipes().isEmpty());
        assertTrue(batch.records().stream().noneMatch(entry ->
                entry.profession().equals("Mining") && entry.subjectType().equals("gathering")));
        assertTrue(batch.completedScopes().contains("Mining:training"));
        assertTrue(batch.completedScopes().contains("Herbalism:recipes"));
    }

    @Test
    void collapsesEquivalentGatheringEntriesAndExcludesConflictingItemThresholds() {
        duplicateGatheringFixture = true;
        CatalogLookup catalogLookup = mock(CatalogLookup.class);
        when(catalogLookup.findByProviderItemIds(eq("FOREVERDB"), anySet()))
                .thenReturn(Map.of(
                        "1001", new CatalogLookup.Item(
                                11L, 1001L, "Licensed Bar", "FOREVERDB",
                                null, RETRIEVED_AT, null, "FOREVERDB", RETRIEVED_AT)));
        Logger logger = (Logger) LoggerFactory.getLogger(ForeverDbProfessionProvider.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            var request = new SyncRequest("GLOBAL", null, "execution", "correlation");
            var batch = (NormalizedBatch.ProfessionReferenceBatch) provider(
                    catalogLookup, Clock.fixed(RETRIEVED_AT, ZoneOffset.UTC))
                    .fetch(request, (phase, current, total) -> {});
            assertEquals(1, batch.records().stream()
                    .filter(entry -> entry.subjectType().equals("gathering")).count());
            assertTrue(batch.records().stream().noneMatch(entry -> entry.subjectKey().equals("1004")));
            assertEquals(4, batch.coverage().excludedContractRecords());
            String message = appender.list.getLast().getFormattedMessage();
            assertTrue(message.contains("gathering_duplicate_equivalent=1"));
            assertTrue(message.contains("gathering_conflicting_item_reference=2"));
            new com.wowcompanion.synchronization.application.NormalizedBatchValidator(
                    100_000, 33_554_432).validate(
                            com.wowcompanion.synchronization.domain.SyncWorkflow.PROFESSION_REFERENCE,
                            "FOREVERDB", request, batch, RETRIEVED_AT);
            assertFalse(requestedPaths.contains("/api/v1/items/1004"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    private ForeverDbProfessionProvider provider(CatalogLookup catalogLookup, Clock clock) {
        var properties = new ForeverDbProviderProperties("synthetic-key");
        URI baseUri = URI.create(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1");
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        var client = new ForeverDbApiClient(
                properties, httpClient, new ObjectMapper(), clock, baseUri, Duration.ZERO);
        return new ForeverDbProfessionProvider(
                properties, client, new ForeverDbRightsPolicy(), catalogLookup, clock);
    }

    private static String response(String path) {
        return switch (path) {
            case "/api/v1/professions/mining" -> """
                {"data":{
                  "ranks":[{"id":1,"name":"Apprentice","skillCap":75,
                    "seenInForever":true}],
                  "trainers":[],
                  "recipes":[
                    {"spellId":7001,"name":"Licensed Smelt",
                     "category":{"name":"Bars","parent":{"name":"Smelting"}},
                     "skill":{"orange":25,"yellow":35,"green":45,"grey":55},
                     "makes":{"itemId":1001,"count":1},
                     "reagents":[{"itemId":1002,"count":2}],
                     "learnedFrom":{"sources":{"learnAtSkill":20,"trainers":[{"id":1}]}},
                     "seenInForever":true,"sources":[FOREVER_SOURCE]},
                    {"id":7002,"name":"Unresolved Smelt",
                     "skill":{"orange":30},"makes":{"itemId":1003,"count":1},
                     "reagents":[{"itemId":1002,"quantity":1}],
                     "learnedFrom":{"sources":{"trainers":[{"id":1}]}},
                     "sources":[UNRESOLVED_SOURCE]},
                    {"id":7003,"name":"Unknown Skill Smelt",
                     "makes":{"itemId":1001,"count":1},"reagents":[],
                     "seenInForever":true},
                    {"id":7004,"name":"Missing Materials Smelt",
                     "skill":{"orange":40},"makes":{"itemId":1001,"count":1},
                     "seenInForever":true}
                  ]
                },"meta":{"total":4,"offset":0,"limit":100,"next":null}}
                """.replace("FOREVER_SOURCE", foreverSource())
                        .replace("UNRESOLVED_SOURCE", unresolvedSource());
            case "/api/v1/professions/herbalism" -> """
                {"data":{"ranks":[],"trainers":[],"recipes":[]},
                 "meta":{"total":0,"offset":0,"limit":100,"next":null}}
                """;
            case "/api/v1/gathering/mining" -> """
                {"data":{"nodes":[
                  {"name":"Copper Vein","item":{"itemId":1002,"name":"Copper Ingredient"},
                   "skill":5,"seenInForever":true},
                  {"itemId":1003,"itemName":"Unresolved Ingredient","minimumSkill":10,
                   "sources":[UNRESOLVED_SOURCE]}
                ],"zones":[],"bestZones":[]},"meta":{}}
                """.replace("FOREVER_SOURCE", foreverSource())
                        .replace("UNRESOLVED_SOURCE", unresolvedSource());
            case "/api/v1/gathering/herbalism" ->
                "{\"data\":{\"nodes\":[],\"zones\":[],\"bestZones\":{}},\"meta\":{}}";
            case "/api/v1/items/1002" -> """
                {"data":{"id":1002,"name":"Copper Ingredient","sellPrice":0,
                 "seenInForever":true},"meta":{}}
                """;
            default -> throw new IllegalArgumentException("Unexpected test request: " + path);
        };
    }

    private static String diagnosticResponse(String path) {
        return switch (path) {
            case "/api/v1/professions/mining" -> """
                {"data":{"ranks":[],"trainers":[{"name":"private-record-name","npcId":12}],
                "recipes":[{"name":"private-record-name","makes":{"itemId":1001,"count":1},
                "reagents":[]}]},"meta":{"total":1,"offset":0,"limit":100,"next":null}}
                """;
            case "/api/v1/gathering/mining" ->
                "{\"data\":{\"nodes\":[{\"name\":\"private-record-name\"}]},\"meta\":{}}";
            default -> response(path);
        };
    }

    private static String duplicateGatheringResponse(String path) {
        if (path.equals("/api/v1/gathering/mining")) {
            return """
                {"data":{"nodes":[
                  {"name":"Vein A","item":{"itemId":1002,"name":"Copper Ingredient"},"skill":5},
                  {"name":"Vein B","item":{"itemId":1002,"name":"Copper Ingredient"},"skill":5},
                  {"name":"Vein C","item":{"itemId":1004,"name":"Other Ingredient"},"skill":10},
                  {"name":"Vein D","item":{"itemId":1004,"name":"Other Ingredient"},"skill":20}
                ]},"meta":{}}
                """;
        }
        return response(path);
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

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] content = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, content.length);
        try (var output = exchange.getResponseBody()) {
            output.write(content);
        }
    }
}

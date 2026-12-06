package com.wowcompanion.profitability;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.market.application.MarketCurrentPublicationPort;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.reference.application.CanonicalReferenceIdentity;
import com.wowcompanion.reference.application.ReferenceService;
import com.wowcompanion.synchronization.application.SyncDispatchLoop;
import com.wowcompanion.synchronization.domain.SyncExecutionStatus;
import com.wowcompanion.synchronization.domain.SyncTriggerType;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.persistence.SyncRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.password=unused-test-placeholder", "management.server.port=0"})
class ProfitabilityDatabaseIntegrationTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7");

    @Autowired private JdbcTemplate jdbc;
    @Autowired private CatalogPublication catalog;
    @Autowired private ReferenceService reference;
    @Autowired private MarketCurrentPublicationPort market;
    @Autowired private SyncRepository sync;
    @MockitoBean private SyncDispatchLoop dispatch;
    @LocalServerPort private int port;

    @Test
    void endpointUsesPublishedGenerationCorrectedReferenceAndCharacterInventoryWithoutWrites()
            throws Exception {
        Instant now = Instant.now().minusSeconds(10);
        catalog.publish(new CatalogPublication.Batch("FOREVERDB", null, now, List.of(
                new CatalogPublication.Item(null, "99001001", "Test Ore", null,
                        "PROVIDER_REPORTED", "ForeverDB.net", false, List.of()),
                new CatalogPublication.Item(null, "99001002", "Test Bar", null,
                        "PROVIDER_REPORTED", "ForeverDB.net", false, List.of()),
                new CatalogPublication.Item(null, "99001003", "Test Product", null,
                        "PROVIDER_REPORTED", "ForeverDB.net", false, List.of()))));
        catalog.publishRecipes("FOREVERDB", null, now, List.of(new CatalogPublication.Recipe(
                "9901", "Mining", "Test Smelting", "Smelting", null, null,
                null, null, null, null, "99001002", 1, 1, List.of(),
                "PROVIDER_REPORTED", "PROVIDER_REPORTED", "ForeverDB.net", List.of(),
                List.of(new CatalogPublication.RecipeMaterial("99001001", 1))),
                new CatalogPublication.Recipe(
                "9902", "Mining", "Test Product Craft", "Smelting", null, null,
                null, null, null, null, "99001003", 1, 1, List.of(),
                "PROVIDER_REPORTED", "PROVIDER_REPORTED", "ForeverDB.net", List.of(),
                List.of(new CatalogPublication.RecipeMaterial("99001002", 1)))),
                Set.of("Mining:recipes"));
        long ore = canonicalId("99001001");
        long bar = canonicalId("99001002");
        long product = canonicalId("99001003");
        reference.correction(new ReferenceService.CorrectionCommand(
                "Mining", "recipe_material", CanonicalReferenceIdentity.recipeMaterialContext("FDB-9901"),
                Long.toString(ore), "quantity", "2", "MANUAL_NOTE", null, "Test correction"));

        UUID execution = UUID.randomUUID();
        MarketScope scope = new MarketScope("US", "Normal", "Alliance");
        sync.createExecution(new SyncRepository.Execution(execution, SyncWorkflow.CURRENT_MARKET,
                scope.key(), SyncTriggerType.MANUAL, "TEST", execution.toString(),
                SyncExecutionStatus.RUNNING, "PUBLISHING", null, null, now,
                now.plusSeconds(300), now.plusSeconds(1800), now,
                null, null, null, null, null, false, null, null, null, null));
        market.stageAggregates(execution, scope, now, List.of(
                new MarketCurrentPublicationPort.ItemAggregate(ore, 10L, null, 12L, null,
                        1L, 10L, true, true, "TEST_WEIGHTED_MEDIAN", "Test market"),
                new MarketCurrentPublicationPort.ItemAggregate(bar, 40L, null, 45L, null,
                        1L, 10L, true, true, "TEST_WEIGHTED_MEDIAN", "Test market"),
                new MarketCurrentPublicationPort.ItemAggregate(product, 100L, null, 110L, null,
                        1L, 10L, true, true, "TEST_WEIGHTED_MEDIAN", "Test market")));
        market.publish(new MarketCurrentPublicationPort.CurrentBatch(execution, scope, "TK",
                "Test market", now, now, "test-current", false, false, false,
                true, "test-source", 4L, 3L));
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        jdbc.update("INSERT INTO character_profile (id, name, created_at, updated_at) VALUES (?, ?, ?, ?)",
                first, "First", java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));
        jdbc.update("INSERT INTO character_profile (id, name, created_at, updated_at) VALUES (?, ?, ?, ?)",
                second, "Second", java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));
        long internalOre = jdbc.queryForObject("SELECT id FROM catalog_item WHERE canonical_id = ?",
                Long.class, ore);
        jdbc.update("INSERT INTO inventory_entry (character_id, item_id, quantity, updated_at) VALUES (?, ?, ?, ?)",
                first, internalOre, 1, java.sql.Timestamp.from(now));
        jdbc.update("INSERT INTO inventory_entry (character_id, item_id, quantity, updated_at) VALUES (?, ?, ?, ?)",
                second, internalOre, 0, java.sql.Timestamp.from(now));

        String before = fingerprint();
        HttpClient client = HttpClient.newHttpClient();
        String base = "http://127.0.0.1:" + port + "/api/v1/profitability/recipes/FDB-9901?characterId=";
        var firstResponse = client.send(HttpRequest.newBuilder(URI.create(base + first)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        var secondResponse = client.send(HttpRequest.newBuilder(URI.create(base + second)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, firstResponse.statusCode());
        assertTrue(firstResponse.body().contains("\"required\":{\"value\":\"2\""));
        assertTrue(firstResponse.body().contains("\"inventoryCashRequired\":{\"value\":\"10\""));
        assertTrue(firstResponse.body().contains("\"economicProfit\":{\"value\":\"18\""));
        assertTrue(firstResponse.body().contains("\"MARKET_MAPPING_INCOMPLETE\""));
        assertEquals(200, secondResponse.statusCode());
        assertTrue(secondResponse.body().contains("\"inventoryCashRequired\":{\"value\":\"20\""));
        String acquisition = "http://127.0.0.1:" + port
                + "/api/v1/profitability/recipes/FDB-9901/acquisition?characterId=" + first;
        var plan = client.send(HttpRequest.newBuilder(URI.create(acquisition)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, plan.statusCode());
        assertTrue(plan.body().contains("\"economicMaterialCost\":{\"value\":\"20\""));
        assertTrue(plan.body().contains("\"cashRequired\":{\"value\":\"10\""));
        assertTrue(plan.body().contains("\"action\":\"USE_OWNED\""));
        assertTrue(plan.body().contains("\"action\":\"BUY\""));
        String intermediate = "http://127.0.0.1:" + port
                + "/api/v1/profitability/recipes/FDB-9902/acquisition?characterId=" + first;
        var chain = client.send(HttpRequest.newBuilder(URI.create(intermediate)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, chain.statusCode());
        assertTrue(chain.body().contains("\"recipeId\":\"FDB-9901\""));
        assertTrue(chain.body().contains("\"status\":\"CONDITIONAL\""));
        assertTrue(chain.body().contains("\"economicMaterialCost\":{\"value\":\"20\""));
        assertTrue(chain.body().contains("\"RECIPE_KNOWLEDGE_UNKNOWN\""));
        var invalid = client.send(HttpRequest.newBuilder(URI.create(intermediate + "&batches=0"))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(400, invalid.statusCode());
        assertTrue(invalid.body().contains("PROFITABILITY_REQUEST_INVALID"));
        assertEquals(before, fingerprint());
    }

    private long canonicalId(String providerId) {
        return jdbc.queryForObject("""
                SELECT item.canonical_id FROM catalog_item item
                JOIN provider_mapping mapping ON mapping.item_id = item.id
                WHERE mapping.provider = 'FOREVERDB' AND mapping.provider_item_id = ?
                """, Long.class, providerId);
    }

    private String fingerprint() {
        return jdbc.queryForObject("""
                SELECT concat(
                    (SELECT count(*) FROM character_profile), ':',
                    (SELECT string_agg(character_id || ':' || quantity || ':' || updated_at, ','
                            ORDER BY character_id) FROM inventory_entry), ':',
                    (SELECT count(*) FROM reference_correction), ':',
                    (SELECT count(*) FROM market_snapshot), ':',
                    (SELECT count(*) FROM sync_execution))
                """, String.class);
    }
}

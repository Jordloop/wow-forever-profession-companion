package com.wowcompanion;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.wowcompanion.market.application.MarketCurrentPublicationPort;
import com.wowcompanion.market.application.MarketSnapshotRead;
import com.wowcompanion.market.application.MarketScope;
import com.wowcompanion.catalog.application.CatalogPublication;
import com.wowcompanion.catalog.application.CatalogIdentityMapping;
import com.wowcompanion.market.application.MarketHistoryPublication;
import com.wowcompanion.market.application.TkHistoryCleanup;
import com.wowcompanion.market.persistence.JdbcMarketPublicationRepository;
import com.wowcompanion.market.persistence.MarketPublicationRepository;
import com.wowcompanion.market.persistence.ConflictingHistoryObservationException;
import com.wowcompanion.catalog.application.CatalogService;
import com.wowcompanion.reference.application.ReferenceService;
import com.wowcompanion.reference.application.ProfessionReferencePublication;
import com.wowcompanion.shared.application.InvalidRequestException;
import com.wowcompanion.security.SecurityProperties;
import com.wowcompanion.shared.domain.ProviderSource;
import com.wowcompanion.shared.domain.SyncCoverage;
import com.wowcompanion.synchronization.application.SyncDispatchLoop;
import com.wowcompanion.synchronization.application.SyncPublicationCoordinator;
import com.wowcompanion.synchronization.application.TkIdentityDiagnosticService;
import com.wowcompanion.synchronization.application.TkHistoryPublisher;
import com.wowcompanion.synchronization.domain.MarketDataAggregator;
import com.wowcompanion.synchronization.domain.MarketIdentity;
import com.wowcompanion.synchronization.domain.NormalizedBatch;
import com.wowcompanion.synchronization.domain.SyncExecutionStatus;
import com.wowcompanion.synchronization.domain.SyncProviderException;
import com.wowcompanion.synchronization.domain.SyncTriggerType;
import com.wowcompanion.synchronization.domain.SyncWorkflow;
import com.wowcompanion.synchronization.persistence.ForeverDbDailyRequestBudget;
import com.wowcompanion.synchronization.persistence.SyncRepository;
import com.wowcompanion.synchronization.persistence.TkMarketPollLimiter;
import com.wowcompanion.synchronization.persistence.TkIdentityDiagnostics;
import com.wowcompanion.synchronization.persistence.TkHistoryCache;
import com.wowcompanion.synchronization.provider.tk.TkIdentityResolver;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.slf4j.LoggerFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Import({DatabaseIntegrationTest.ErrorRoutes.class, DatabaseIntegrationTest.SecurityRoutes.class})
@Sql(scripts = "/fixtures/cleanup-synthetic-data.sql",
        executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.password=unused-test-placeholder",
                "management.server.port=0"
        })
class DatabaseIntegrationTest {
    private final HttpClient httpClient = HttpClient.newHttpClient();

    @Container
    @ServiceConnection
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MarketCurrentPublicationPort marketPublication;

    @Autowired
    private MarketSnapshotRead marketSnapshotRead;

    @Autowired
    private SyncPublicationCoordinator syncPublication;

    @Autowired
    private SyncRepository syncRepository;

    @Autowired
    private ForeverDbDailyRequestBudget foreverDbDailyRequestBudget;

    @Autowired
    private TkMarketPollLimiter tkMarketPollLimiter;

    @Autowired
    private CatalogIdentityMapping identityMapping;

    @Autowired
    private TkIdentityDiagnosticService identityDiagnostics;

    @Autowired
    private TkIdentityDiagnostics diagnosticRepository;

    @Autowired
    private MarketHistoryPublication historyPublication;

    @Autowired
    private TkHistoryCleanup historyCleanup;

    @Autowired
    private TkHistoryPublisher historyPublisher;

    @Autowired
    private TkHistoryCache historyCache;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private SecurityProperties securityProperties;

    @Autowired
    private Environment environment;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private CatalogService catalogService;

    @Autowired
    private ReferenceService referenceService;

    @MockitoBean
    private SyncDispatchLoop syncDispatchLoop;

    @LocalServerPort
    private int serverPort;

    @LocalManagementPort
    private int managementPort;

    @Test
    @Order(1)
    void connectsToPostgres() {
        assertEquals(1, jdbcTemplate.queryForObject("SELECT 1", Integer.class));
        assertEquals("PostgreSQL", jdbcTemplate.execute(
                (org.springframework.jdbc.core.ConnectionCallback<String>) connection ->
                        connection.getMetaData().getDatabaseProductName()));
    }

    @Test
    void tkPollAndCooldownLimitsSurviveSeparateTransactions() {
        String marketKey = "test-tk-market-" + UUID.randomUUID();
        try {
            tkMarketPollLimiter.reserve(marketKey);
            var limited = assertThrows(SyncProviderException.class,
                    () -> tkMarketPollLimiter.reserve(marketKey));
            assertEquals("TK_MARKET_POLL_LIMIT", limited.code());
            assertNotNull(limited.retryAfter());
            jdbcTemplate.update("""
                    UPDATE tk_market_poll
                    SET last_requested_at = clock_timestamp() - INTERVAL '61 minutes'
                    WHERE market_key = ?
                    """, marketKey);
            tkMarketPollLimiter.reserve(marketKey);
            Instant retryAfter = Instant.now().plusSeconds(120);
            tkMarketPollLimiter.deferUntil(retryAfter);
            var cooldown = assertThrows(SyncProviderException.class,
                    tkMarketPollLimiter::checkCooldown);
            assertEquals("TK_RATE_LIMITED", cooldown.code());
            assertEquals(retryAfter.toEpochMilli(), cooldown.retryAfter().toEpochMilli());
        } finally {
            jdbcTemplate.update("DELETE FROM tk_market_poll WHERE market_key = ?", marketKey);
            jdbcTemplate.update("DELETE FROM tk_provider_cooldown WHERE singleton_id = 1");
        }
    }

    @Test
    void tkIdentityConfirmationIsIdempotentAndRejectsConflicts() {
        long first = 991234571L;
        long second = 991234572L;
        jdbcTemplate.update("""
                INSERT INTO catalog_item (canonical_id, name, verification_status, source_provider)
                VALUES (?, 'Identity A', 'UNVERIFIED', 'FOREVERDB'),
                       (?, 'Identity B', 'UNVERIFIED', 'FOREVERDB')
                """, first, second);
        try {
            identityMapping.confirmTkIdentity(101, first);
            identityMapping.confirmTkIdentity(101, first);
            assertThrows(InvalidRequestException.class, () -> identityMapping.confirmTkIdentity(101, second));
            assertThrows(InvalidRequestException.class, () -> identityMapping.confirmTkIdentity(102, first));
            assertThrows(InvalidRequestException.class, () -> identityMapping.confirmTkIdentity(103, 999999999));
            assertEquals(1L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM provider_mapping WHERE provider = 'TK'
                    AND provider_item_id IN ('101', '102', '103')
                    """, Long.class));
        } finally {
            jdbcTemplate.update("DELETE FROM provider_mapping WHERE provider = 'TK' AND provider_item_id = '101'");
            jdbcTemplate.update("DELETE FROM catalog_item WHERE canonical_id IN (?, ?)", first, second);
        }
    }

    @Test
    void tkDiagnosticsRemainAvailableForExplicitConfirmation() throws IOException, InterruptedException {
        long canonical = 991234575L;
        UUID execution = UUID.randomUUID();
        String marketKey = "test-tk-diagnostics-" + UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO catalog_item (canonical_id, name, verification_status, source_provider)
                VALUES (?, 'Candidate', 'UNVERIFIED', 'FOREVERDB')
                """, canonical);
        try {
            createRunningExecution(execution, marketKey, Instant.now());
            diagnosticRepository.record(execution, new TkIdentityResolver.Resolution(List.of(
                    new TkIdentityResolver.Entry(110, "Candidate", null, null,
                            canonical, "Candidate", TkIdentityResolver.Status.UNCONFIRMED_CANDIDATE),
                    new TkIdentityResolver.Entry(111, "Unknown", null, null,
                            null, null, TkIdentityResolver.Status.UNMATCHED))));
            assertEquals(1, identityDiagnostics.forExecution(execution, 1, 1).size());
            assertEquals(TkIdentityResolver.Status.UNMATCHED,
                    identityDiagnostics.forExecution(execution, 1, 1).getFirst().status());
            assertEquals(2, identityDiagnostics.coverage(execution).totalItems());
            assertEquals(0, identityDiagnostics.coverage(execution).resolvedItems());
            assertEquals(2, identityDiagnostics.coverage(execution).unresolvedItems());
            HttpResponse<String> coverage = httpClient.send(HttpRequest.newBuilder(URI.create(
                    "http://127.0.0.1:" + serverPort + "/api/v1/sync/runs/" + execution
                            + "/tk-identities/coverage")).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, coverage.statusCode());
            assertTrue(coverage.body().contains("\"totalItems\":2"));
            assertTrue(coverage.body().contains("\"unresolvedItems\":2"));
            identityDiagnostics.confirm(execution, 110, canonical);
            assertThrows(com.wowcompanion.shared.application.ResourceNotFoundException.class,
                    () -> identityDiagnostics.confirm(execution, 999, canonical));
            assertEquals(1L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM provider_mapping
                    WHERE provider = 'TK' AND provider_item_id = '110'
                    """, Long.class));
        } finally {
            jdbcTemplate.update("DELETE FROM provider_mapping WHERE provider = 'TK' AND provider_item_id = '110'");
            jdbcTemplate.update("DELETE FROM tk_identity_diagnostic WHERE execution_id = ?", execution);
            jdbcTemplate.update("DELETE FROM tk_identity_coverage WHERE execution_id = ?", execution);
            jdbcTemplate.update("DELETE FROM sync_execution WHERE id = ?", execution);
            jdbcTemplate.update("DELETE FROM sync_workflow WHERE workflow = 'current-market' AND dataset_key = ?",
                    marketKey);
            jdbcTemplate.update("DELETE FROM catalog_item WHERE canonical_id = ?", canonical);
        }
    }

    @Test
    void tkHistoryCleanupAndBudgetRollbackPreserveOtherSourcesAndUserData() {
        long canonical = 991234573L;
        long internal = jdbcTemplate.queryForObject("""
                INSERT INTO catalog_item (canonical_id, name, verification_status, source_provider)
                VALUES (?, 'History Test Ore', 'UNVERIFIED', 'FOREVERDB') RETURNING id
                """, Long.class, canonical);
        MarketScope market = new MarketScope("US", "Normal", "Alliance");
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        try {
            jdbcTemplate.update("INSERT INTO market_watchlist (item_id) VALUES (?)", internal);
            for (long ageDays : List.of(31L, 29L)) {
                jdbcTemplate.update("""
                        INSERT INTO market_history
                          (item_id, region, ruleset, faction, observed_at, provenance, source_provider)
                        VALUES (?, 'US', 'Normal', 'Alliance', ?, 'test', ?)
                        """, internal, java.sql.Timestamp.from(now.minusSeconds(ageDays * 86400L)), "TK");
            }
            jdbcTemplate.update("""
                    INSERT INTO market_history
                      (item_id, region, ruleset, faction, observed_at, provenance, source_provider)
                    VALUES (?, 'US', 'Normal', 'Alliance', ?, 'test', 'OTHER')
                    """, internal, java.sql.Timestamp.from(now.minusSeconds(9 * 86400L)));
            assertEquals(1, historyCleanup.cleanup());
            assertEquals(1L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_history WHERE item_id = ? AND source_provider = 'OTHER'",
                    Long.class, internal));
            assertEquals(1L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_history WHERE item_id = ? AND source_provider = 'TK'",
                    Long.class, internal));
            var point = new MarketHistoryPublication.Observation(canonical, now.minusSeconds(3600),
                    10L, null, 12L, null, 2L, 3L, true, "TK_UNIT_WEIGHTED_MEDIAN", "test");
            var batch = new MarketHistoryPublication.Batch(market, "TK", now,
                    List.of(point), now.minusSeconds(30 * 86400L));
            historyPublication.publish(batch);
            long before = jdbcTemplate.queryForObject(
                    "SELECT logical_bytes FROM tk_history_budget WHERE singleton_id = 1", Long.class);
            assertTrue(before > 0);
            var otherTime = now.minusSeconds(9 * 86400L);
            var conflict = new MarketHistoryPublication.Observation(canonical, otherTime,
                    10L, null, 12L, null, 2L, 3L, true, "TK_UNIT_WEIGHTED_MEDIAN", "test");
            var conflictingBatch = new MarketHistoryPublication.Batch(market, "TK", now,
                    List.of(conflict), now.minusSeconds(10 * 86400L));
            assertThrows(com.wowcompanion.market.persistence.ConflictingHistoryObservationException.class,
                    () -> historyPublication.publish(conflictingBatch));
            assertEquals(1L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_history WHERE item_id = ? AND source_provider = 'OTHER'",
                    Long.class, internal));
            var limited = new JdbcMarketPublicationRepository(jdbcTemplate, before);
            var nextPoint = new MarketPublicationRepository.ResolvedObservation(internal,
                    now.minusSeconds(1800), 10L, null, 12L, null, 2L, 3L, true,
                    "TK_UNIT_WEIGHTED_MEDIAN", "test");
            assertThrows(InvalidRequestException.class, () -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> limited.publishHistory(batch, List.of(nextPoint))));
            assertEquals(before, jdbcTemplate.queryForObject(
                    "SELECT logical_bytes FROM tk_history_budget WHERE singleton_id = 1", Long.class));
            assertEquals(2L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_history WHERE item_id = ? AND source_provider = 'TK'",
                    Long.class, internal));
            assertEquals(1L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_watchlist WHERE item_id = ?", Long.class, internal));
            var stalePoint = new NormalizedBatch.HistoricalObservation(canonical,
                    now.minusSeconds(31 * 86400L), 10L, null, 12L, null, 2L, 3L,
                    true, "TK_UNIT_WEIGHTED_MEDIAN", "test");
            historyPublisher.publish(market, canonical, 987, now, List.of(stalePoint));
            assertEquals(2L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_history WHERE item_id = ? AND source_provider = 'TK'",
                    Long.class, internal));
            assertTrue(historyCache.fresh(market.key(), canonical, 987,
                    now.minusSeconds(3600), now));
            assertFalse(historyCache.fresh(market.key(), canonical, 987,
                    now, now));
        } finally {
            jdbcTemplate.update("DELETE FROM market_watchlist WHERE item_id = ?", internal);
            jdbcTemplate.update("DELETE FROM tk_history_cache WHERE item_id = ?", internal);
            jdbcTemplate.update("DELETE FROM market_history WHERE item_id = ?", internal);
            jdbcTemplate.update("DELETE FROM catalog_item WHERE id = ?", internal);
        }
    }

    @Test
    void analyticsHistoryReadUsesThirtyDayWindowAndPreservesCanonicalIdentity() {
        long canonical = 991234590L;
        long internal = jdbcTemplate.queryForObject("""
                INSERT INTO catalog_item (canonical_id, name, verification_status, source_provider)
                VALUES (?, 'Analytics Test Ore', 'UNVERIFIED', 'FOREVERDB') RETURNING id
                """, Long.class, canonical);
        MarketScope market = new MarketScope("US", "Normal", "Alliance");
        Instant until = Instant.now().truncatedTo(ChronoUnit.HOURS);
        Instant from = until.minus(30, ChronoUnit.DAYS);
        Instant inWindowOld = until.minus(29, ChronoUnit.DAYS);
        Instant inWindowRecent = until.minus(6, ChronoUnit.DAYS);
        try {
            insertAnalyticsHistory(internal, market, inWindowOld, "TK", 10L, 12L);
            insertAnalyticsHistory(internal, market, inWindowRecent, "TK", 20L, 22L);
            insertAnalyticsHistory(internal, market, until.minus(31, ChronoUnit.DAYS),
                    "TK", 30L, 32L);
            insertAnalyticsHistory(internal, market, until.minus(10, ChronoUnit.DAYS),
                    "OTHER", 40L, 42L);
            jdbcTemplate.update("""
                    INSERT INTO market_history
                      (item_id, region, ruleset, faction, observed_at,
                       minimum_copper, quantity_weighted_median_copper, provenance, source_provider)
                    VALUES (?, 'US', 'Normal', 'Horde', ?, 50, 52, 'test', 'TK')
                    """, internal, java.sql.Timestamp.from(until.minus(5, ChronoUnit.DAYS)));

            var history = marketSnapshotRead.historyForAnalytics(
                    Set.of(canonical), market, from, until);

            assertEquals(2, history.size());
            assertEquals(List.of(canonical, canonical),
                    history.stream().map(point -> point.canonicalItemId()).toList());
            assertEquals(List.of(inWindowOld, inWindowRecent),
                    history.stream().map(point -> point.observedAt()).toList());
            assertEquals(List.of(10L, 20L),
                    history.stream().map(point -> point.minimumCopper()).toList());
            assertEquals(List.of(12L, 22L),
                    history.stream().map(point -> point.quantityWeightedMedianCopper()).toList());
        } finally {
            jdbcTemplate.update("DELETE FROM market_history WHERE item_id = ?", internal);
            jdbcTemplate.update("DELETE FROM catalog_item WHERE id = ?", internal);
        }
    }

    private void insertAnalyticsHistory(
            long itemId, MarketScope market, Instant observedAt, String provider,
            long minimumCopper, long weightedMedianCopper) {
        jdbcTemplate.update("""
                INSERT INTO market_history
                  (item_id, region, ruleset, faction, observed_at,
                   minimum_copper, quantity_weighted_median_copper, provenance, source_provider)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'test', ?)
                """, itemId, market.region(), market.ruleset(), market.faction(),
                java.sql.Timestamp.from(observedAt), minimumCopper, weightedMedianCopper, provider);
    }

    @Test
    void tkHistoryBudgetEvictsLeastRecentlyAccessedItemAndInvalidatesItsCache() {
        MarketScope market = new MarketScope("US", "Normal", "Alliance");
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        long[] canonicalIds = {991234574L, 991234575L, 991234576L};
        long[] internalIds = new long[canonicalIds.length];
        try {
            for (int i = 0; i < canonicalIds.length; i++) {
                internalIds[i] = jdbcTemplate.queryForObject("""
                        INSERT INTO catalog_item (canonical_id, name, verification_status, source_provider)
                        VALUES (?, 'LRU Test Ore', 'UNVERIFIED', 'FOREVERDB') RETURNING id
                        """, Long.class, canonicalIds[i]);
            }
            for (int i = 0; i < 2; i++) {
                var point = new NormalizedBatch.HistoricalObservation(canonicalIds[i],
                        now.minusSeconds(3600), 10L, null, 12L, null, 2L, 3L,
                        true, "TK_UNIT_WEIGHTED_MEDIAN", "test");
                historyPublisher.publish(market, canonicalIds[i], 1000 + i,
                        now.minusSeconds(120 - i * 60L), List.of(point));
            }
            historyCache.recordAccess(market.key(), canonicalIds[0], now);
            long budget = jdbcTemplate.queryForObject(
                    "SELECT logical_bytes FROM tk_history_budget WHERE singleton_id = 1", Long.class);
            var limited = new JdbcMarketPublicationRepository(jdbcTemplate, budget);
            var point = new MarketPublicationRepository.ResolvedObservation(internalIds[2],
                    now.minusSeconds(3600), 10L, null, 12L, null, 2L, 3L,
                    true, "TK_UNIT_WEIGHTED_MEDIAN", "test");
            var batch = new MarketHistoryPublication.Batch(market, "TK", now,
                    List.of(), now.minusSeconds(30 * 86400L));
            new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> limited.publishHistory(batch, List.of(point)));
            assertEquals(1L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_history WHERE item_id = ? AND source_provider = 'TK'",
                    Long.class, internalIds[0]));
            assertEquals(0L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_history WHERE item_id = ? AND source_provider = 'TK'",
                    Long.class, internalIds[1]));
            assertFalse(historyCache.fresh(market.key(), canonicalIds[1], 1001,
                    now.minusSeconds(3600), now));
            assertEquals(1L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_history WHERE item_id = ? AND source_provider = 'TK'",
                    Long.class, internalIds[2]));
        } finally {
            for (long internalId : internalIds) {
                if (internalId != 0) {
                    jdbcTemplate.update("DELETE FROM tk_history_cache WHERE item_id = ?", internalId);
                    jdbcTemplate.update("DELETE FROM market_history WHERE item_id = ?", internalId);
                    jdbcTemplate.update("DELETE FROM catalog_item WHERE id = ?", internalId);
                }
            }
        }
    }

    @Test
    void logRetentionRemovesOldTerminalRecordsButPreservesActiveAndRecentRecords() {
        Instant now = Instant.now();
        Instant old = now.minusSeconds(31L * 86400);
        UUID active = UUID.randomUUID();
        UUID recent = UUID.randomUUID();
        String activeKey = "retention-active-" + active;
        String recentKey = "retention-recent-" + recent;
        try {
            createRunningExecution(active, SyncWorkflow.CATALOG, activeKey, old);
            createRunningExecution(recent, SyncWorkflow.CATALOG, recentKey, now);
            jdbcTemplate.update("""
                    UPDATE sync_execution SET status = 'SUCCEEDED', completed_at = ? WHERE id = ?
                    """, java.sql.Timestamp.from(now), recent);
            long activeAttempt = jdbcTemplate.queryForObject("""
                    INSERT INTO sync_attempt (workflow, started_at, completed_at, status, execution_id)
                    VALUES ('catalog', ?, ?, 'SUCCEEDED', ?) RETURNING id
                    """, Long.class, java.sql.Timestamp.from(old), java.sql.Timestamp.from(old), active);
            long orphanAttempt = jdbcTemplate.queryForObject("""
                    INSERT INTO sync_attempt (workflow, started_at, completed_at, status)
                    VALUES ('catalog', ?, ?, 'FAILED') RETURNING id
                    """, Long.class, java.sql.Timestamp.from(old), java.sql.Timestamp.from(old));
            new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                    syncRepository.deleteExpiredLogs(now.minusSeconds(30L * 86400)));
            assertTrue(syncRepository.execution(active).isPresent());
            assertTrue(syncRepository.execution(recent).isPresent());
            assertEquals(1L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM sync_attempt WHERE id = ?", Long.class, activeAttempt));
            assertEquals(0L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM sync_attempt WHERE id = ?", Long.class, orphanAttempt));
        } finally {
            jdbcTemplate.update("DELETE FROM sync_attempt WHERE execution_id IN (?, ?)", active, recent);
            jdbcTemplate.update("DELETE FROM sync_execution WHERE id IN (?, ?)", active, recent);
            jdbcTemplate.update("DELETE FROM sync_workflow WHERE dataset_key IN (?, ?)", activeKey, recentKey);
        }
    }

    @Test
    @Order(2)
    void appliesInitialMigration() {
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success",
                Long.class));
    }

    @Test
    @Order(3)
    void initializesProductionSchemaWithoutInstallingFixtureOrUserData() {
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '4' AND success",
                Long.class));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '6' AND success",
                Long.class));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE version = '7' AND success",
                Long.class));
        for (String table : List.of("catalog_item", "provider_mapping", "market_snapshot",
                "market_history", "sync_workflow", "sync_attempt", "sync_execution",
                "market_publication", "market_current_publication", "market_listing",
                "market_listing_stage", "market_snapshot_stage", "profession_reference_source",
                "profession_reference_stage",
                "character_profile",
                "character_profession", "inventory_entry", "character_goal", "profession_recipe",
                "recipe_material", "reference_correction", "profession_reference",
                "manual_gathering_assertion", "market_watchlist")) {
            assertEquals(0L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM " + table, Long.class), table + " should start empty");
        }
        assertNotNull(catalogService);
        assertNotNull(referenceService);
    }

    @Test
    @Order(4)
    void reportsEmptyDataAndUnavailableMarketBeforeSynchronization() throws IOException, InterruptedException {
        for (String path : List.of(
                "/api/v1/catalog/items",
                "/api/v1/catalog/recipes",
                "/api/v1/markets/watchlist",
                "/api/v1/sync/attempts",
                "/api/v1/sync/executions",
                "/api/v1/reference/professions")) {
            HttpResponse<String> response = httpClient.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + path))
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), path);
            assertEquals("[]", response.body(), path);
        }

        HttpResponse<String> status = httpClient.send(
                HttpRequest.newBuilder(URI.create(
                                "http://127.0.0.1:" + serverPort + "/api/v1/sync/status"))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, status.statusCode());
        assertTrue(status.body().contains("\"availability\":\"NOT_CONFIGURED\""));
        assertTrue(status.body().contains("\"status\":\"NOT_RUN\""));

        HttpResponse<String> market = httpClient.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + "/api/v1/markets/2770"))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(404, market.statusCode());
        assertTrue(market.body().contains("\"title\":\"MARKET_UNAVAILABLE\""));

        CsrfCredentials csrf = getCsrfCredentials(allowedOrigin());
        HttpResponse<String> unconfiguredRun = httpClient.send(
                HttpRequest.newBuilder(URI.create(
                                "http://127.0.0.1:" + serverPort + "/api/v1/sync/current-market/run"))
                        .header("Origin", allowedOrigin())
                        .header("Cookie", csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(202, unconfiguredRun.statusCode());
        assertTrue(unconfiguredRun.body().contains("\"status\":\"BLOCKED\""));
    }

    @Sql(scripts = {"/fixtures/cleanup-synthetic-data.sql", "/fixtures/synthetic-data.sql"})
    @Sql(scripts = "/fixtures/cleanup-synthetic-data.sql",
            executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
    @Test
    void characterProfileEndpointSavesMixedChangesAtomically() throws IOException, InterruptedException {
        String origin = allowedOrigin();
        CsrfCredentials csrf = getCsrfCredentials(origin);
        String id = createTestCharacter("Fixture Character", origin, csrf);
        HttpRequest request = authorizedJsonRequest("/api/v1/characters/" + id + "/profile", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    {"name":"Bulk Rollback Character","professions":[
                      {"profession":"Mining","remove":true},
                      {"profession":"Herbalism","skillLevel":20,"rankCap":null,
                       "targetSkill":50,"strategy":"Economy","remove":false,"clearGoal":false}
                    ]}
                    """)).build();
        HttpResponse<String> saved = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, saved.statusCode());
        HttpResponse<String> detail = get("/api/v1/characters/" + id);
        assertTrue(detail.body().contains("\"name\":\"Bulk Rollback Character\""));
        assertTrue(detail.body().contains("\"profession\":\"Herbalism\""));
        assertTrue(detail.body().contains("\"targetSkill\":50"));
        assertFalse(detail.body().contains("\"profession\":\"Mining\""));
    }

    @Sql(scripts = {"/fixtures/cleanup-synthetic-data.sql", "/fixtures/synthetic-data.sql"})
    @Sql(scripts = "/fixtures/cleanup-synthetic-data.sql",
            executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
    @Test
    void servesCatalogMarketAndSyncApis() throws IOException, InterruptedException {
        jdbcTemplate.update("UPDATE catalog_item SET source_provider = 'FOREVERDB' WHERE canonical_id = 2770");
        HttpRequest itemsRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/catalog/items?q=Copper"))
                .GET()
                .build();
        HttpResponse<String> items = httpClient.send(itemsRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, items.statusCode());
        assertTrue(items.body().contains("Copper Ore"));
        assertTrue(items.body().contains("\"sourceProvider\":\"FOREVERDB\""));

        HttpRequest marketRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/markets/2770"))
                .GET()
                .build();
        HttpResponse<String> market = httpClient.send(marketRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(404, market.statusCode());
        assertTrue(market.body().contains("\"title\":\"MARKET_UNAVAILABLE\""));

        HttpRequest syncRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/sync/status"))
                .GET()
                .build();
        HttpResponse<String> sync = httpClient.send(syncRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, sync.statusCode());
        assertTrue(sync.body().contains("\"status\":\"LEGACY_UNVERIFIED\""));

        HttpRequest historyRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/markets/2770/history"))
                .GET()
                .build();
        HttpResponse<String> history = httpClient.send(historyRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, history.statusCode());
        assertTrue(history.body().contains("\"maximumCopper\":null"));

        HttpRequest watchlistRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/markets/watchlist"))
                .GET()
                .build();
        HttpResponse<String> watchlist = httpClient.send(watchlistRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, watchlist.statusCode());
        assertTrue(watchlist.body().contains("Copper Ore"));
        assertTrue(watchlist.body().contains("\"itemSourceProvider\":\"FOREVERDB\""));

        HttpRequest referenceRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/reference/professions?profession=Mining"))
                .GET()
                .build();
        HttpResponse<String> reference = httpClient.send(referenceRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, reference.statusCode());
        assertTrue(reference.body().contains("Apprentice Mining"));
        assertTrue(reference.body().contains("\"verificationStatus\":\"UNVERIFIED\""));
    }

    @Test
    void pagesAndSearchesLargeCatalogWithoutLosingStableOrder() throws Exception {
        jdbcTemplate.update("""
                INSERT INTO catalog_item (canonical_id, name, verification_status)
                SELECT 950000000 + n, 'Synthetic Catalog ' || lpad(n::text, 5, '0'), 'UNVERIFIED'
                FROM generate_series(1, 25000) AS n
                """);
        try {
            tools.jackson.databind.ObjectMapper mapper = new tools.jackson.databind.ObjectMapper();
            String base = "http://127.0.0.1:" + serverPort + "/api/v1/catalog/items";
            HttpResponse<String> first = httpClient.send(HttpRequest.newBuilder(URI.create(
                    base + "?q=Synthetic&limit=51&offset=0")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            HttpResponse<String> second = httpClient.send(HttpRequest.newBuilder(URI.create(
                    base + "?q=Synthetic&limit=51&offset=50")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, first.statusCode());
            assertEquals("true", first.headers().firstValue("X-Catalog-Paginated").orElse(null));
            assertEquals(51, mapper.readTree(first.body()).size());
            assertEquals("Synthetic Catalog 00001", mapper.readTree(first.body()).get(0).get("name").stringValue());
            assertEquals("Synthetic Catalog 00051", mapper.readTree(second.body()).get(0).get("name").stringValue());
            HttpResponse<String> last = httpClient.send(HttpRequest.newBuilder(URI.create(
                    base + "?q=25000&limit=51&offset=0")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(1, mapper.readTree(last.body()).size());
            assertEquals("Synthetic Catalog 25000", mapper.readTree(last.body()).get(0).get("name").stringValue());
            HttpResponse<String> detail = httpClient.send(HttpRequest.newBuilder(URI.create(
                    base + "/950025000")).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, detail.statusCode());
            assertEquals("Synthetic Catalog 25000", mapper.readTree(detail.body()).get("name").stringValue());
            HttpResponse<String> invalid = httpClient.send(HttpRequest.newBuilder(URI.create(
                    base + "?limit=101")).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(400, invalid.statusCode());
        } finally {
            jdbcTemplate.update("DELETE FROM catalog_item WHERE canonical_id BETWEEN 950000001 AND 950025000");
        }
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void foreverDbCatalogPublicationHandlesFullCatalogInOneTransaction() {
        int size = 24_000;
        List<CatalogPublication.Item> items = java.util.stream.IntStream.range(0, size)
                .mapToObj(index -> new CatalogPublication.Item(
                        null, Long.toString(1_000_000_000L + index),
                        "Synthetic Catalog Item " + index, null, "UNVERIFIED",
                        "ForeverDB.net", false, List.of()))
                .toList();

        catalogService.publish(new CatalogPublication.Batch(
                "FOREVERDB", null, Instant.parse("2026-01-01T12:00:00Z"), items));

        assertEquals(size, jdbcTemplate.queryForObject("""
                SELECT count(*) FROM provider_mapping
                WHERE provider = 'FOREVERDB'
                  AND provider_item_id BETWEEN '1000000000' AND '1000023999'
                """, Integer.class));
    }

    @Test
    void foreverDbPublicationPreservesIdentityOwnershipAndVendorSellSemantics() {
        Instant retrievedAt = Instant.parse("2026-01-01T12:00:00Z");
        java.time.OffsetDateTime observedAt =
                java.time.OffsetDateTime.ofInstant(retrievedAt, java.time.ZoneOffset.UTC);
        List<ProviderSource> sources = List.of(new ProviderSource(
                "foreverdb", "GPL-3.0", "ForeverDB", "https://foreverdb.net"));
        long compatibleId = jdbcTemplate.queryForObject(
                "SELECT nextval('catalog_item_canonical_id_seq')", Long.class);
        long conflictingId = jdbcTemplate.queryForObject(
                "SELECT nextval('catalog_item_canonical_id_seq')", Long.class);
        long fillableId = jdbcTemplate.queryForObject(
                "SELECT nextval('catalog_item_canonical_id_seq')", Long.class);
        try {
            jdbcTemplate.update("""
                    INSERT INTO catalog_item
                        (canonical_id, name, vendor_sell_copper, retrieval_observed_at,
                         verification_status, source_observed_at, retrieved_at, source_provider,
                         vendor_sell_source_provider, vendor_sell_retrieved_at)
                    VALUES (?, 'Compatible Ore', 123, ?, 'UNVERIFIED', ?, ?, 'BLIZZARD',
                            'BLIZZARD', ?),
                           (?, 'Independent Ore', 456, ?, 'UNVERIFIED', ?, ?, 'BLIZZARD',
                            'BLIZZARD', ?),
                           (?, 'Fillable Ore', NULL, ?, 'UNVERIFIED', ?, ?, 'BLIZZARD',
                            NULL, NULL)
                    """, compatibleId, observedAt, observedAt, observedAt, observedAt,
                    conflictingId, observedAt, observedAt, observedAt, observedAt,
                    fillableId, observedAt, observedAt, observedAt);
            jdbcTemplate.update("""
                    INSERT INTO provider_mapping (item_id, provider, provider_item_id)
                    SELECT id, 'BLIZZARD', canonical_id::text
                    FROM catalog_item WHERE canonical_id IN (?, ?, ?)
                    """, compatibleId, conflictingId, fillableId);

            catalogService.publish(new CatalogPublication.Batch(
                    "FOREVERDB",
                    null,
                    retrievedAt,
                    List.of(
                            new CatalogPublication.Item(
                                    null, Long.toString(compatibleId), "Compatible Ore", 0L,
                                    "UNVERIFIED", "ForeverDB.net", true, sources),
                            new CatalogPublication.Item(
                                    null, Long.toString(conflictingId), "Different Ore", null,
                                    "UNVERIFIED", "ForeverDB.net", false, sources),
                            new CatalogPublication.Item(
                                    null, Long.toString(fillableId), "Fillable Ore", 0L,
                                    "UNVERIFIED", "ForeverDB.net", true, sources))));

            assertEquals(1L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM provider_mapping forever
                    JOIN provider_mapping blizzard ON blizzard.item_id = forever.item_id
                    WHERE forever.provider = 'FOREVERDB'
                      AND forever.provider_item_id = ?
                      AND blizzard.provider = 'BLIZZARD'
                    """, Long.class, Long.toString(compatibleId)));
            assertEquals(123L, jdbcTemplate.queryForObject("""
                    SELECT vendor_sell_copper FROM catalog_item WHERE canonical_id = ?
                    """, Long.class, compatibleId));
            assertEquals("BLIZZARD", jdbcTemplate.queryForObject("""
                    SELECT source_provider FROM catalog_item WHERE canonical_id = ?
                    """, String.class, compatibleId));
            assertEquals(0L, jdbcTemplate.queryForObject("""
                    SELECT vendor_sell_copper FROM catalog_item WHERE canonical_id = ?
                    """, Long.class, fillableId));
            assertEquals("FOREVERDB", jdbcTemplate.queryForObject("""
                    SELECT vendor_sell_source_provider FROM catalog_item WHERE canonical_id = ?
                    """, String.class, fillableId));
            assertEquals("BLIZZARD", jdbcTemplate.queryForObject("""
                    SELECT source_provider FROM catalog_item WHERE canonical_id = ?
                    """, String.class, fillableId));

            long independentForeverId = jdbcTemplate.queryForObject("""
                    SELECT item.id FROM catalog_item item
                    JOIN provider_mapping mapping ON mapping.item_id = item.id
                    WHERE mapping.provider = 'FOREVERDB' AND mapping.provider_item_id = ?
                    """, Long.class, Long.toString(conflictingId));
            long independentBlizzardId = jdbcTemplate.queryForObject("""
                    SELECT item.id FROM catalog_item item
                    JOIN provider_mapping mapping ON mapping.item_id = item.id
                    WHERE mapping.provider = 'BLIZZARD' AND mapping.provider_item_id = ?
                    """, Long.class, Long.toString(conflictingId));
            assertNotEquals(independentBlizzardId, independentForeverId);
            assertEquals(456L, jdbcTemplate.queryForObject("""
                    SELECT vendor_sell_copper FROM catalog_item WHERE id = ?
                    """, Long.class, independentBlizzardId));

            catalogService.publish(new CatalogPublication.Batch(
                    "FOREVERDB", null, retrievedAt,
                    List.of(new CatalogPublication.Item(
                            null, "vendor-semantics", "Vendor Semantics", 9L,
                            "UNVERIFIED", "ForeverDB.net", true, sources))));
            Long vendorItemId = jdbcTemplate.queryForObject("""
                    SELECT item.id FROM catalog_item item
                    JOIN provider_mapping mapping ON mapping.item_id = item.id
                    WHERE mapping.provider = 'FOREVERDB'
                      AND mapping.provider_item_id = 'vendor-semantics'
                    """, Long.class);

            publishForeverDbItem(retrievedAt, sources, "vendor-semantics", null, false);
            assertEquals(9L, jdbcTemplate.queryForObject(
                    "SELECT vendor_sell_copper FROM catalog_item WHERE id = ?",
                    Long.class, vendorItemId));

            publishForeverDbItem(retrievedAt, sources, "vendor-semantics", null, true);
            assertNull(jdbcTemplate.queryForObject(
                    "SELECT vendor_sell_copper FROM catalog_item WHERE id = ?",
                    Long.class, vendorItemId));

            publishForeverDbItem(retrievedAt, sources, "vendor-semantics", 0L, true);
            assertEquals(0L, jdbcTemplate.queryForObject(
                    "SELECT vendor_sell_copper FROM catalog_item WHERE id = ?",
                    Long.class, vendorItemId));
            assertEquals("FOREVERDB", jdbcTemplate.queryForObject("""
                    SELECT vendor_sell_source_provider FROM catalog_item WHERE id = ?
                    """, String.class, vendorItemId));
        } finally {
            List<Long> foreverDbInternalIds = jdbcTemplate.queryForList("""
                    SELECT item_id FROM provider_mapping
                    WHERE provider = 'FOREVERDB'
                      AND provider_item_id IN (?, ?, ?, 'vendor-semantics')
                    """, Long.class, Long.toString(compatibleId), Long.toString(conflictingId),
                    Long.toString(fillableId));
            jdbcTemplate.update("""
                    DELETE FROM provider_mapping
                    WHERE (provider = 'BLIZZARD' AND provider_item_id IN (?, ?, ?))
                       OR (provider = 'FOREVERDB'
                           AND provider_item_id IN (?, ?, ?, 'vendor-semantics'))
                    """, Long.toString(compatibleId), Long.toString(conflictingId),
                    Long.toString(fillableId),
                    Long.toString(compatibleId), Long.toString(conflictingId),
                    Long.toString(fillableId));
            if (!foreverDbInternalIds.isEmpty()) {
                jdbcTemplate.update("DELETE FROM catalog_item WHERE id IN (" +
                        foreverDbInternalIds.stream().map(ignored -> "?")
                                .collect(java.util.stream.Collectors.joining(",")) + ")",
                        foreverDbInternalIds.toArray());
            }
            jdbcTemplate.update("DELETE FROM catalog_item WHERE canonical_id IN (?, ?, ?)",
                    compatibleId, conflictingId, fillableId);
        }
    }

    @Test
    @Order(5)
    void publishesForeverDbProfessionDataInEitherWorkflowOrder() {
        publishForeverDbProfessionOrder(true);
        publishForeverDbProfessionOrder(false);
    }

    @Test
    void publishesForeverDbDataWithoutPerRecordSourceOrOptionalSkillMetadata() {
        String prefix = testProviderPrefix();
        String outputId = prefix + "1";
        String gatheringItemId = prefix + "2";
        String recipeId = prefix + "-recipe";
        String rankKey = prefix + "-rank";
        String datasetKey = prefix + "-optional-metadata";
        UUID executionId = UUID.randomUUID();
        Instant retrievedAt = Instant.parse("2026-01-01T12:00:00Z");
        List<CatalogPublication.Item> items = List.of(
                new CatalogPublication.Item(
                        null, outputId, "Output Item", null,
                        "PROVIDER_REPORTED", "ForeverDB.net", false, List.of()),
                new CatalogPublication.Item(
                        null, gatheringItemId, "Gathering Item", null,
                        "PROVIDER_REPORTED", "ForeverDB.net", false, List.of()));
        List<ProfessionReferencePublication.Entry> entries = List.of(
                new ProfessionReferencePublication.Entry(
                        "Mining", "training", rankKey, "Unknown Rank Skills",
                        null, null, "PROVIDER_REPORTED", "ForeverDB.net", "", null, List.of()),
                new ProfessionReferencePublication.Entry(
                        "Mining", "gathering", gatheringItemId, "Gathering Item",
                        null, null, "PROVIDER_REPORTED", "ForeverDB.net",
                        "activity:GATHERING", "UNKNOWN", List.of()));
        CatalogPublication.Recipe recipe = new CatalogPublication.Recipe(
                recipeId, "Mining", "Unknown Profession Details", null, null,
                null, null, null, null, null,
                outputId, 1, 1, List.of(), "PROVIDER_REPORTED",
                "PROVIDER_REPORTED", "ForeverDB.net", List.of(), List.of());
        Set<String> completedScopes = Set.of(
                "Mining:training", "Mining:recipes", "Mining:gathering",
                "Herbalism:training", "Herbalism:recipes", "Herbalism:gathering");

        try {
            catalogService.publish(new CatalogPublication.Batch(
                    "FOREVERDB", null, retrievedAt, items));
            catalogService.publishRecipes(
                    "FOREVERDB", null, retrievedAt, List.of(recipe), Set.of("Mining:recipes"));
            createRunningExecution(
                    executionId, SyncWorkflow.PROFESSION_REFERENCE, datasetKey, retrievedAt);
            referenceService.stage(
                    executionId, "FOREVERDB", null, retrievedAt, entries);
            referenceService.publish(new ProfessionReferencePublication.Batch(
                    executionId, "FOREVERDB", null, retrievedAt, entries, completedScopes));

            assertEquals("[]", jdbcTemplate.queryForObject("""
                    SELECT item.source_license_metadata::text FROM catalog_item item
                    JOIN provider_mapping mapping ON mapping.item_id = item.id
                    WHERE mapping.provider = 'FOREVERDB' AND mapping.provider_item_id = ?
                    """, String.class, outputId));
            assertEquals("[]", jdbcTemplate.queryForObject("""
                    SELECT source_license_metadata::text FROM profession_recipe
                    WHERE source_provider = 'FOREVERDB' AND provider_recipe_id = ?
                    """, String.class, recipeId));
            assertEquals("[]", jdbcTemplate.queryForObject("""
                    SELECT training_requirements::text FROM profession_recipe
                    WHERE source_provider = 'FOREVERDB' AND provider_recipe_id = ?
                    """, String.class, recipeId));
            assertNull(jdbcTemplate.queryForObject("""
                    SELECT skill_orange FROM profession_recipe
                    WHERE source_provider = 'FOREVERDB' AND provider_recipe_id = ?
                    """, Integer.class, recipeId));
            assertEquals(0L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM recipe_material material
                    JOIN profession_recipe recipe ON recipe.id = material.recipe_id
                    WHERE recipe.source_provider = 'FOREVERDB'
                      AND recipe.provider_recipe_id = ?
                    """, Long.class, recipeId));
            assertEquals("[]", jdbcTemplate.queryForObject("""
                    SELECT source_license_metadata::text FROM profession_reference_source
                    WHERE provider = 'FOREVERDB' AND subject_key = ?
                    """, String.class, rankKey));
            assertNull(jdbcTemplate.queryForObject("""
                    SELECT minimum_skill FROM profession_reference_source
                    WHERE provider = 'FOREVERDB' AND subject_key = ?
                    """, Integer.class, rankKey));
        } finally {
            cleanupForeverDbTestData(prefix, List.of(executionId), List.of(datasetKey));
        }
    }

    @Test
    void enforcesAndResetsForeverDbDailyRequestBudget() {
        jdbcTemplate.update("""
                INSERT INTO foreverdb_request_budget (singleton_id, quota_date, request_count)
                VALUES (1, (CURRENT_TIMESTAMP AT TIME ZONE 'UTC')::date, 5000)
                ON CONFLICT (singleton_id) DO UPDATE
                SET quota_date = EXCLUDED.quota_date, request_count = EXCLUDED.request_count
                """);
        try {
            SyncProviderException exceeded = assertThrows(
                    SyncProviderException.class, foreverDbDailyRequestBudget::run);
            assertEquals("FOREVERDB_FREE_DAILY_REQUEST_LIMIT", exceeded.code());
            assertEquals(5000, jdbcTemplate.queryForObject(
                    "SELECT request_count FROM foreverdb_request_budget WHERE singleton_id = 1",
                    Integer.class));

            jdbcTemplate.update("""
                    UPDATE foreverdb_request_budget
                    SET quota_date = (CURRENT_TIMESTAMP AT TIME ZONE 'UTC')::date - 1
                    WHERE singleton_id = 1
                    """);
            foreverDbDailyRequestBudget.run();
            assertEquals(1, jdbcTemplate.queryForObject(
                    "SELECT request_count FROM foreverdb_request_budget WHERE singleton_id = 1",
                    Integer.class));
            assertEquals(1, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM foreverdb_request_budget
                    WHERE singleton_id = 1
                      AND quota_date = (CURRENT_TIMESTAMP AT TIME ZONE 'UTC')::date
                    """, Integer.class));
        } finally {
            jdbcTemplate.update("DELETE FROM foreverdb_request_budget WHERE singleton_id = 1");
        }
    }

    @Test
    void rollsBackCatalogAndRecipeChangesWhenProfessionScopePublicationFails() {
        String prefix = testProviderPrefix();
        String outputId = prefix + "1";
        String materialId = prefix + "2";
        String replacementOutputId = prefix + "3";
        String replacementMaterialId = prefix + "4";
        String recipeId = prefix + "-recipe";
        String replacementRecipeId = prefix + "-replacement-recipe";
        String rankKey = prefix + "-rank";
        UUID baselineExecutionId = UUID.randomUUID();
        UUID failedExecutionId = UUID.randomUUID();
        String baselineDatasetKey = prefix + "-baseline";
        String failedDatasetKey = prefix + "-failed";
        Instant retrievedAt = Instant.parse("2026-01-01T12:00:00Z");
        List<ProviderSource> sources = foreverDbTestSources();
        Set<String> completedScopes = Set.of(
                "Mining:recipes", "Mining:training", "Mining:gathering");
        List<CatalogPublication.Item> baselineItems =
                foreverDbTestItems(outputId, materialId, sources);
        CatalogPublication.Recipe baselineRecipe =
                foreverDbTestRecipe(recipeId, outputId, materialId, sources);
        List<ProfessionReferencePublication.Entry> baselineEntries =
                foreverDbTestReferences(rankKey, materialId, sources);

        try {
            catalogService.publish(new CatalogPublication.Batch(
                    "FOREVERDB", null, retrievedAt, baselineItems));
            catalogService.publishRecipes(
                    "FOREVERDB", null, retrievedAt, List.of(baselineRecipe),
                    Set.of("Mining:recipes"));
            createRunningExecution(
                    baselineExecutionId, SyncWorkflow.PROFESSION_REFERENCE,
                    baselineDatasetKey, retrievedAt);
            referenceService.stage(
                    baselineExecutionId, "FOREVERDB", null, retrievedAt, baselineEntries);
            referenceService.publish(new ProfessionReferencePublication.Batch(
                    baselineExecutionId, "FOREVERDB", null, retrievedAt,
                    baselineEntries, completedScopes));

            createRunningExecution(
                    failedExecutionId, SyncWorkflow.PROFESSION_REFERENCE,
                    failedDatasetKey, retrievedAt);
            List<ProfessionReferencePublication.Entry> invalidEntries = List.of(
                    new ProfessionReferencePublication.Entry(
                            "Mining", "training", " ", "Invalid Replacement Rank",
                            1, 75, "FOREVER_VERIFIED", "ForeverDB.net", "", null, sources));
            NormalizedBatch.ProfessionReferenceBatch replacementBatch =
                    new NormalizedBatch.ProfessionReferenceBatch(
                            "FOREVERDB",
                            "ForeverDB.net",
                            null,
                            retrievedAt.plusSeconds(60),
                            true,
                            false,
                            invalidEntries,
                            List.of(foreverDbTestRecipe(
                                    replacementRecipeId, replacementOutputId,
                                    replacementMaterialId, sources)),
                            foreverDbTestItems(replacementOutputId, replacementMaterialId, sources),
                            completedScopes,
                            new SyncCoverage(4, 4, 4, 0, 0));

            assertThrows(InvalidRequestException.class, () -> syncPublication.publishProfessionReference(
                    failedExecutionId, replacementBatch, "replacement-fingerprint", null));

            assertEquals(1L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM profession_recipe
                    WHERE source_provider = 'FOREVERDB' AND provider_recipe_id = ?
                    """, Long.class, recipeId));
            assertEquals(0L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM profession_recipe
                    WHERE source_provider = 'FOREVERDB' AND provider_recipe_id = ?
                    """, Long.class, replacementRecipeId));
            assertEquals(1L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM profession_reference_source
                    WHERE provider = 'FOREVERDB' AND subject_type = 'training'
                      AND subject_key = ?
                    """, Long.class, rankKey));
            assertEquals(0L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM provider_mapping
                    WHERE provider = 'FOREVERDB' AND provider_item_id IN (?, ?)
                    """, Long.class, replacementOutputId, replacementMaterialId));
        } finally {
            cleanupForeverDbTestData(
                    prefix,
                    List.of(baselineExecutionId, failedExecutionId),
                    List.of(baselineDatasetKey, failedDatasetKey));
        }
    }

    @Test
    void preservesPreviouslyPublishedScopesWhenIndependentReferenceScopeIsIncomplete() {
        String prefix = testProviderPrefix();
        String outputId = prefix + "1";
        String materialId = prefix + "2";
        String recipeId = prefix + "-recipe";
        String rankKey = prefix + "-rank";
        String replacementRankKey = prefix + "-herbalism-rank";
        UUID baselineExecutionId = UUID.randomUUID();
        UUID partialExecutionId = UUID.randomUUID();
        String baselineDatasetKey = prefix + "-baseline";
        String partialDatasetKey = prefix + "-partial";
        Instant retrievedAt = Instant.parse("2026-01-01T12:00:00Z");
        List<ProviderSource> sources = foreverDbTestSources();
        List<CatalogPublication.Item> items =
                foreverDbTestItems(outputId, materialId, sources);
        List<ProfessionReferencePublication.Entry> baselineEntries =
                foreverDbTestReferences(rankKey, materialId, sources);
        List<ProfessionReferencePublication.Entry> partialEntries = List.of(
                new ProfessionReferencePublication.Entry(
                        "Herbalism", "training", replacementRankKey, "Replacement Herbalism Rank",
                        1, 75, "FOREVER_VERIFIED", "ForeverDB.net", "", null, sources));

        try {
            catalogService.publish(new CatalogPublication.Batch(
                    "FOREVERDB", null, retrievedAt, items));
            catalogService.publishRecipes(
                    "FOREVERDB", null, retrievedAt,
                    List.of(foreverDbTestRecipe(recipeId, outputId, materialId, sources)),
                    Set.of("Mining:recipes"));
            createRunningExecution(
                    baselineExecutionId, SyncWorkflow.PROFESSION_REFERENCE,
                    baselineDatasetKey, retrievedAt);
            referenceService.stage(
                    baselineExecutionId, "FOREVERDB", null, retrievedAt, baselineEntries);
            referenceService.publish(new ProfessionReferencePublication.Batch(
                    baselineExecutionId,
                    "FOREVERDB",
                    null,
                    retrievedAt,
                    baselineEntries,
                    Set.of("Mining:training", "Mining:gathering", "Mining:recipes")));

            createRunningExecution(
                    partialExecutionId, SyncWorkflow.PROFESSION_REFERENCE,
                    partialDatasetKey, retrievedAt.plusSeconds(60));
            var partialBatch = new NormalizedBatch.ProfessionReferenceBatch(
                    "FOREVERDB",
                    "ForeverDB.net",
                    null,
                    retrievedAt.plusSeconds(60),
                    false,
                    false,
                    partialEntries,
                    List.of(),
                    List.of(),
                    Set.of("Herbalism:training"),
                    Set.of(
                            "Mining:training", "Mining:recipes", "Mining:gathering",
                            "Herbalism:recipes", "Herbalism:gathering").stream()
                            .collect(java.util.stream.Collectors.toMap(
                                    scope -> scope,
                                    ignored -> "FOREVERDB_TEMPORARILY_UNAVAILABLE")),
                    new SyncCoverage(1, 1, 1, 0, 0));
            referenceService.stage(
                    partialExecutionId, "FOREVERDB", null,
                    partialBatch.retrievedAt(), partialBatch.records());
            syncPublication.publishProfessionReference(
                    partialExecutionId, partialBatch, prefix + "-partial-fingerprint", null);

            assertEquals(1L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM profession_recipe
                    WHERE source_provider = 'FOREVERDB' AND provider_recipe_id = ?
                    """, Long.class, recipeId));
            assertEquals(1L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM profession_reference_source
                    WHERE provider = 'FOREVERDB' AND subject_type = 'training'
                      AND subject_key = ?
                    """, Long.class, rankKey));
            assertEquals(1L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM profession_reference_source
                    WHERE provider = 'FOREVERDB' AND profession = 'Herbalism'
                      AND subject_type = 'training' AND subject_key = ?
                    """, Long.class, replacementRankKey));
            assertEquals(1L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM profession_reference_source
                    WHERE provider = 'FOREVERDB' AND subject_type = 'gathering'
                      AND subject_key = ?
                    """, Long.class, Long.toString(canonicalItemId(materialId))));
        } finally {
            cleanupForeverDbTestData(
                    prefix,
                    List.of(baselineExecutionId, partialExecutionId),
                    List.of(baselineDatasetKey, partialDatasetKey));
        }
    }

    private void publishForeverDbItem(
            Instant retrievedAt,
            List<ProviderSource> sources,
            String providerItemId,
            Long price,
            boolean pricePresent) {
        catalogService.publish(new CatalogPublication.Batch(
                "FOREVERDB",
                null,
                retrievedAt,
                List.of(new CatalogPublication.Item(
                        null, providerItemId, "Vendor Semantics", price,
                        "UNVERIFIED", "ForeverDB.net", pricePresent, sources))));
    }

    private void publishForeverDbProfessionOrder(boolean catalogFirst) {
        String prefix = testProviderPrefix();
        String outputId = prefix + "1";
        String materialId = prefix + "2";
        String recipeId = prefix + "-recipe";
        String rankKey = prefix + "-rank";
        String datasetKey = prefix;
        UUID catalogExecutionId = UUID.randomUUID();
        UUID professionExecutionId = UUID.randomUUID();
        Instant retrievedAt = Instant.parse("2026-01-01T12:00:00Z");
        List<ProviderSource> sources = foreverDbTestSources();
        List<CatalogPublication.Item> items =
                foreverDbTestItems(outputId, materialId, sources);
        Set<String> completedScopes = Set.of(
                "Mining:recipes", "Mining:training", "Mining:gathering");
        List<ProfessionReferencePublication.Entry> records =
                foreverDbTestReferences(rankKey, materialId, sources);

        try {
            createRunningExecution(
                    catalogExecutionId, SyncWorkflow.CATALOG, datasetKey, retrievedAt);
            createRunningExecution(
                    professionExecutionId, SyncWorkflow.PROFESSION_REFERENCE,
                    datasetKey, retrievedAt);
            NormalizedBatch.CatalogBatch catalogBatch = new NormalizedBatch.CatalogBatch(
                    "FOREVERDB", "ForeverDB.net", null, retrievedAt, true, false,
                    items, new SyncCoverage(2, 2, 2, 0, 0));
            NormalizedBatch.ProfessionReferenceBatch professionBatch =
                    new NormalizedBatch.ProfessionReferenceBatch(
                            "FOREVERDB",
                            "ForeverDB.net",
                            null,
                            retrievedAt,
                            true,
                            false,
                            records,
                            List.of(foreverDbTestRecipe(recipeId, outputId, materialId, sources)),
                            catalogFirst ? List.of() : items,
                            completedScopes,
                            new SyncCoverage(5, 5, 4, 0, 0));

            if (catalogFirst) {
                syncPublication.publishCatalog(
                        catalogExecutionId, catalogBatch, prefix + "-catalog", null);
            }
            referenceService.stage(
                    professionExecutionId, "FOREVERDB", null, retrievedAt, records);
            syncPublication.publishProfessionReference(
                    professionExecutionId, professionBatch, prefix + "-profession", null);
            if (!catalogFirst) {
                syncPublication.publishCatalog(
                        catalogExecutionId, catalogBatch, prefix + "-catalog", null);
            }

            long outputInternalId = providerItemInternalId(outputId);
            long materialInternalId = providerItemInternalId(materialId);
            assertEquals(1L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM provider_mapping
                    WHERE provider = 'FOREVERDB' AND provider_item_id = ?
                    """, Long.class, outputId));
            assertEquals(outputInternalId, jdbcTemplate.queryForObject("""
                    SELECT output_item_id FROM profession_recipe
                    WHERE source_provider = 'FOREVERDB' AND provider_recipe_id = ?
                    """, Long.class, recipeId));
            assertEquals(materialInternalId, jdbcTemplate.queryForObject("""
                    SELECT material.item_id FROM recipe_material material
                    JOIN profession_recipe recipe ON recipe.id = material.recipe_id
                    WHERE recipe.source_provider = 'FOREVERDB'
                      AND recipe.provider_recipe_id = ?
                    """, Long.class, recipeId));
            assertEquals(Long.toString(canonicalItemId(materialId)),
                    jdbcTemplate.queryForObject("""
                            SELECT subject_key FROM profession_reference_source
                            WHERE provider = 'FOREVERDB' AND subject_type = 'gathering'
                              AND subject_key = ?
                            """, String.class, Long.toString(canonicalItemId(materialId))));
            assertNull(jdbcTemplate.queryForObject("""
                    SELECT source_observed_at FROM profession_recipe
                    WHERE source_provider = 'FOREVERDB' AND provider_recipe_id = ?
                    """, java.time.OffsetDateTime.class, recipeId));
            assertEquals(retrievedAt,
                    jdbcTemplate.queryForObject("""
                            SELECT retrieved_at FROM profession_recipe
                            WHERE source_provider = 'FOREVERDB' AND provider_recipe_id = ?
                            """, java.time.OffsetDateTime.class, recipeId).toInstant());
        } finally {
            cleanupForeverDbTestData(
                    prefix,
                    List.of(catalogExecutionId, professionExecutionId),
                    List.of(datasetKey));
        }
    }

    private void createRunningExecution(
            UUID id, SyncWorkflow workflow, String datasetKey, Instant now) {
        syncRepository.createExecution(new SyncRepository.Execution(
                id,
                workflow,
                datasetKey,
                SyncTriggerType.MANUAL,
                "FOREVERDB",
                id.toString(),
                SyncExecutionStatus.RUNNING,
                "PUBLISHING",
                null,
                null,
                now,
                now.plusSeconds(300),
                now.plusSeconds(1800),
                now,
                null,
                null,
                null,
                null,
                null,
                false,
                null,
                null,
                null,
                null));
    }

    private List<CatalogPublication.Item> foreverDbTestItems(
            String outputId, String materialId, List<ProviderSource> sources) {
        return List.of(
                new CatalogPublication.Item(
                        null, outputId, "Test Smelted Bar", null,
                        "FOREVER_VERIFIED", "ForeverDB.net", false, sources),
                new CatalogPublication.Item(
                        null, materialId, "Test Ore", null,
                        "FOREVER_VERIFIED", "ForeverDB.net", false, sources));
    }

    private CatalogPublication.Recipe foreverDbTestRecipe(
            String recipeId, String outputId, String materialId, List<ProviderSource> sources) {
        return new CatalogPublication.Recipe(
                recipeId,
                "Mining",
                "Test Smelting Recipe",
                "Smelting",
                null,
                20,
                25,
                35,
                45,
                55,
                outputId,
                1,
                1,
                List.of("TRAINERS"),
                "FOREVER_VERIFIED",
                "FOREVER_VERIFIED",
                "ForeverDB.net",
                sources,
                List.of(new CatalogPublication.RecipeMaterial(materialId, 2)));
    }

    private List<ProfessionReferencePublication.Entry> foreverDbTestReferences(
            String rankKey, String materialId, List<ProviderSource> sources) {
        return List.of(
                new ProfessionReferencePublication.Entry(
                        "Mining", "training", rankKey, "Test Rank",
                        1, 75, "FOREVER_VERIFIED", "ForeverDB.net", "", null, sources),
                new ProfessionReferencePublication.Entry(
                        "Mining", "gathering", materialId, "Test Ore",
                        5, null, "FOREVER_VERIFIED", "ForeverDB.net",
                        "activity:GATHERING", "ELIGIBLE", sources));
    }

    private List<ProviderSource> foreverDbTestSources() {
        return List.of(new ProviderSource(
                "foreverdb", "GPL-3.0", "ForeverDB", "https://foreverdb.net"));
    }

    private String testProviderPrefix() {
        long value = 1_000_000_000_000L
                + Math.floorMod(UUID.randomUUID().getMostSignificantBits(),
                        8_000_000_000_000L);
        return "9" + value;
    }

    private long providerItemInternalId(String providerItemId) {
        return jdbcTemplate.queryForObject("""
                SELECT item_id FROM provider_mapping
                WHERE provider = 'FOREVERDB' AND provider_item_id = ?
                """, Long.class, providerItemId);
    }

    private long canonicalItemId(String providerItemId) {
        return jdbcTemplate.queryForObject("""
                SELECT item.canonical_id
                FROM provider_mapping mapping
                JOIN catalog_item item ON item.id = mapping.item_id
                WHERE mapping.provider = 'FOREVERDB' AND mapping.provider_item_id = ?
                """, Long.class, providerItemId);
    }

    private void cleanupForeverDbTestData(
            String prefix, List<UUID> executionIds, List<String> datasetKeys) {
        jdbcTemplate.update("""
                DELETE FROM profession_reference_source reference
                WHERE reference.provider = 'FOREVERDB'
                  AND (reference.subject_key LIKE ?
                    OR EXISTS (
                        SELECT 1
                        FROM provider_mapping mapping
                        JOIN catalog_item item ON item.id = mapping.item_id
                        WHERE mapping.provider = 'FOREVERDB'
                          AND mapping.provider_item_id LIKE ?
                          AND reference.subject_type = 'gathering'
                          AND reference.subject_key = item.canonical_id::text
                    ))
                """, prefix + "%", prefix + "%");
        jdbcTemplate.update("""
                DELETE FROM profession_recipe
                WHERE source_provider = 'FOREVERDB' AND canonical_id LIKE ?
                """, "FDB-" + prefix + "%");
        List<Long> itemIds = jdbcTemplate.queryForList("""
                SELECT item_id FROM provider_mapping
                WHERE provider = 'FOREVERDB' AND provider_item_id LIKE ?
                """, Long.class, prefix + "%");
        jdbcTemplate.update("""
                DELETE FROM provider_mapping
                WHERE provider = 'FOREVERDB' AND provider_item_id LIKE ?
                """, prefix + "%");
        if (!itemIds.isEmpty()) {
            jdbcTemplate.update("DELETE FROM catalog_item WHERE id IN (" +
                    itemIds.stream().map(ignored -> "?")
                            .collect(java.util.stream.Collectors.joining(",")) + ")",
                    itemIds.toArray());
        }
        for (UUID executionId : executionIds) {
            jdbcTemplate.update("DELETE FROM sync_execution WHERE id = ?", executionId);
        }
        for (String datasetKey : datasetKeys) {
            jdbcTemplate.update("DELETE FROM sync_workflow WHERE dataset_key = ?", datasetKey);
        }
    }

    @Test
    void publishesMarketGenerationsAtomicallyAndPreservesLegacyObservations()
            throws IOException, InterruptedException {
        long canonicalId = 991234567L;
        long internalId = jdbcTemplate.queryForObject("""
                INSERT INTO catalog_item (canonical_id, name, verification_status, source_provider)
                VALUES (?, 'Synchronization Test Ore', 'UNVERIFIED', 'FOREVERDB')
                RETURNING id
                """, Long.class, canonicalId);
        MarketScope market = new MarketScope("US", "Normal", "Alliance");
        MarketIdentity identity = new MarketIdentity("US", "Normal", "Alliance");
        UUID initialExecution = UUID.randomUUID();
        UUID failedExecution = UUID.randomUUID();
        UUID emptyExecution = UUID.randomUUID();
        Instant observedAt = Instant.parse("2026-01-01T10:00:00Z");
        Instant retrievedAt = observedAt.plusSeconds(60);

        try {
            jdbcTemplate.update("INSERT INTO market_watchlist (item_id) VALUES (?)", internalId);
            jdbcTemplate.update("""
                    INSERT INTO market_snapshot (
                        item_id, region, ruleset, faction, observed_at, retrieved_at,
                        minimum_copper, median_copper, provenance
                    ) VALUES (?, 'US', 'Normal', 'Alliance', ?, ?, 9, 10, 'LEGACY_UNVERIFIED')
                    """, internalId,
                    java.sql.Timestamp.from(observedAt),
                    java.sql.Timestamp.from(retrievedAt));

            createRunningExecution(initialExecution, market.key(), Instant.now());
            List<NormalizedBatch.MarketListing> listings = List.of(
                    new NormalizedBatch.MarketListing(
                            canonicalId, "listing-1", 100, 4L, "SHORT", "test-source"),
                    new NormalizedBatch.MarketListing(
                            canonicalId, "listing-2", 300, null, "LONG", "test-source"));
            stageMarketBatch(initialExecution, market, observedAt, listings);
            NormalizedBatch.CurrentMarketBatch initialBatch = marketBatch(
                    identity, observedAt, retrievedAt, listings);
            syncPublication.publishCurrentMarket(
                    initialExecution, initialBatch, "initial-generation", Instant.now().plusSeconds(3600));

            HttpResponse<String> current = getMarket(canonicalId);
            assertEquals(200, current.statusCode());
            assertTrue(current.body().contains("\"sourceProvider\":\"FOREVERDB\""));
            assertTrue(current.body().contains("\"listingCount\":2"));
            assertTrue(current.body().contains("\"supply\":null"));
            assertTrue(current.body().contains("\"supplyComplete\":false"));
            assertTrue(current.body().contains("\"listingRecordsSupported\":true"));
            assertTrue(current.body().contains("\"observedAt\":\"2026-01-01T10:00:00Z\""));
            assertTrue(current.body().contains("\"retrievedAt\":\"2026-01-01T10:01:00Z\""));
            HttpResponse<String> currentWatchlist = getWatchlist();
            assertEquals(200, currentWatchlist.statusCode());
            assertTrue(currentWatchlist.body().contains("\"listingCount\":2"));
            assertTrue(currentWatchlist.body().contains("\"supply\":null"));
            assertTrue(currentWatchlist.body().contains("\"observedAt\":\"2026-01-01T10:00:00Z\""));
            HttpResponse<String> currentListings = getMarketListings(canonicalId);
            assertEquals(200, currentListings.statusCode());
            assertTrue(currentListings.body().contains("\"providerListingId\":\"listing-1\""));
            assertTrue(currentListings.body().contains("\"availableQuantity\":null"));
            assertTrue(currentListings.body().contains("\"unitPriceCopper\":100"));
            SyncRepository.Execution successful = syncRepository.execution(initialExecution).orElseThrow();
            assertEquals(SyncExecutionStatus.SUCCEEDED, successful.status());
            assertEquals(observedAt, successful.sourceObservedAt());
            assertEquals(retrievedAt, successful.retrievedAt());
            assertNotNull(successful.publishedAt());
            assertNotEquals(retrievedAt, successful.publishedAt());

            createExecution(failedExecution, market.key(), SyncExecutionStatus.INTERRUPTED, Instant.now());
            Instant failedObservedAt = observedAt.plusSeconds(120);
            List<NormalizedBatch.MarketListing> failedListings = List.of(
                    new NormalizedBatch.MarketListing(
                            canonicalId, "replacement", 50, 1L, null, "test-source"));
            stageMarketBatch(failedExecution, market, failedObservedAt, failedListings);
            NormalizedBatch.CurrentMarketBatch failedBatch = marketBatch(
                    identity,
                    failedObservedAt,
                    failedObservedAt.plusSeconds(60),
                    failedListings);
            assertThrows(IllegalStateException.class,
                    () -> syncPublication.publishCurrentMarket(
                    failedExecution,
                    failedBatch,
                    "failed-generation",
                    Instant.now().plusSeconds(3600)));
            assertTrue(getMarketListings(canonicalId).body().contains("\"providerListingId\":\"listing-1\""));
            assertTrue(getWatchlist().body().contains("\"listingCount\":2"));
            assertNull(syncRepository.execution(failedExecution).orElseThrow().publishedAt());

            createRunningExecution(emptyExecution, market.key(), Instant.now());
            Instant emptyObservedAt = observedAt.plusSeconds(240);
            NormalizedBatch.CurrentMarketBatch emptyBatch = marketBatch(
                    identity,
                    emptyObservedAt,
                    emptyObservedAt.plusSeconds(60),
                    List.of());
            syncPublication.publishCurrentMarket(
                    emptyExecution,
                    emptyBatch,
                    "empty-generation",
                    Instant.now().plusSeconds(3600));

            HttpResponse<String> emptySnapshot = getMarket(canonicalId);
            assertEquals(200, emptySnapshot.statusCode());
            assertTrue(emptySnapshot.body().contains("\"listingCount\":0"));
            assertTrue(emptySnapshot.body().contains("\"supply\":0"));
            assertTrue(emptySnapshot.body().contains("\"supplyComplete\":true"));
            assertEquals("[]", getMarketListings(canonicalId).body());
            HttpResponse<String> emptyWatchlist = getWatchlist();
            assertTrue(emptyWatchlist.body().contains("\"listingCount\":0"));
            assertTrue(emptyWatchlist.body().contains("\"supply\":0"));
            assertTrue(emptyWatchlist.body().contains("\"observedAt\":\"2026-01-01T10:04:00Z\""));
            assertEquals(1L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM market_snapshot
                    WHERE item_id = ? AND publication_id IS NULL
                    """, Long.class, internalId));
            assertEquals(1L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM market_publication WHERE market_key = ?
                    """, Long.class, market.key()));
        } finally {
            jdbcTemplate.update("DELETE FROM market_watchlist WHERE item_id = ?", internalId);
            jdbcTemplate.update("DELETE FROM market_current_publication WHERE market_key = ?", market.key());
            jdbcTemplate.update("DELETE FROM market_snapshot WHERE item_id = ?", internalId);
            jdbcTemplate.update("DELETE FROM market_publication WHERE execution_id IN (?, ?, ?)",
                    initialExecution, failedExecution, emptyExecution);
            jdbcTemplate.update("DELETE FROM sync_execution WHERE id IN (?, ?, ?)",
                    initialExecution, failedExecution, emptyExecution);
            jdbcTemplate.update("""
                    DELETE FROM sync_workflow
                    WHERE workflow = 'current-market' AND dataset_key = ?
                      AND content_fingerprint IN ('initial-generation', 'empty-generation')
                    """, market.key());
            jdbcTemplate.update("DELETE FROM catalog_item WHERE id = ?", internalId);
        }
    }

    @Test
    void publishesPartialTkCoverageAndRepublishesMappingChangesWithoutAcceptingSourceConflicts()
            throws IOException, InterruptedException {
        long first = 991234575L;
        long second = 991234576L;
        long firstInternal = jdbcTemplate.queryForObject("""
                INSERT INTO catalog_item (canonical_id, name, verification_status, source_provider)
                VALUES (?, 'Partial One', 'UNVERIFIED', 'FOREVERDB') RETURNING id
                """, Long.class, first);
        long secondInternal = jdbcTemplate.queryForObject("""
                INSERT INTO catalog_item (canonical_id, name, verification_status, source_provider)
                VALUES (?, 'Partial Two', 'UNVERIFIED', 'FOREVERDB') RETURNING id
                """, Long.class, second);
        MarketScope market = new MarketScope("US", "Normal", "Alliance");
        MarketIdentity identity = new MarketIdentity("US", "Normal", "Alliance");
        Instant observed = Instant.parse("2026-01-01T10:00:00Z");
        UUID initial = UUID.randomUUID();
        UUID mapped = UUID.randomUUID();
        UUID conflicting = UUID.randomUUID();
        var firstAggregate = new NormalizedBatch.MarketAggregate(first, 10L, null, 12L, null,
                2L, 3L, true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK");
        var secondAggregate = new NormalizedBatch.MarketAggregate(second, 20L, null, 22L, null,
                1L, 2L, true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK");
        try {
            createRunningExecution(initial, market.key(), Instant.now());
            jdbcTemplate.update("UPDATE sync_execution SET provider = 'TK' WHERE id = ?", initial);
            jdbcTemplate.update("""
                    INSERT INTO tk_identity_coverage (execution_id, total_items, resolved_items)
                    VALUES (?, 2, 1)
                    """, initial);
            jdbcTemplate.update("""
                    INSERT INTO tk_identity_diagnostic (execution_id, provider_item_id, status)
                    VALUES (?, 11, 'UNMATCHED')
                    """, initial);
            marketPublication.stageAggregates(initial, market, observed, List.of(
                    new MarketCurrentPublicationPort.ItemAggregate(first, 10L, null, 12L, null,
                            2L, 3L, true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK")));
            var partial = new NormalizedBatch.CurrentMarketBatch("TK", "Auction House TK",
                    observed, observed.plusSeconds(60), true, false, identity, false, false,
                    List.of(), List.of(firstAggregate), new NormalizedBatch.MarketMappingCoverage(
                            2, 1, "source-a", List.of(new NormalizedBatch.ProviderIdentity(10, first))));
            syncPublication.publishCurrentMarket(initial, partial, "mapped-one", Instant.now());
            assertEquals(404, getMarket(second).statusCode());
            assertTrue(marketPublication.currentTkIdentityAvailable(first, market));
            assertFalse(marketPublication.currentTkIdentityAvailable(second, market));
            String coverage = httpClient.send(HttpRequest.newBuilder(URI.create(
                    "http://127.0.0.1:" + serverPort + "/api/v1/markets/coverage"))
                    .GET().build(), HttpResponse.BodyHandlers.ofString()).body();
            assertTrue(coverage.contains("\"sourceComplete\":true"));
            assertTrue(coverage.contains("\"mappingComplete\":false"));
            assertTrue(coverage.contains("\"unresolvedItems\":1"));
            UUID oldPublication = marketPublication.currentPublication(market).orElseThrow().publicationId();
            Instant expired = Instant.now().minusSeconds(31L * 86400);
            jdbcTemplate.update("UPDATE sync_execution SET completed_at = ? WHERE id = ?",
                    java.sql.Timestamp.from(expired), initial);
            long expiredAttempt = jdbcTemplate.queryForObject("""
                    INSERT INTO sync_attempt (workflow, started_at, completed_at, status, execution_id)
                    VALUES ('current-market', ?, ?, 'SUCCEEDED', ?)
                    RETURNING id
                    """, Long.class, java.sql.Timestamp.from(expired), java.sql.Timestamp.from(expired), initial);
            new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                    syncRepository.deleteExpiredLogs(Instant.now().minusSeconds(30L * 86400)));
            assertEquals(0L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM sync_execution WHERE id = ?", Long.class, initial));
            assertEquals(0L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM sync_attempt WHERE id = ?", Long.class, expiredAttempt));
            assertEquals(1, identityDiagnostics.coverage(initial).unresolvedItems());
            assertEquals(11, identityDiagnostics.forExecution(initial, 10, 0).get(0).providerItemId());
            assertTrue(marketPublication.currentTkIdentityAvailable(first, market));
            assertEquals(oldPublication, marketPublication.currentPublication(market).orElseThrow().publicationId());

            createRunningExecution(mapped, market.key(), Instant.now());
            jdbcTemplate.update("UPDATE sync_execution SET provider = 'TK' WHERE id = ?", mapped);
            marketPublication.stageAggregates(mapped, market, observed, List.of(
                    new MarketCurrentPublicationPort.ItemAggregate(first, 10L, null, 12L, null,
                            2L, 3L, true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK"),
                    new MarketCurrentPublicationPort.ItemAggregate(second, 20L, null, 22L, null,
                            1L, 2L, true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK")));
            var complete = new NormalizedBatch.CurrentMarketBatch("TK", "Auction House TK",
                    observed, observed.plusSeconds(60), true, false, identity, false, false,
                    List.of(), List.of(firstAggregate, secondAggregate),
                    new NormalizedBatch.MarketMappingCoverage(2, 2, "source-a",
                            List.of(new NormalizedBatch.ProviderIdentity(11, second))));
            syncPublication.publishCurrentMarket(mapped, complete, "mapped-two", Instant.now());
            UUID current = marketPublication.currentPublication(market).orElseThrow().publicationId();
            assertNotEquals(oldPublication, current);
            assertTrue(marketPublication.currentTkIdentityAvailable(second, market));
            assertTrue(getMarket(second).body().contains("\"quantityWeightedMedianCopper\":22"));

            createRunningExecution(conflicting, market.key(), Instant.now());
            jdbcTemplate.update("UPDATE sync_execution SET provider = 'TK' WHERE id = ?", conflicting);
            marketPublication.stageAggregates(conflicting, market, observed, List.of(
                    new MarketCurrentPublicationPort.ItemAggregate(first, 1L, null, 1L, null,
                            1L, 1L, true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK")));
            var changedSource = new NormalizedBatch.CurrentMarketBatch("TK", "Auction House TK",
                    observed, observed.plusSeconds(60), true, false, identity, false, false,
                    List.of(), List.of(firstAggregate),
                    new NormalizedBatch.MarketMappingCoverage(2, 1, "source-b", List.of()));
            assertThrows(com.wowcompanion.market.application.MarketPublicationException.class,
                    () -> syncPublication.publishCurrentMarket(conflicting, changedSource,
                            "changed-source", Instant.now()));
            assertEquals(current, marketPublication.currentPublication(market).orElseThrow().publicationId());
            assertTrue(getMarket(second).body().contains("\"quantityWeightedMedianCopper\":22"));
        } finally {
            jdbcTemplate.update("DELETE FROM market_current_publication WHERE market_key = ?", market.key());
            jdbcTemplate.update("DELETE FROM market_snapshot_stage WHERE execution_id IN (?, ?, ?)",
                    initial, mapped, conflicting);
            jdbcTemplate.update("DELETE FROM market_snapshot WHERE item_id IN (?, ?)", firstInternal, secondInternal);
            jdbcTemplate.update("DELETE FROM market_publication WHERE execution_id IN (?, ?, ?)",
                    initial, mapped, conflicting);
            jdbcTemplate.update("DELETE FROM sync_execution WHERE id IN (?, ?, ?)", initial, mapped, conflicting);
            jdbcTemplate.update("DELETE FROM sync_workflow WHERE workflow = 'current-market' AND dataset_key = ?",
                    market.key());
            jdbcTemplate.update("DELETE FROM provider_mapping WHERE item_id IN (?, ?)", firstInternal, secondInternal);
            jdbcTemplate.update("DELETE FROM catalog_item WHERE id IN (?, ?)", firstInternal, secondInternal);
        }
    }

    @Test
    void publishesTkAggregatesAtomicallyWithoutInventingListingsOrMaximum()
            throws IOException, InterruptedException {
        long canonical = 991234574L;
        long internal = jdbcTemplate.queryForObject("""
                INSERT INTO catalog_item (canonical_id, name, verification_status, source_provider)
                VALUES (?, 'TK Test Ore', 'UNVERIFIED', 'FOREVERDB') RETURNING id
                """, Long.class, canonical);
        MarketScope market = new MarketScope("US", "Normal", "Alliance");
        MarketIdentity identity = new MarketIdentity("US", "Normal", "Alliance");
        UUID execution = UUID.randomUUID();
        UUID failed = UUID.randomUUID();
        Instant observed = Instant.parse("2026-01-01T10:00:00Z");
        var aggregate = new NormalizedBatch.MarketAggregate(canonical, 10L, null, 12L, null,
                2L, 3L, true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK");
        try {
            createRunningExecution(execution, market.key(), Instant.now());
            marketPublication.stageAggregates(execution, market, observed, List.of(
                    new MarketCurrentPublicationPort.ItemAggregate(canonical, 10L, null, 12L, null,
                            2L, 3L, true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK")));
            var batch = new NormalizedBatch.CurrentMarketBatch("TK", "Auction House TK",
                    observed, observed.plusSeconds(60), true, false, identity,
                    false, false, List.of(), List.of(aggregate));
            syncPublication.publishCurrentMarket(execution, batch, "tk-test",
                    Instant.now().plusSeconds(3600));
            String snapshot = getMarket(canonical).body();
            assertTrue(snapshot.contains("\"quantityWeightedMedianCopper\":12"));
            assertTrue(snapshot.contains("\"maximumCopper\":null"));
            assertTrue(snapshot.contains("\"listingRecordsSupported\":false"));
            assertEquals("[]", getMarketListings(canonical).body());
            createExecution(failed, market.key(), SyncExecutionStatus.INTERRUPTED, Instant.now());
            marketPublication.stageAggregates(failed, market, observed.plusSeconds(120), List.of(
                    new MarketCurrentPublicationPort.ItemAggregate(canonical, 1L, null, 1L, null,
                            1L, 1L, true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK")));
            var replacement = new NormalizedBatch.CurrentMarketBatch("TK", "Auction House TK",
                    observed.plusSeconds(120), observed.plusSeconds(180), true, false, identity,
                    false, false, List.of(), List.of(aggregate));
            assertThrows(IllegalStateException.class, () -> syncPublication.publishCurrentMarket(
                    failed, replacement, "tk-failed", Instant.now().plusSeconds(3600)));
            assertTrue(getMarket(canonical).body().contains("\"quantityWeightedMedianCopper\":12"));
        } finally {
            jdbcTemplate.update("DELETE FROM market_current_publication WHERE market_key = ?", market.key());
            jdbcTemplate.update("DELETE FROM market_snapshot_stage WHERE execution_id IN (?, ?)", execution, failed);
            jdbcTemplate.update("DELETE FROM market_snapshot WHERE item_id = ?", internal);
            jdbcTemplate.update("DELETE FROM market_publication WHERE execution_id IN (?, ?)", execution, failed);
            jdbcTemplate.update("DELETE FROM sync_execution WHERE id IN (?, ?)", execution, failed);
            jdbcTemplate.update("DELETE FROM sync_workflow WHERE workflow = 'current-market' AND dataset_key = ?",
                    market.key());
            jdbcTemplate.update("DELETE FROM catalog_item WHERE id = ?", internal);
        }
    }

    @Test
    void persistsTrackedTkSnapshotHistoryForChangedAndUnchangedPublicationsAtomically() {
        long trackedCanonicalId = 991234578L;
        long untrackedCanonicalId = 991234579L;
        long backfilledCanonicalId = 991234580L;
        long trackedInternalId = jdbcTemplate.queryForObject("""
                INSERT INTO catalog_item (canonical_id, name, verification_status)
                VALUES (?, 'Tracked Continuity Ore', 'UNVERIFIED') RETURNING id
                """, Long.class, trackedCanonicalId);
        long untrackedInternalId = jdbcTemplate.queryForObject("""
                INSERT INTO catalog_item (canonical_id, name, verification_status)
                VALUES (?, 'Untracked Continuity Ore', 'UNVERIFIED') RETURNING id
                """, Long.class, untrackedCanonicalId);
        long backfilledInternalId = jdbcTemplate.queryForObject("""
                INSERT INTO catalog_item (canonical_id, name, verification_status)
                VALUES (?, 'Backfilled Continuity Ore', 'UNVERIFIED') RETURNING id
                """, Long.class, backfilledCanonicalId);
        MarketScope market = new MarketScope("US", "Normal", "Alliance");
        MarketIdentity identity = new MarketIdentity("US", "Normal", "Alliance");
        UUID initialExecution = UUID.randomUUID();
        UUID unchangedExecution = UUID.randomUUID();
        UUID conflictingExecution = UUID.randomUUID();
        Instant observed = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(7200);
        Instant unchangedObserved = observed.plusSeconds(3600);
        Instant conflictingObserved = observed.plusSeconds(5400);
        try {
            jdbcTemplate.update("INSERT INTO market_watchlist (item_id) VALUES (?)", trackedInternalId);
            jdbcTemplate.update("INSERT INTO market_watchlist (item_id) VALUES (?)", backfilledInternalId);
            historyPublication.publish(new MarketHistoryPublication.Batch(
                    market, "TK", observed.plusSeconds(15), List.of(
                            new MarketHistoryPublication.Observation(
                                    backfilledCanonicalId, observed, 77L, 78L, 79L,
                                    null, 1L, 1L, true, "TK_UNIT_WEIGHTED_MEDIAN", "Backfill")),
                    observed.minus(30, ChronoUnit.DAYS)));
            createRunningExecution(initialExecution, market.key(), Instant.now());
            jdbcTemplate.update("UPDATE sync_execution SET provider = 'TK' WHERE id = ?", initialExecution);
            marketPublication.stageAggregates(initialExecution, market, observed, List.of(
                    new MarketCurrentPublicationPort.ItemAggregate(
                            trackedCanonicalId, 10L, 11L, 12L, null, 2L, 3L,
                            true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK"),
                    new MarketCurrentPublicationPort.ItemAggregate(
                            untrackedCanonicalId, 20L, 21L, 22L, null, 1L, 2L,
                            true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK"),
                    new MarketCurrentPublicationPort.ItemAggregate(
                            backfilledCanonicalId, 30L, 31L, 32L, null, 2L, 3L,
                            true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK")));
            var initialBatch = new NormalizedBatch.CurrentMarketBatch(
                    "TK", "Auction House TK", observed, observed.plusSeconds(30), true, false,
                    identity, false, false, List.of(), List.of(),
                    new NormalizedBatch.MarketMappingCoverage(3, 3, "continuity", List.of()));
            syncPublication.publishCurrentMarket(initialExecution, initialBatch,
                    "continuity-v1", Instant.now().plusSeconds(3600));
            assertNull(syncRepository.workflowState(
                    SyncWorkflow.CURRENT_MARKET, market.key()).orElseThrow().failureCode());

            var firstHistory = jdbcTemplate.queryForMap("""
                    SELECT observed_at, minimum_copper, median_copper,
                           quantity_weighted_median_copper, source_provider
                    FROM market_history WHERE item_id = ? AND region = ? AND ruleset = ?
                      AND faction = ? AND source_provider = 'TK'
                    """, trackedInternalId, market.region(), market.ruleset(), market.faction());
            assertEquals(observed, ((java.sql.Timestamp) firstHistory.get("observed_at")).toInstant());
            assertEquals(10L, firstHistory.get("minimum_copper"));
            assertEquals(11L, firstHistory.get("median_copper"));
            assertEquals(12L, firstHistory.get("quantity_weighted_median_copper"));
            assertEquals("TK", firstHistory.get("source_provider"));
            assertEquals(0L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_history WHERE item_id = ?",
                    Long.class, untrackedInternalId));
            assertEquals(77L, jdbcTemplate.queryForObject("""
                    SELECT minimum_copper FROM market_history
                    WHERE item_id = ? AND region = ? AND ruleset = ? AND faction = ?
                      AND observed_at = ? AND source_provider = 'TK'
                    """, Long.class, backfilledInternalId, market.region(), market.ruleset(),
                    market.faction(), java.sql.Timestamp.from(observed)));

            createRunningExecution(unchangedExecution, market.key(), Instant.now());
            jdbcTemplate.update("UPDATE sync_execution SET provider = 'TK' WHERE id = ?", unchangedExecution);
            marketPublication.stageAggregates(unchangedExecution, market, unchangedObserved, List.of(
                    new MarketCurrentPublicationPort.ItemAggregate(
                            trackedCanonicalId, 10L, 11L, 12L, null, 2L, 3L,
                            true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK"),
                    new MarketCurrentPublicationPort.ItemAggregate(
                            untrackedCanonicalId, 20L, 21L, 22L, null, 1L, 2L,
                            true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK"),
                    new MarketCurrentPublicationPort.ItemAggregate(
                            backfilledCanonicalId, 30L, 31L, 32L, null, 2L, 3L,
                            true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK")));
            var unchangedBatch = new NormalizedBatch.CurrentMarketBatch(
                    "TK", "Auction House TK", unchangedObserved, unchangedObserved.plusSeconds(30),
                    true, false, identity, false, false, List.of(), List.of(),
                    new NormalizedBatch.MarketMappingCoverage(3, 3, "continuity", List.of()));
            syncPublication.publishCurrentMarket(unchangedExecution, unchangedBatch,
                    "continuity-v1", Instant.now().plusSeconds(7200));

            assertEquals(2L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM market_history
                    WHERE item_id = ? AND region = ? AND ruleset = ? AND faction = ?
                      AND source_provider = 'TK'
                    """, Long.class, trackedInternalId, market.region(), market.ruleset(), market.faction()));
            assertEquals(unchangedObserved, jdbcTemplate.queryForObject("""
                    SELECT observed_at FROM market_history
                    WHERE item_id = ? AND region = ? AND ruleset = ? AND faction = ?
                      AND source_provider = 'TK' ORDER BY observed_at DESC LIMIT 1
                    """, java.sql.Timestamp.class, trackedInternalId, market.region(),
                    market.ruleset(), market.faction()).toInstant());
            assertEquals(2, marketSnapshotRead.historyForAnalytics(
                    Set.of(trackedCanonicalId), market, observed.minusSeconds(60),
                    unchangedObserved.plusSeconds(60)).size());
            assertEquals(77L, jdbcTemplate.queryForObject("""
                    SELECT minimum_copper FROM market_history
                    WHERE item_id = ? AND region = ? AND ruleset = ? AND faction = ?
                      AND observed_at = ? AND source_provider = 'TK'
                    """, Long.class, backfilledInternalId, market.region(), market.ruleset(),
                    market.faction(), java.sql.Timestamp.from(observed)));

            historyPublication.publish(new MarketHistoryPublication.Batch(
                    market, "OTHER", conflictingObserved.plusSeconds(30), List.of(
                            new MarketHistoryPublication.Observation(
                                    trackedCanonicalId, conflictingObserved, 5L, null, 6L,
                                    null, 1L, 1L, true, "OTHER_MEDIAN", "test")),
                    conflictingObserved.minus(30, ChronoUnit.DAYS)));
            createRunningExecution(conflictingExecution, market.key(), Instant.now());
            jdbcTemplate.update("UPDATE sync_execution SET provider = 'TK' WHERE id = ?", conflictingExecution);
            marketPublication.stageAggregates(conflictingExecution, market, conflictingObserved, List.of(
                    new MarketCurrentPublicationPort.ItemAggregate(
                            trackedCanonicalId, 30L, 31L, 32L, null, 2L, 3L,
                            true, true, "TK_UNIT_WEIGHTED_MEDIAN", "Auction House TK")));
            var conflictingBatch = new NormalizedBatch.CurrentMarketBatch(
                    "TK", "Auction House TK", conflictingObserved, conflictingObserved.plusSeconds(30),
                    true, false, identity, false, false, List.of(), List.of(),
                    new NormalizedBatch.MarketMappingCoverage(1, 1, "continuity", List.of()));
            assertThrows(ConflictingHistoryObservationException.class, () ->
                    syncPublication.publishCurrentMarket(conflictingExecution, conflictingBatch,
                            "continuity-v2", Instant.now().plusSeconds(10800)));
            assertEquals(unchangedObserved, marketPublication.currentPublication(market)
                    .orElseThrow().observedAt());
            assertEquals(2L, jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM market_history
                    WHERE item_id = ? AND source_provider = 'TK'
                    """, Long.class, trackedInternalId));
        } finally {
            jdbcTemplate.update("DELETE FROM market_watchlist WHERE item_id = ?", trackedInternalId);
            jdbcTemplate.update("DELETE FROM market_watchlist WHERE item_id = ?", backfilledInternalId);
            jdbcTemplate.update("DELETE FROM market_history WHERE item_id IN (?, ?)",
                    trackedInternalId, untrackedInternalId);
            jdbcTemplate.update("DELETE FROM market_history WHERE item_id = ?", backfilledInternalId);
            jdbcTemplate.update("DELETE FROM market_current_publication WHERE market_key = ?", market.key());
            jdbcTemplate.update("DELETE FROM market_snapshot_stage WHERE execution_id IN (?, ?, ?)",
                    initialExecution, unchangedExecution, conflictingExecution);
            jdbcTemplate.update("DELETE FROM market_snapshot WHERE item_id IN (?, ?, ?)",
                    trackedInternalId, untrackedInternalId, backfilledInternalId);
            jdbcTemplate.update("DELETE FROM market_publication WHERE execution_id IN (?, ?, ?)",
                    initialExecution, unchangedExecution, conflictingExecution);
            jdbcTemplate.update("DELETE FROM sync_execution WHERE id IN (?, ?, ?)",
                    initialExecution, unchangedExecution, conflictingExecution);
            jdbcTemplate.update("DELETE FROM sync_workflow WHERE workflow = 'current-market' AND dataset_key = ?",
                    market.key());
            jdbcTemplate.update("DELETE FROM catalog_item WHERE id IN (?, ?, ?)",
                    trackedInternalId, untrackedInternalId, backfilledInternalId);
        }
    }

    @Test
    void advancesVerifiedUnchangedMarketObservationWithoutRepublishingOrLosingScopeConsistency()
            throws IOException, InterruptedException {
        long canonicalId = 991234568L;
        long internalId = jdbcTemplate.queryForObject("""
                INSERT INTO catalog_item (canonical_id, name, verification_status)
                VALUES (?, 'Unchanged Synchronization Ore', 'UNVERIFIED')
                RETURNING id
                """, Long.class, canonicalId);
        MarketScope market = new MarketScope("US", "Normal", "Alliance");
        MarketIdentity identity = new MarketIdentity("US", "Normal", "Alliance");
        UUID initialExecution = UUID.randomUUID();
        UUID newerExecution = UUID.randomUUID();
        UUID cachedExecution = UUID.randomUUID();
        Instant observedAt = Instant.parse("2026-01-02T10:00:00Z");
        Instant retrievedAt = observedAt.plusSeconds(60);
        Instant newerObservedAt = observedAt.plusSeconds(120);
        Instant newerRetrievedAt = newerObservedAt.plusSeconds(30);
        Instant cachedRetrievedAt = newerRetrievedAt.plusSeconds(60);
        List<NormalizedBatch.MarketListing> listings = List.of(
                new NormalizedBatch.MarketListing(
                        canonicalId, "unchanged-listing", 225, 7L, "SHORT", "test-source"));
        String fingerprint = "unchanged-market-content";

        try {
            jdbcTemplate.update("INSERT INTO market_watchlist (item_id) VALUES (?)", internalId);
            createRunningExecution(initialExecution, market.key(), Instant.now());
            stageMarketBatch(initialExecution, market, observedAt, listings);
            syncPublication.publishCurrentMarket(
                    initialExecution,
                    marketBatch(identity, observedAt, retrievedAt, listings),
                    fingerprint,
                    Instant.now().plusSeconds(3600));
            MarketCurrentPublicationPort.CurrentPublicationMetadata initialPublication =
                    marketPublication.currentPublication(market).orElseThrow();
            long originalListingId = jdbcTemplate.queryForObject("""
                    SELECT id FROM market_listing WHERE publication_id = ?
                    """, Long.class, initialPublication.publicationId());

            createRunningExecution(newerExecution, market.key(), Instant.now());
            syncPublication.publishCurrentMarket(
                    newerExecution,
                    marketBatch(identity, newerObservedAt, newerRetrievedAt, listings),
                    fingerprint,
                    Instant.now().plusSeconds(7200));

            SyncRepository.Execution unchanged = syncRepository.execution(newerExecution).orElseThrow();
            MarketCurrentPublicationPort.CurrentPublicationMetadata newerPublication =
                    marketPublication.currentPublication(market).orElseThrow();
            assertEquals(SyncExecutionStatus.UNCHANGED, unchanged.status());
            assertEquals(newerObservedAt, unchanged.sourceObservedAt());
            assertEquals(newerRetrievedAt, unchanged.retrievedAt());
            assertNull(unchanged.publishedAt());
            assertEquals(newerObservedAt, newerPublication.observedAt());
            assertEquals(newerRetrievedAt, newerPublication.retrievedAt());
            assertEquals(initialPublication.publicationId(), newerPublication.publicationId());
            assertEquals(initialPublication.publishedAt(), newerPublication.publishedAt());
            assertEquals(originalListingId, jdbcTemplate.queryForObject(
                    "SELECT id FROM market_listing WHERE publication_id = ?",
                    Long.class, newerPublication.publicationId()));
            SyncRepository.WorkflowState workflow =
                    syncRepository.workflowState(SyncWorkflow.CURRENT_MARKET, market.key()).orElseThrow();
            assertEquals(newerObservedAt, workflow.observedAt());
            assertEquals(newerRetrievedAt, workflow.retrievedAt());
            assertEquals(unchanged.startedAt(), workflow.lastAttemptAt());
            assertEquals(unchanged.completedAt(), workflow.lastSuccessAt());
            assertNotNull(workflow.lastSuccessAt());
            assertTrue(workflow.nextEligibleAt().isAfter(Instant.now()));

            HttpResponse<String> detail = getMarket(canonicalId);
            HttpResponse<String> watchlist = getWatchlist();
            HttpResponse<String> currentListings = getMarketListings(canonicalId);
            assertTrue(detail.body().contains("\"observedAt\":\"2026-01-02T10:02:00Z\""));
            assertTrue(detail.body().contains("\"retrievedAt\":\"2026-01-02T10:02:30Z\""));
            assertTrue(watchlist.body().contains("\"observedAt\":\"2026-01-02T10:02:00Z\""));
            assertTrue(currentListings.body().contains("\"observedAt\":\"2026-01-02T10:02:00Z\""));
            assertTrue(detail.body().contains(
                    "\"publishedAt\":\"" + initialPublication.publishedAt().toString() + "\""));

            createRunningExecution(cachedExecution, market.key(), Instant.now());
            NormalizedBatch.CurrentMarketBatch cachedBatch = new NormalizedBatch.CurrentMarketBatch(
                    "test-provider",
                    "test-source",
                    newerObservedAt,
                    cachedRetrievedAt,
                    true,
                    true,
                    identity,
                    true,
                    false,
                    listings,
                    MarketDataAggregator.aggregate(listings, true, false, "test-source"));
            syncPublication.publishCurrentMarket(
                    cachedExecution,
                    cachedBatch,
                    fingerprint,
                    Instant.now().plusSeconds(10800));
            MarketCurrentPublicationPort.CurrentPublicationMetadata cachedPublication =
                    marketPublication.currentPublication(market).orElseThrow();
            assertEquals(newerObservedAt, cachedPublication.observedAt());
            assertEquals(cachedRetrievedAt, cachedPublication.retrievedAt());
            assertEquals(initialPublication.publishedAt(), cachedPublication.publishedAt());
            assertTrue(syncRepository.workflowState(
                    SyncWorkflow.CURRENT_MARKET, market.key()).orElseThrow().cached());

            com.wowcompanion.market.application.MarketPublicationException outOfOrder =
                    assertThrows(com.wowcompanion.market.application.MarketPublicationException.class,
                            () -> marketPublication.publish(new MarketCurrentPublicationPort.CurrentBatch(
                            UUID.randomUUID(),
                            market,
                            "test-provider",
                            "test-source",
                            observedAt,
                            Instant.now().plusSeconds(500),
                            fingerprint,
                            true,
                            true,
                            true)));
            assertTrue(outOfOrder.isOutOfOrder());
            MarketCurrentPublicationPort.CurrentPublicationMetadata afterOlderObservation =
                    marketPublication.currentPublication(market).orElseThrow();
            assertEquals(newerObservedAt, afterOlderObservation.observedAt());
            assertEquals(cachedRetrievedAt, afterOlderObservation.retrievedAt());
            assertEquals(initialPublication.publishedAt(), afterOlderObservation.publishedAt());
        } finally {
            jdbcTemplate.update("DELETE FROM market_watchlist WHERE item_id = ?", internalId);
            jdbcTemplate.update("DELETE FROM market_current_publication WHERE market_key = ?", market.key());
            jdbcTemplate.update("DELETE FROM market_snapshot WHERE item_id = ?", internalId);
            jdbcTemplate.update("""
                    DELETE FROM market_publication
                    WHERE execution_id IN (?, ?, ?)
                       OR market_key = ?
                    """, initialExecution, newerExecution, cachedExecution, market.key());
            jdbcTemplate.update("DELETE FROM sync_execution WHERE id IN (?, ?, ?)",
                    initialExecution, newerExecution, cachedExecution);
            jdbcTemplate.update("""
                    DELETE FROM sync_workflow
                    WHERE workflow = 'current-market' AND dataset_key = ?
                    """, market.key());
            jdbcTemplate.update("DELETE FROM catalog_item WHERE id = ?", internalId);
        }
    }

    @Test
    void publishesLargeDeterministicMarketGenerationWithBoundedStaging()
            throws IOException, InterruptedException {
        int listingCount = 10000;
        int itemCount = 500;
        long firstCanonicalId = 900000000L;
        List<Long> canonicalIds = java.util.stream.LongStream.range(
                        firstCanonicalId, firstCanonicalId + itemCount)
                .boxed()
                .toList();
        MarketScope market = new MarketScope("US", "Normal", "Alliance");
        MarketIdentity identity = new MarketIdentity("US", "Normal", "Alliance");
        UUID executionId = UUID.randomUUID();
        Instant observedAt = Instant.now().minusSeconds(2);
        Instant retrievedAt = observedAt.plusSeconds(1);

        try {
            jdbcTemplate.batchUpdate("""
                    INSERT INTO catalog_item (canonical_id, name, verification_status)
                    VALUES (?, ?, 'UNVERIFIED')
                    """, canonicalIds, 500, (statement, canonicalId) -> {
                statement.setLong(1, canonicalId);
                statement.setString(2, "Deterministic Market Item " + canonicalId);
            });
            createRunningExecution(executionId, market.key(), Instant.now());
            List<NormalizedBatch.MarketListing> listings =
                    java.util.stream.IntStream.range(0, listingCount)
                            .mapToObj(index -> new NormalizedBatch.MarketListing(
                                    canonicalIds.get(index % itemCount),
                                    "large-listing-" + index,
                                    100L + index % 5000,
                                    1L + index % 8,
                                    null,
                                    "test-source"))
                            .toList();

            stageMarketBatch(executionId, market, observedAt, listings);
            assertEquals(listingCount + itemCount,
                    jdbcTemplate.queryForObject("""
                            SELECT (SELECT count(*) FROM market_listing_stage WHERE execution_id = ?)
                                 + (SELECT count(*) FROM market_snapshot_stage WHERE execution_id = ?)
                            """, Long.class, executionId, executionId));

            NormalizedBatch.CurrentMarketBatch batch = marketBatch(
                    identity, observedAt, retrievedAt, listings);
            syncPublication.publishCurrentMarket(
                    executionId, batch, "large-deterministic-generation", Instant.now().plusSeconds(3600));

            UUID publicationId = marketPublication.currentPublication(market).orElseThrow().publicationId();
            assertEquals(listingCount, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_listing WHERE publication_id = ?",
                    Long.class, publicationId));
            assertEquals(itemCount, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_snapshot WHERE publication_id = ?",
                    Long.class, publicationId));
            assertEquals(0L, jdbcTemplate.queryForObject("""
                    SELECT (SELECT count(*) FROM market_listing_stage WHERE execution_id = ?)
                         + (SELECT count(*) FROM market_snapshot_stage WHERE execution_id = ?)
                    """, Long.class, executionId, executionId));
            assertEquals(SyncExecutionStatus.SUCCEEDED,
                    syncRepository.execution(executionId).orElseThrow().status());
            assertEquals(200, getMarket(canonicalIds.get(0)).statusCode());
            assertEquals(200, getMarketListings(canonicalIds.get(0)).statusCode());
        } finally {
            jdbcTemplate.update("DELETE FROM market_current_publication WHERE market_key = ?", market.key());
            jdbcTemplate.update("""
                    DELETE FROM market_snapshot
                    WHERE publication_id IN (
                        SELECT id FROM market_publication WHERE execution_id = ?)
                    """, executionId);
            jdbcTemplate.update("""
                    DELETE FROM market_listing
                    WHERE publication_id IN (
                        SELECT id FROM market_publication WHERE execution_id = ?)
                    """, executionId);
            jdbcTemplate.update("DELETE FROM market_publication WHERE execution_id = ?", executionId);
            jdbcTemplate.update("DELETE FROM sync_execution WHERE id = ?", executionId);
            jdbcTemplate.update("""
                    DELETE FROM sync_workflow
                    WHERE workflow = 'current-market' AND dataset_key = ?
                    """, market.key());
            jdbcTemplate.update("DELETE FROM catalog_item WHERE canonical_id BETWEEN ? AND ?",
                    firstCanonicalId, firstCanonicalId + itemCount - 1);
        }
    }

    @Test
    void persistsQueueRetryAndInterruptedRunOutcomesAcrossRecoveryScans() {
        String datasetKey = "TEST|Normal|Recovery-" + UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID queuedId = UUID.randomUUID();
        UUID retryId = UUID.randomUUID();
        UUID expiredId = UUID.randomUUID();

        try {
            createExecution(queuedId, datasetKey, SyncExecutionStatus.QUEUED, now);
            syncRepository.recordDispatchRejected(queuedId);
            assertEquals(SyncExecutionStatus.QUEUED,
                    syncRepository.execution(queuedId).orElseThrow().status());
            assertTrue(syncRepository.queuedExecutions(now, 10).stream()
                    .anyMatch(execution -> execution.id().equals(queuedId)));
            assertTrue(syncRepository.markRunning(queuedId, now));
            syncRepository.startProviderAttempt(queuedId, 1, "test-provider", now);
            syncRepository.interruptRunning(now.plusSeconds(1));
            SyncRepository.Execution interrupted =
                    syncRepository.execution(queuedId).orElseThrow();
            assertEquals(SyncExecutionStatus.INTERRUPTED, interrupted.status());
            assertEquals("CLEANUP_PENDING", interrupted.phase());
            SyncRepository.ProviderAttempt interruptedAttempt =
                    syncRepository.providerAttempts(queuedId).getFirst();
            assertEquals("INTERRUPTED", interruptedAttempt.status());
            assertEquals(now.plusSeconds(1), interruptedAttempt.completedAt());
            assertEquals("WORKER_ABANDONED", interruptedAttempt.failureCode());
            assertTrue(syncRepository.pendingStagingCleanup(10).stream()
                    .anyMatch(execution -> execution.id().equals(queuedId)));
            assertTrue(syncRepository.completeStagingCleanup(queuedId));
            assertEquals("COMPLETE", syncRepository.execution(queuedId).orElseThrow().phase());
            assertTrue(syncRepository.activeExecution(
                    SyncWorkflow.CURRENT_MARKET, datasetKey).isEmpty());

            createExecution(retryId, datasetKey + "-retry", SyncExecutionStatus.QUEUED, now);
            assertTrue(syncRepository.markRunning(retryId, now));
            syncRepository.startProviderAttempt(
                    retryId, 1, "test-provider", now);
            Instant retryAt = now.plusSeconds(60);
            syncRepository.finishProviderAttempt(
                    retryId,
                    1,
                    now.plusSeconds(1),
                    "RATE_LIMITED",
                    retryAt,
                    null,
                    now.plusSeconds(1),
                    "HTTP_429",
                    "The provider rate limit prevented synchronization.");
            syncRepository.setRetryWait(
                    retryId,
                    now.plusSeconds(1),
                    retryAt,
                    "HTTP_429",
                    "The provider rate limit prevented synchronization.");
            assertEquals(SyncExecutionStatus.RETRY_WAIT,
                    syncRepository.execution(retryId).orElseThrow().status());
            assertNull(syncRepository.workflowState(
                    SyncWorkflow.CURRENT_MARKET, datasetKey + "-retry")
                    .orElseThrow().publishedAt());
            assertEquals("CLEANUP_PENDING",
                    syncRepository.execution(retryId).orElseThrow().phase());
            assertTrue(syncRepository.queuedExecutions(retryAt, 10).stream()
                    .noneMatch(execution -> execution.id().equals(retryId)));
            assertTrue(syncRepository.completeStagingCleanup(retryId));
            assertTrue(syncRepository.queuedExecutions(now.plusSeconds(30), 10).stream()
                    .noneMatch(execution -> execution.id().equals(retryId)));
            assertTrue(syncRepository.queuedExecutions(retryAt, 10).stream()
                    .anyMatch(execution -> execution.id().equals(retryId)));
            assertTrue(syncRepository.markRunning(retryId, retryAt));
            syncRepository.interruptRunning(retryAt.plusSeconds(1));
            assertEquals(SyncExecutionStatus.INTERRUPTED,
                    syncRepository.execution(retryId).orElseThrow().status());

            createExecution(
                    expiredId,
                    datasetKey + "-expired",
                    SyncExecutionStatus.QUEUED,
                    now.minusSeconds(1200));
            assertEquals(1, syncRepository.expireQueued(now));
            assertEquals(SyncExecutionStatus.QUEUE_EXPIRED,
                    syncRepository.execution(expiredId).orElseThrow().status());
        } finally {
            jdbcTemplate.update("DELETE FROM sync_attempt WHERE execution_id IN (?, ?, ?)",
                    queuedId, retryId, expiredId);
            jdbcTemplate.update("DELETE FROM sync_execution WHERE id IN (?, ?, ?)",
                    queuedId, retryId, expiredId);
            jdbcTemplate.update("""
                    DELETE FROM sync_workflow
                    WHERE workflow = 'current-market' AND dataset_key LIKE ?
                    """, datasetKey + "%");
        }
    }

    @Test
    void persistsProviderRetryAfterAsTheNextEligibleTime() {
        String datasetKey = "TEST|Normal|RetryAfter-" + UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant retryAfter = now.plusSeconds(2 * 3600);
        UUID successfulExecutionId = UUID.randomUUID();
        UUID deferredExecutionId = UUID.randomUUID();
        Instant observedAt = now.minusSeconds(60);
        Instant retrievedAt = now.minusSeconds(30);
        Instant publishedAt = now.minusSeconds(10);
        Instant lastSuccessAt = now.minusSeconds(5);
        try {
            createExecution(
                    successfulExecutionId, datasetKey, SyncExecutionStatus.QUEUED, now.minusSeconds(10));
            assertTrue(syncRepository.markRunning(successfulExecutionId, now.minusSeconds(10)));
            syncRepository.finishSuccess(
                    successfulExecutionId,
                    observedAt,
                    retrievedAt,
                    lastSuccessAt,
                    publishedAt,
                    "successful-fingerprint",
                    false,
                    now.plusSeconds(3600));

            createExecution(deferredExecutionId, datasetKey, SyncExecutionStatus.QUEUED, now);
            assertTrue(syncRepository.markRunning(deferredExecutionId, now));

            syncRepository.finishExecution(
                    deferredExecutionId,
                    SyncExecutionStatus.DEFERRED_RATE_LIMIT,
                    now.plusSeconds(1),
                    "TK_MARKET_POLL_LIMIT",
                    "The provider rate limit prevented synchronization.",
                    retryAfter);

            SyncRepository.WorkflowState state = syncRepository.workflowState(
                    SyncWorkflow.CURRENT_MARKET, datasetKey).orElseThrow();
            assertEquals("DEFERRED_RATE_LIMIT", state.status());
            assertEquals(lastSuccessAt, state.lastSuccessAt());
            assertEquals(observedAt, state.observedAt());
            assertEquals(retrievedAt, state.retrievedAt());
            assertEquals(publishedAt, state.publishedAt());
            assertEquals(retryAfter, state.nextEligibleAt());
        } finally {
            jdbcTemplate.update(
                    "DELETE FROM sync_execution WHERE id IN (?, ?)",
                    successfulExecutionId, deferredExecutionId);
            jdbcTemplate.update("""
                    DELETE FROM sync_workflow
                    WHERE workflow = 'current-market' AND dataset_key = ?
                    """, datasetKey);
        }
    }

    @Test
    void selectsBoundedHistoryRetentionCandidatesWithoutDeletingOrRemovingLatestRuns() {
        String datasetKey = "TEST|Normal|Retention-" + UUID.randomUUID();
        Instant now = Instant.now();
        UUID olderId = UUID.randomUUID();
        UUID latestId = UUID.randomUUID();
        UUID independentId = UUID.randomUUID();

        try {
            createExecution(olderId, datasetKey, SyncExecutionStatus.INTERRUPTED, now.minusSeconds(20));
            createExecution(latestId, datasetKey, SyncExecutionStatus.QUEUED, now.minusSeconds(10));
            createExecution(
                    independentId, datasetKey + "-other", SyncExecutionStatus.FAILED_PERMANENT, now);
            jdbcTemplate.update("UPDATE sync_execution SET retention_after = ? WHERE id IN (?, ?, ?)",
                    java.sql.Timestamp.from(now.minusSeconds(1)), olderId, latestId, independentId);

            List<UUID> candidates = syncRepository.retentionCandidates(now, 1);
            assertEquals(1, candidates.size());
            assertEquals(independentId, candidates.get(0));
            assertEquals(3L, jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM sync_execution WHERE id IN (?, ?, ?)",
                    Long.class, olderId, latestId, independentId));
        } finally {
            jdbcTemplate.update("DELETE FROM sync_execution WHERE id IN (?, ?, ?)",
                    olderId, latestId, independentId);
            jdbcTemplate.update("""
                    DELETE FROM sync_workflow
                    WHERE workflow = 'current-market' AND dataset_key LIKE ?
                    """, datasetKey + "%");
        }
    }

    @Sql(scripts = {"/fixtures/cleanup-synthetic-data.sql", "/fixtures/synthetic-data.sql"})
    @Sql(scripts = "/fixtures/cleanup-synthetic-data.sql",
            executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
    @Test
    void persistsCharacterInventoryAndReferenceCorrections() throws IOException, InterruptedException {
        String origin = allowedOrigin();
        CsrfCredentials csrf = getCsrfCredentials(origin);
        HttpRequest createRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/characters"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .POST(HttpRequest.BodyPublishers.ofString("""
                    {"name":"Fixture Character","professions":[
                      {"profession":"Mining","skillLevel":140,"rankCap":225},
                      {"profession":"Herbalism","skillLevel":141,"rankCap":225}
                    ]}
                    """))
                .build();
        HttpResponse<String> created = httpClient.send(createRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, created.statusCode());
        String idMarker = "\"id\":\"";
        int start = created.body().indexOf(idMarker);
        assertTrue(start >= 0);
        String characterId = created.body().substring(start + idMarker.length(),
                created.body().indexOf("\"", start + idMarker.length()));

        HttpRequest inventoryRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/characters/" + characterId + "/inventory/2770"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .PUT(HttpRequest.BodyPublishers.ofString("{\"quantity\":42}"))
                .build();
        HttpResponse<String> inventory = httpClient.send(inventoryRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, inventory.statusCode());
        assertTrue(inventory.body().contains("\"quantity\":42"));

        HttpRequest correctionRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/reference/corrections"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    {"subjectType":"recipe","subjectKey":"MINE_SMELT_COPPER",
                     "fieldName":"learnedSkill","correctedValue":"1",
                     "evidenceNote":"Synthetic persistence regression",
                     "verificationStatus":"UNVERIFIED"}
                    """))
                .build();
        HttpResponse<String> correction = httpClient.send(correctionRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, correction.statusCode());
        assertTrue(correction.body().contains("\"precedence\":\"MANUAL\""));
    }

    @Sql(scripts = {
            "/fixtures/cleanup-cp06-reference-data.sql",
            "/fixtures/cleanup-synthetic-data.sql",
            "/fixtures/synthetic-data.sql"
    })
    @Sql(scripts = "/fixtures/cleanup-cp06-reference-data.sql",
            executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
    @Test
    void appliesAndRemovesEffectiveCorrectionsAndPreservesOrphanedGatheringCorrections()
            throws IOException, InterruptedException {
        seedCp06ReferenceRecords();
        String origin = allowedOrigin();
        CsrfCredentials csrf = getCsrfCredentials(origin);

        HttpResponse<String> sourceRecipes = get("/api/v1/catalog/recipes?profession=Mining");
        assertEquals(200, sourceRecipes.statusCode());
        assertTrue(sourceRecipes.body().contains("\"name\":\"Source Recipe\""));
        assertTrue(sourceRecipes.body().contains("\"name\":\"A Source Recipe\""));
        assertTrue(sourceRecipes.body().contains("\"learnedSkill\":20"));
        assertTrue(sourceRecipes.body().contains("\"outputItemSourceProvider\":\"FOREVERDB\""));

        HttpRequest recipeCorrection = authorizedJsonRequest(
                "/api/v1/reference/corrections", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    {"subjectType":"recipe","subjectKey":"CP06_RECIPE","fieldName":"name",
                     "correctedValue":"Corrected Recipe","evidenceNote":"Observed in game",
                     "verificationStatus":"UNVERIFIED"}
                    """))
                .build();
        HttpResponse<String> savedRecipeCorrection = httpClient.send(
                recipeCorrection, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, savedRecipeCorrection.statusCode());
        long recipeCorrectionId = responseId(savedRecipeCorrection.body());

        HttpResponse<String> correctedRecipes = get("/api/v1/catalog/recipes?profession=Mining");
        assertTrue(correctedRecipes.body().contains("\"name\":\"Corrected Recipe\""));
        assertTrue(correctedRecipes.body().contains("\"sourceValue\":\"Source Recipe\""));
        assertTrue(correctedRecipes.body().contains("\"precedence\":\"MANUAL\""));
        assertTrue(correctedRecipes.body().indexOf("\"name\":\"A Source Recipe\"")
                < correctedRecipes.body().indexOf("\"name\":\"Corrected Recipe\""));

        HttpRequest confirmRecipe = authorizedJsonRequest(
                "/api/v1/reference/corrections/" + recipeCorrectionId + "/confirm", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        assertEquals(200, httpClient.send(
                confirmRecipe, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertTrue(get("/api/v1/reference/corrections").body()
                .contains("\"verificationStatus\":\"USER_CONFIRMED\""));

        HttpRequest confirmedStatusUpdate = authorizedJsonRequest(
                "/api/v1/reference/corrections/" + recipeCorrectionId, origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    {"correctedValue":"Rejected status","verificationStatus":"USER_CONFIRMED"}
                    """))
                .build();
        assertEquals(400, httpClient.send(
                confirmedStatusUpdate, HttpResponse.BodyHandlers.ofString()).statusCode());
        HttpRequest confirmedStatusResolution = authorizedJsonRequest(
                "/api/v1/reference/corrections/" + recipeCorrectionId + "/resolve", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    {"profession":"Mining","subjectType":"recipe","subjectKey":"CP06_RECIPE",
                     "fieldName":"name","correctedValue":"Rejected status",
                     "verificationStatus":"USER_CONFIRMED"}
                    """))
                .build();
        assertEquals(400, httpClient.send(
                confirmedStatusResolution, HttpResponse.BodyHandlers.ofString()).statusCode());

        HttpRequest updateRecipe = authorizedJsonRequest(
                "/api/v1/reference/corrections", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    {"subjectType":"recipe","subjectKey":"CP06_RECIPE","fieldName":"name",
                     "correctedValue":"Updated Recipe","evidenceNote":"Observed again",
                     "verificationStatus":"UNVERIFIED"}
                    """))
                .build();
        HttpResponse<String> updatedRecipe = httpClient.send(
                updateRecipe, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, updatedRecipe.statusCode());
        assertEquals(recipeCorrectionId, responseId(updatedRecipe.body()));
        assertTrue(updatedRecipe.body().contains("\"verificationStatus\":\"UNVERIFIED\""));

        HttpRequest removeRecipe = authorizedJsonRequest(
                "/api/v1/reference/corrections/" + recipeCorrectionId, origin, csrf)
                .DELETE()
                .build();
        assertEquals(200, httpClient.send(
                removeRecipe, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertTrue(get("/api/v1/catalog/recipes?profession=Mining").body()
                .contains("\"name\":\"Source Recipe\""));

        HttpRequest missingGatheringAssertion = authorizedJsonRequest(
                "/api/v1/reference/gathering-assertions", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    {"profession":"Mining","canonicalItemId":990000001,
                     "eligibilityStatus":"UNKNOWN","evidenceKind":"MANUAL_NOTE",
                     "evidenceNote":"Observed gathering item; eligibility unknown"}
                    """))
                .build();
        HttpResponse<String> missingAssertion = httpClient.send(
                missingGatheringAssertion, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, missingAssertion.statusCode());
        long missingAssertionId = responseId(missingAssertion.body());
        assertTrue(get("/api/v1/reference/professions?profession=Mining").body()
                .contains("\"eligibilityStatus\":\"UNKNOWN\""));
        HttpRequest confirmUnknownAssertion = authorizedJsonRequest(
                "/api/v1/reference/gathering-assertions/" + missingAssertionId + "/confirm",
                origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        assertEquals(200, httpClient.send(
                confirmUnknownAssertion, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertTrue(get("/api/v1/reference/professions?profession=Mining").body()
                .contains("\"eligibilityStatus\":\"UNKNOWN\""));
        HttpRequest removeUnknownAssertion = authorizedJsonRequest(
                "/api/v1/reference/gathering-assertions/" + missingAssertionId, origin, csrf)
                .DELETE()
                .build();
        assertEquals(200, httpClient.send(
                removeUnknownAssertion, HttpResponse.BodyHandlers.ofString()).statusCode());

        HttpRequest materialCorrection = authorizedJsonRequest(
                "/api/v1/reference/corrections", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    {"profession":"Mining","subjectType":"recipe_material",
                     "contextKey":"recipe:11:CP06_RECIPE","subjectKey":"990000002",
                     "fieldName":"quantity","correctedValue":"9",
                     "evidenceKind":"IN_GAME_OBSERVATION","evidenceNote":"Observed yield"}
                    """))
                .build();
        HttpResponse<String> savedMaterialCorrection = httpClient.send(
                materialCorrection, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, savedMaterialCorrection.statusCode());
        long materialCorrectionId = responseId(savedMaterialCorrection.body());
        HttpResponse<String> effectiveMaterials =
                get("/api/v1/catalog/recipes/CP06_RECIPE/materials");
        assertTrue(effectiveMaterials.body().contains("\"quantity\":9"));
        assertTrue(effectiveMaterials.body().contains("\"sourceValue\":3"));
        assertTrue(effectiveMaterials.body().contains("\"itemSourceProvider\":\"FOREVERDB\""));

        HttpRequest removeMaterial = authorizedJsonRequest(
                "/api/v1/reference/corrections/" + materialCorrectionId, origin, csrf)
                .DELETE()
                .build();
        assertEquals(200, httpClient.send(
                removeMaterial, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertTrue(get("/api/v1/catalog/recipes/CP06_RECIPE/materials").body()
                .contains("\"quantity\":3"));

        HttpRequest assertionForKnownSource = authorizedJsonRequest(
                "/api/v1/reference/gathering-assertions", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    {"profession":"Mining","canonicalItemId":990000002,
                     "eligibilityStatus":"UNKNOWN","evidenceKind":"MANUAL_NOTE",
                     "evidenceNote":"Eligibility not confirmed"}
                    """))
                .build();
        HttpResponse<String> savedAssertion = httpClient.send(
                assertionForKnownSource, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, savedAssertion.statusCode());
        assertTrue(savedAssertion.body().contains("\"itemSourceProvider\":\"FOREVERDB\""));
        assertTrue(get("/api/v1/reference/gathering-assertions?profession=Mining").body()
                .contains("\"itemSourceProvider\":\"FOREVERDB\""));
        long assertionId = responseId(savedAssertion.body());
        String knownSourceReference = get("/api/v1/reference/professions?profession=Mining").body();
        assertTrue(knownSourceReference.contains("\"itemSourceProvider\":\"FOREVERDB\""));
        assertTrue(knownSourceReference.contains("\"sourceDisplayNameFromCatalog\":true"));
        assertTrue(knownSourceReference.contains("\"eligibilityStatus\":\"ELIGIBLE\""));
        assertTrue(knownSourceReference.contains("\"minimumSkill\":15"));

        HttpRequest confirmAssertion = authorizedJsonRequest(
                "/api/v1/reference/gathering-assertions/" + assertionId + "/confirm", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        assertEquals(200, httpClient.send(
                confirmAssertion, HttpResponse.BodyHandlers.ofString()).statusCode());
        String confirmedSourceReference =
                get("/api/v1/reference/professions?profession=Mining").body();
        assertTrue(confirmedSourceReference.contains("\"eligibilityStatus\":\"ELIGIBLE\""));
        assertTrue(confirmedSourceReference.contains("\"minimumSkill\":15"));

        HttpRequest removeAssertion = authorizedJsonRequest(
                "/api/v1/reference/gathering-assertions/" + assertionId, origin, csrf)
                .DELETE()
                .build();
        assertEquals(200, httpClient.send(
                removeAssertion, HttpResponse.BodyHandlers.ofString()).statusCode());

        HttpRequest gatheringCorrection = authorizedJsonRequest(
                "/api/v1/reference/corrections", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    {"profession":"Mining","subjectType":"gathering",
                     "contextKey":"activity:GATHERING","subjectKey":"990000002",
                     "fieldName":"eligibilityStatus","correctedValue":"INELIGIBLE"}
                    """))
                .build();
        HttpResponse<String> savedGatheringCorrection = httpClient.send(
                gatheringCorrection, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, savedGatheringCorrection.statusCode());
        long gatheringCorrectionId = responseId(savedGatheringCorrection.body());

        publishReferenceReplacement();
        HttpResponse<String> corrections = get("/api/v1/reference/corrections");
        assertTrue(corrections.body().contains("\"id\":" + gatheringCorrectionId));
        assertTrue(corrections.body().contains("\"state\":\"ORPHANED\""));
        assertFalse(get("/api/v1/reference/professions?profession=Mining").body()
                .contains("\"subjectKey\":\"990000002\""));
    }

    @Sql(scripts = {"/fixtures/cleanup-synthetic-data.sql", "/fixtures/synthetic-data.sql"})
    @Sql(scripts = "/fixtures/cleanup-synthetic-data.sql",
            executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
    @Test
    void bulkInventoryFailureDoesNotLeaveEarlierUpdates() throws IOException, InterruptedException {
        String origin = allowedOrigin();
        CsrfCredentials csrf = getCsrfCredentials(origin);
        HttpRequest createRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/characters"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"name\":\"Bulk Rollback Character\",\"professions\":["
                                + "{\"profession\":\"Mining\",\"skillLevel\":1,\"rankCap\":75}]}"))
                .build();
        HttpResponse<String> created = httpClient.send(
                createRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, created.statusCode());
        String idMarker = "\"id\":\"";
        int start = created.body().indexOf(idMarker);
        assertTrue(start >= 0);
        String characterId = created.body().substring(start + idMarker.length(),
                created.body().indexOf("\"", start + idMarker.length()));

        HttpRequest bulkRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/characters/" + characterId + "/inventory"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    [
                      {"itemId":2770,"quantity":42},
                      {"itemId":999999,"quantity":10}
                    ]
                    """))
                .build();
        HttpResponse<String> bulk = httpClient.send(
                bulkRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(400, bulk.statusCode());
        assertTrue(bulk.body().contains("\"title\":\"ITEM_NOT_IN_CATALOG\""));

        HttpRequest characterRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/characters/" + characterId))
                .GET()
                .build();
        HttpResponse<String> character = httpClient.send(
                characterRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, character.statusCode());
        assertTrue(character.body().contains("\"inventory\":[]"));

        HttpRequest invalidQuantityRequest = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/characters/" + characterId + "/inventory"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    [
                      {"itemId":2770,"quantity":42},
                      {"itemId":2840,"quantity":-1}
                    ]
                    """))
                .build();
        HttpResponse<String> invalidQuantity = httpClient.send(
                invalidQuantityRequest, HttpResponse.BodyHandlers.ofString());
        assertEquals(400, invalidQuantity.statusCode());
        assertTrue(invalidQuantity.body().contains("\"title\":\"INVALID_QUANTITY\""));

        HttpResponse<String> afterInvalidQuantity = httpClient.send(characterRequest,
                HttpResponse.BodyHandlers.ofString());
        assertTrue(afterInvalidQuantity.body().contains("\"inventory\":[]"));
    }

    @Sql(scripts = {"/fixtures/cleanup-synthetic-data.sql", "/fixtures/synthetic-data.sql"})
    @Sql(scripts = "/fixtures/cleanup-synthetic-data.sql",
            executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
    @Test
    void inventoryEndpointsPreserveUnknownZeroAndCrossCharacterTotals()
            throws IOException, InterruptedException {
        String origin = allowedOrigin();
        CsrfCredentials csrf = getCsrfCredentials(origin);
        String firstCharacterId = createTestCharacter("CP03 API Unknown", origin, csrf);
        String secondCharacterId = createTestCharacter("CP03 API Recorded", origin, csrf);

        HttpRequest firstUpdate = authorizedJsonRequest(
                "/api/v1/characters/" + firstCharacterId + "/inventory", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    [
                      {"itemId":2770,"quantity":null},
                      {"itemId":2840,"quantity":0}
                    ]
                    """))
                .build();
        HttpRequest secondUpdate = authorizedJsonRequest(
                "/api/v1/characters/" + secondCharacterId + "/inventory", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    [
                      {"itemId":2770,"quantity":0},
                      {"itemId":2840,"quantity":7}
                    ]
                    """))
                .build();
        assertEquals(200, httpClient.send(firstUpdate, HttpResponse.BodyHandlers.ofString()).statusCode());
        assertEquals(200, httpClient.send(secondUpdate, HttpResponse.BodyHandlers.ofString()).statusCode());

        HttpRequest firstRead = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/characters/" + firstCharacterId))
                .GET().build();
        HttpResponse<String> first = httpClient.send(firstRead, HttpResponse.BodyHandlers.ofString());
        assertTrue(first.body().contains(
                "\"itemId\":2770,\"name\":\"Copper Ore\",\"quantity\":null"));
        assertTrue(first.body().contains(
                "\"itemId\":2840,\"name\":\"Copper Bar\",\"quantity\":0"));
        assertTrue(first.body().contains("\"updatedAt\":"));

        HttpRequest totalsRead = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/v1/inventory/totals"))
                .GET().build();
        HttpResponse<String> totals = httpClient.send(
                totalsRead, HttpResponse.BodyHandlers.ofString());
        assertTrue(totals.body().contains(
                "\"itemId\":2770,\"name\":\"Copper Ore\",\"characterCount\":2,"
                        + "\"recordedTotal\":0,\"hasUnknown\":true"));
        assertTrue(totals.body().contains(
                "\"itemId\":2840,\"name\":\"Copper Bar\",\"characterCount\":2,"
                        + "\"recordedTotal\":7,\"hasUnknown\":false"));

        HttpRequest pagedTotalsRead = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/inventory/totals?limit=1&offset=1"))
                .GET().build();
        HttpResponse<String> pagedTotals = httpClient.send(
                pagedTotalsRead, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, pagedTotals.statusCode());
        assertEquals("true", pagedTotals.headers()
                .firstValue("X-Inventory-Totals-Paginated").orElse(""));
        assertEquals("2", pagedTotals.headers()
                .firstValue("X-Inventory-Totals-Count").orElse(""));
        assertTrue(pagedTotals.body().contains(
                "\"itemId\":2770,\"name\":\"Copper Ore\",\"characterCount\":2,"
                        + "\"recordedTotal\":0,\"hasUnknown\":true"));

        HttpRequest filteredRead = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/inventory/totals?limit=1&offset=1&search=CoP"))
                .GET().build();
        HttpResponse<String> filtered = httpClient.send(filteredRead, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, filtered.statusCode());
        assertEquals("true", filtered.headers().firstValue("X-Inventory-Totals-Filtered").orElse(""));
        assertEquals("2", filtered.headers().firstValue("X-Inventory-Totals-Count").orElse(""));
        assertTrue(filtered.body().contains(
                "\"itemId\":2770,\"name\":\"Copper Ore\",\"characterCount\":2,"
                        + "\"recordedTotal\":0,\"hasUnknown\":true"));
        assertFalse(filtered.body().contains("\"itemId\":2840"));

        HttpRequest literalSearch = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort
                                + "/api/v1/inventory/totals?limit=1&search=%25"))
                .GET().build();
        HttpResponse<String> noMatch = httpClient.send(literalSearch, HttpResponse.BodyHandlers.ofString());
        assertEquals("0", noMatch.headers().firstValue("X-Inventory-Totals-Count").orElse(""));
        assertEquals("[]", noMatch.body());

        jdbcTemplate.execute("ALTER TABLE inventory_entry ADD CONSTRAINT ux031_test_failure CHECK (quantity <> 999)");
        try {
            HttpRequest failingChange = authorizedJsonRequest(
                    "/api/v1/characters/" + firstCharacterId + "/inventory/changes", origin, csrf)
                    .PUT(HttpRequest.BodyPublishers.ofString("""
                        [{"itemId":2770,"remove":true},{"itemId":2840,"quantity":999}]
                        """)).build();
            assertEquals(500, httpClient.send(failingChange, HttpResponse.BodyHandlers.ofString()).statusCode());
            String afterFailure = httpClient.send(firstRead, HttpResponse.BodyHandlers.ofString()).body();
            assertTrue(afterFailure.contains("\"itemId\":2770,\"name\":\"Copper Ore\",\"quantity\":null"));
            assertTrue(afterFailure.contains("\"itemId\":2840,\"name\":\"Copper Bar\",\"quantity\":0"));
        } finally {
            jdbcTemplate.execute("ALTER TABLE inventory_entry DROP CONSTRAINT ux031_test_failure");
        }

        HttpRequest change = authorizedJsonRequest(
                "/api/v1/characters/" + firstCharacterId + "/inventory/changes", origin, csrf)
                .PUT(HttpRequest.BodyPublishers.ofString("""
                    [{"itemId":2770,"remove":true},{"itemId":2840,"quantity":3}]
                    """)).build();
        assertEquals(200, httpClient.send(change, HttpResponse.BodyHandlers.ofString()).statusCode());
        String after = httpClient.send(firstRead, HttpResponse.BodyHandlers.ofString()).body();
        assertFalse(after.contains("\"itemId\":2770"));
        assertTrue(after.contains("\"itemId\":2840,\"name\":\"Copper Bar\",\"quantity\":3"));
        String afterTotals = httpClient.send(totalsRead, HttpResponse.BodyHandlers.ofString()).body();
        assertTrue(afterTotals.contains("\"itemId\":2770,\"name\":\"Copper Ore\",\"characterCount\":1,"
                + "\"recordedTotal\":0,\"hasUnknown\":true"));
        assertTrue(afterTotals.contains("\"itemId\":2840,\"name\":\"Copper Bar\",\"characterCount\":2,"
                + "\"recordedTotal\":10,\"hasUnknown\":false"));
        HttpRequest secondRead = HttpRequest.newBuilder(URI.create(
                "http://127.0.0.1:" + serverPort + "/api/v1/characters/" + secondCharacterId))
                .GET().build();
        assertTrue(httpClient.send(secondRead, HttpResponse.BodyHandlers.ofString()).body().contains(
                "\"itemId\":2770,\"name\":\"Copper Ore\",\"quantity\":0"));
        assertEquals(1L, jdbcTemplate.queryForObject(
                "SELECT count(*) FROM catalog_item WHERE canonical_id = 2770", Long.class));
    }

    @Test
    void doesNotConfigureUserManagement() {
        assertTrue(applicationContext.getBeansOfType(UserDetailsService.class).isEmpty());
    }

    @Test
    void keepsBrowserSecurityTestEndpointsDisabledOutsideTheirTestProfile()
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/api/test-security/csrf"))
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(404, response.statusCode());
    }

    @Test
    void returnsServerGeneratedCorrelationIdForApiRequests() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + "/"))
                .header("X-Correlation-ID", "caller-supplied-value")
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(404, response.statusCode());
        String correlationId = response.headers().firstValue("X-Correlation-ID").orElse(null);
        assertNotNull(correlationId);
        assertNotEquals("caller-supplied-value", correlationId);
        UUID.fromString(correlationId);
        assertTrue(response.headers().firstValue("Content-Type").orElse("")
                .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        assertTrue(response.body().contains("\"instance\":\"/\""));
        assertTrue(response.body().contains("\"correlationId\":\"" + correlationId + "\""));
    }

    @Test
    void returnsValidationErrorsWithoutRejectedValues() throws IOException, InterruptedException {
        CsrfCredentials csrf = getCsrfCredentials(allowedOrigin());
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + "/test-errors"))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", allowedOrigin())
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"private-rejected-value\"}"))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(400, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("")
                .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        String correlationId = response.headers().firstValue("X-Correlation-ID").orElse(null);
        assertNotNull(correlationId);
        assertTrue(response.body().contains("\"correlationId\":\"" + correlationId + "\""));
        assertTrue(response.body().contains("\"instance\":\"/test-errors\""));
        assertTrue(response.body().contains("\"field\":\"name\""));
        assertTrue(response.body().contains("\"message\":\"Value length is outside the allowed range.\""));
        assertFalse(response.body().contains("\"rejectedValue\""));
        assertFalse(response.body().contains("private-rejected-value"));
    }

    @Test
    void sanitizesUnexpectedErrorsAndReturnsCorrelationId() throws IOException, InterruptedException {
        Logger logger = (Logger) LoggerFactory.getLogger("com.wowcompanion.api.ApiExceptionHandler");
        Level previousLevel = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        HttpResponse<String> response;
        try {
            logger.setLevel(Level.ERROR);
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + serverPort + "/test-errors/unexpected"))
                    .GET()
                    .build();
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
            appender.stop();
        }

        String correlationId = response.headers().firstValue("X-Correlation-ID").orElse(null);
        assertEquals(500, response.statusCode());
        assertNotNull(correlationId);
        assertTrue(response.headers().firstValue("Content-Type").orElse("")
                .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        assertTrue(response.body().contains("\"status\":500"));
        assertTrue(response.body().contains("\"instance\":\"/test-errors/unexpected\""));
        assertTrue(response.body().contains("\"correlationId\":\"" + correlationId + "\""));
        assertTrue(response.body().contains("An unexpected server error occurred."));
        assertFalse(response.body().contains("synthetic-password"));
        assertFalse(response.body().contains("synthetic-access-token"));
        assertFalse(response.body().contains("synthetic-url-token"));
        assertFalse(response.body().contains("provider.example"));
        assertFalse(response.body().contains("access_token"));
        assertFalse(response.body().contains("synthetic-provider-body"));

        assertEquals(1, appender.list.size());
        ILoggingEvent logEvent = appender.list.getFirst();
        String logMessage = logEvent.getFormattedMessage();
        assertTrue(logMessage.contains("IllegalStateException"));
        assertTrue(logMessage.contains("IllegalArgumentException"));
        assertTrue(logMessage.contains("ErrorRoutes#fail"));
        assertFalse(logMessage.contains("synthetic-password"));
        assertFalse(logMessage.contains("synthetic-access-token"));
        assertFalse(logMessage.contains("synthetic-url-token"));
        assertFalse(logMessage.contains("provider.example"));
        assertFalse(logMessage.contains("access_token"));
        assertFalse(logMessage.contains("synthetic-provider-body"));
        assertNull(logEvent.getThrowableProxy());
    }

    @Test
    void returnsFieldErrorsForInvalidMethodParameters() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + serverPort + "/test-errors/parameter?count=0"))
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(400, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("")
                .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        String correlationId = response.headers().firstValue("X-Correlation-ID").orElse(null);
        assertNotNull(correlationId);
        assertTrue(response.body().contains("\"correlationId\":\"" + correlationId + "\""));
        assertTrue(response.body().contains("\"field\":\"count\""));
        assertTrue(response.body().contains("\"message\":\"Value is below the allowed minimum.\""));
        assertFalse(response.body().contains("count=0"));
    }

    @Test
    void exposesHealthInfoAndMetricsWithoutHealthDetails() throws IOException, InterruptedException {
        HttpResponse<String> health = getManagementEndpoint("/actuator/health");
        HttpResponse<String> info = getManagementEndpoint("/actuator/info");
        HttpResponse<String> metrics = getManagementEndpoint("/actuator/metrics");

        assertEquals(200, health.statusCode());
        assertTrue(health.body().contains("\"status\":\"UP\""));
        assertFalse(health.body().contains("\"components\""));
        assertEquals(200, info.statusCode());
        assertTrue(info.body().contains("\"version\":\"0.1.0-SNAPSHOT\""));
        assertEquals(200, metrics.statusCode());
        assertTrue(metrics.body().contains("\"names\""));
    }

    @Test
    void acceptsValidCsrfTokenFromTheConfiguredBrowserOrigin() throws IOException, InterruptedException {
        String origin = allowedOrigin();
        CsrfCredentials csrf = getCsrfCredentials(origin);
        HttpResponse<String> response = postTestWrite(origin, csrf);

        assertEquals(200, response.statusCode());
    }

    @Test
    void rejectsStateChangingRequestWithoutCsrfToken() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + serverPort + "/test-security/write"))
                .header("Origin", allowedOrigin())
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertForbiddenProblem(response);
    }

    @Test
    void rejectsStateChangingRequestWithInvalidCsrfToken() throws IOException, InterruptedException {
        String origin = allowedOrigin();
        CsrfCredentials csrf = getCsrfCredentials(origin);
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + serverPort + "/test-security/write"))
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", "invalid-token")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertForbiddenProblem(response);
    }

    @Test
    void rejectsStateChangingRequestFromDisallowedOrigin() throws IOException, InterruptedException {
        CsrfCredentials csrf = getCsrfCredentials(allowedOrigin());
        HttpResponse<String> response = postTestWrite("https://attacker.example", csrf);

        assertForbiddenProblem(response);
    }

    @Test
    void rejectsStateChangingRequestWithoutOrigin() throws IOException, InterruptedException {
        CsrfCredentials csrf = getCsrfCredentials(allowedOrigin());
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + serverPort + "/test-security/write"))
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertForbiddenProblem(response);
    }

    private void stageMarketBatch(
            UUID executionId,
            MarketScope market,
            Instant observedAt,
            List<NormalizedBatch.MarketListing> listings) {
        for (int start = 0; start < listings.size(); start += 500) {
            List<MarketCurrentPublicationPort.Listing> stagedListings = listings
                    .subList(start, Math.min(start + 500, listings.size()))
                    .stream()
                    .map(listing -> new MarketCurrentPublicationPort.Listing(
                            listing.canonicalItemId(),
                            "test-provider",
                            listing.providerListingId(),
                            listing.unitPriceCopper(),
                            listing.availableQuantity(),
                            listing.timeLeft(),
                            listing.provenance()))
                    .toList();
            marketPublication.stageListings(executionId, market, stagedListings);
        }
        List<MarketCurrentPublicationPort.ItemAggregate> aggregates =
                MarketDataAggregator.aggregate(listings, true, false, "test-source").stream()
                        .map(aggregate -> new MarketCurrentPublicationPort.ItemAggregate(
                                aggregate.canonicalItemId(),
                                aggregate.minimumUnitPriceCopper(),
                                aggregate.listingWeightedMedianCopper(),
                                aggregate.quantityWeightedMedianCopper(),
                                aggregate.verifiedMaximumUnitPriceCopper(),
                                aggregate.listingCount(),
                                aggregate.totalSupply(),
                                aggregate.supplyComplete(),
                                aggregate.itemCoverageComplete(),
                                aggregate.medianMethod(),
                                aggregate.provenance()))
                        .toList();
        for (int start = 0; start < aggregates.size(); start += 500) {
            marketPublication.stageAggregates(
                    executionId,
                    market,
                    observedAt,
                    aggregates.subList(start, Math.min(start + 500, aggregates.size())));
        }
    }

    private static NormalizedBatch.CurrentMarketBatch marketBatch(
            MarketIdentity market,
            Instant observedAt,
            Instant retrievedAt,
            List<NormalizedBatch.MarketListing> listings) {
        List<NormalizedBatch.MarketAggregate> aggregates =
                MarketDataAggregator.aggregate(listings, true, false, "test-source");
        return new NormalizedBatch.CurrentMarketBatch(
                "test-provider",
                "test-source",
                observedAt,
                retrievedAt,
                true,
                false,
                market,
                true,
                false,
                listings,
                aggregates);
    }

    private void createRunningExecution(UUID id, String datasetKey, Instant now) {
        createExecution(id, datasetKey, SyncExecutionStatus.RUNNING, now);
    }

    private void createExecution(
            UUID id, String datasetKey, SyncExecutionStatus status, Instant now) {
        syncRepository.createExecution(new SyncRepository.Execution(
                id,
                SyncWorkflow.CURRENT_MARKET,
                datasetKey,
                SyncTriggerType.MANUAL,
                "test-provider",
                "test-correlation-" + id,
                status,
                status == SyncExecutionStatus.RUNNING ? "PUBLISHING" : "COMPLETE",
                null,
                null,
                now.minusSeconds(10),
                now.plusSeconds(600),
                now.plusSeconds(3600),
                status == SyncExecutionStatus.RUNNING ? now : null,
                status.isTerminal() ? now : null,
                null,
                null,
                null,
                null,
                false,
                null,
                null,
                null,
                null));
    }

    private HttpResponse<String> getMarket(long itemId) throws IOException, InterruptedException {
        return httpClient.send(
                HttpRequest.newBuilder(URI.create(
                                "http://127.0.0.1:" + serverPort + "/api/v1/markets/" + itemId))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> getMarketListings(long itemId)
            throws IOException, InterruptedException {
        return httpClient.send(
                HttpRequest.newBuilder(URI.create(
                                "http://127.0.0.1:" + serverPort
                                        + "/api/v1/markets/" + itemId + "/listings"))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> getWatchlist() throws IOException, InterruptedException {
        return httpClient.send(
                HttpRequest.newBuilder(URI.create(
                                "http://127.0.0.1:" + serverPort + "/api/v1/markets/watchlist"))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private CsrfCredentials getCsrfCredentials(String origin) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + serverPort + "/test-security/csrf"))
                .header("Origin", origin)
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        String csrfSetCookie = response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("XSRF-TOKEN="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected the Angular CSRF cookie."));
        assertTrue(csrfSetCookie.contains("Path=/"));
        assertTrue(csrfSetCookie.contains("SameSite=Strict"));
        assertFalse(csrfSetCookie.contains("HttpOnly"));
        assertFalse(response.headers().allValues("Set-Cookie").stream()
                .anyMatch(value -> value.startsWith("JSESSIONID=")));
        String cookie = csrfSetCookie
                .split(";", 2)[0];
        return new CsrfCredentials(cookie, cookie.substring("XSRF-TOKEN=".length()));
    }

    private String createTestCharacter(String name, String origin, CsrfCredentials csrf)
            throws IOException, InterruptedException {
        HttpRequest request = authorizedJsonRequest("/api/v1/characters", origin, csrf)
                .POST(HttpRequest.BodyPublishers.ofString("""
                    {"name":"%s","professions":[
                      {"profession":"Mining","skillLevel":1,"rankCap":75}
                    ]}
                    """.formatted(name)))
                .build();
        HttpResponse<String> response = httpClient.send(
                request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        String marker = "\"id\":\"";
        int start = response.body().indexOf(marker);
        assertTrue(start >= 0);
        int valueStart = start + marker.length();
        return response.body().substring(valueStart, response.body().indexOf("\"", valueStart));
    }

    private void seedCp06ReferenceRecords() {
        jdbcTemplate.update("""
                INSERT INTO catalog_item
                    (canonical_id, name, verification_status, source_observed_at,
                     retrieved_at, source_provider)
                VALUES (990000001, 'CP06 Output', 'UNVERIFIED', NOW(), NOW(), 'FOREVERDB'),
                       (990000002, 'CP06 Material', 'UNVERIFIED', NOW(), NOW(), 'FOREVERDB')
                """);
        jdbcTemplate.update("""
                INSERT INTO profession_recipe
                    (canonical_id, profession, name, learned_skill, output_item_id,
                     output_quantity, verification_status, provenance, source_provider,
                     source_observed_at, retrieved_at)
                SELECT 'CP06_RECIPE', 'Mining', 'Source Recipe', 20, item.id, 1,
                       'UNVERIFIED', 'CP06 ForeverDB reference', 'FOREVERDB', NOW(), NOW()
                FROM catalog_item item WHERE item.canonical_id = 990000001
                """);
        jdbcTemplate.update("""
                INSERT INTO profession_recipe
                    (canonical_id, profession, name, learned_skill, output_item_id,
                     output_quantity, verification_status, provenance, source_provider,
                     source_observed_at, retrieved_at)
                SELECT 'CP06_RECIPE_2', 'Mining', 'A Source Recipe', 20, item.id, 1,
                       'UNVERIFIED', 'CP06 ForeverDB reference', 'FOREVERDB', NOW(), NOW()
                FROM catalog_item item WHERE item.canonical_id = 990000001
                """);
        jdbcTemplate.update("""
                INSERT INTO recipe_material
                    (recipe_id, item_id, quantity, verification_status, provenance,
                     source_provider, source_observed_at, retrieved_at)
                SELECT recipe.id, item.id, 3, 'UNVERIFIED', 'CP06 ForeverDB reference',
                       'FOREVERDB', NOW(), NOW()
                FROM profession_recipe recipe
                JOIN catalog_item item ON item.canonical_id = 990000002
                WHERE recipe.canonical_id = 'CP06_RECIPE'
                """);
        jdbcTemplate.update("""
                INSERT INTO profession_reference_source
                    (provider, profession, subject_type, context_key, subject_key,
                     display_name, minimum_skill, rank_cap, eligibility_status,
                     verification_status, provenance, source_observed_at, retrieved_at)
                VALUES ('FOREVERDB', 'Mining', 'training', '', 'CP06_TRAINING',
                        'CP06 Training', 1, 75, NULL, 'UNVERIFIED',
                        'CP06 ForeverDB reference', NOW(), NOW()),
                       ('FOREVERDB', 'Mining', 'gathering', 'activity:GATHERING', '990000002',
                        'CP06 Material', 15, NULL, 'ELIGIBLE', 'UNVERIFIED',
                        'CP06 ForeverDB reference', NOW(), NOW())
                """);
    }

    private void publishReferenceReplacement() {
        UUID executionId = UUID.randomUUID();
        Instant observedAt = Instant.now();
        Instant retrievedAt = observedAt.plusSeconds(5);
        jdbcTemplate.update("""
                INSERT INTO sync_execution
                    (id, workflow, dataset_key, trigger_type, provider, correlation_id,
                     status, queued_at, queue_deadline_at, execution_deadline_at)
                VALUES (?, 'profession-reference', 'GLOBAL', 'MANUAL', 'FOREVERDB',
                        'cp06-reference-refresh', 'RUNNING', ?, ?, ?)
                """, executionId,
                java.time.OffsetDateTime.ofInstant(observedAt, java.time.ZoneOffset.UTC),
                java.time.OffsetDateTime.ofInstant(retrievedAt, java.time.ZoneOffset.UTC),
                java.time.OffsetDateTime.ofInstant(
                        retrievedAt.plusSeconds(60), java.time.ZoneOffset.UTC));
        List<ProfessionReferencePublication.Entry> entries = List.of(
                new ProfessionReferencePublication.Entry(
                        "Mining", "training", "CP06_REFRESH", "Refresh Marker",
                        1, 75, "UNVERIFIED", "CP06 ForeverDB reference", "", null));
        referenceService.stage(
                executionId, "FOREVERDB", observedAt, retrievedAt, entries);
        referenceService.publish(new ProfessionReferencePublication.Batch(
                executionId, "FOREVERDB", observedAt, retrievedAt, entries,
                java.util.Set.of("Mining:gathering")));
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return httpClient.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + path))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static long responseId(String body) {
        String marker = "\"id\":";
        int start = body.indexOf(marker);
        assertTrue(start >= 0);
        int valueStart = start + marker.length();
        int end = valueStart;
        while (end < body.length() && Character.isDigit(body.charAt(end))) {
            end++;
        }
        return Long.parseLong(body.substring(valueStart, end));
    }

    private HttpRequest.Builder authorizedJsonRequest(
            String path, String origin, CsrfCredentials csrf) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + path))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token());
    }

    private HttpResponse<String> postTestWrite(String origin, CsrfCredentials csrf)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + serverPort + "/test-security/write"))
                .header("Origin", origin)
                .header("Cookie", csrf.cookie())
                .header("X-XSRF-TOKEN", csrf.token())
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void assertForbiddenProblem(HttpResponse<String> response) {
        assertEquals(403, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("")
                .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE));
        String correlationId = response.headers().firstValue("X-Correlation-ID").orElse(null);
        assertNotNull(correlationId);
        assertTrue(response.body().contains("\"status\":403"));
        assertTrue(response.body().contains("\"correlationId\":\"" + correlationId + "\""));
    }

    private String allowedOrigin() {
        boolean productionProfile = Arrays.asList(environment.getActiveProfiles()).contains("prod");
        if (!productionProfile && !securityProperties.developmentProxyOrigins().isEmpty()) {
            return securityProperties.developmentProxyOrigins().getFirst();
        }
        return "http://127.0.0.1:" + serverPort;
    }

    private HttpResponse<String> getManagementEndpoint(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + managementPort + path))
                .GET()
                .build();
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @RestController
    @RequestMapping("/test-errors")
    static class ErrorRoutes {
        @PostMapping
        void validate(@Valid @RequestBody TestRequest body) { }

        @GetMapping("/parameter")
        void validateParameter(@RequestParam("count") @Min(1) int count) { }

        @GetMapping("/unexpected")
        void fail() {
            throw new IllegalStateException(
                    "password=synthetic-password authorization=Bearer synthetic-access-token "
                            + "url=https://provider.example/items?access_token=synthetic-url-token "
                            + "body={\"payload\":\"synthetic-provider-body\"}",
                    new IllegalArgumentException("synthetic-provider-body in nested cause"));
        }
    }

    @RestController
    @RequestMapping("/test-security")
    static class SecurityRoutes {
        @GetMapping("/csrf")
        void csrf() { }

        @PostMapping("/write")
        void write() { }
    }

    private record TestRequest(@Size(max = 2) String name) { }

    private record CsrfCredentials(String cookie, String token) { }
}

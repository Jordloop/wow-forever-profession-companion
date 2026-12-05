package com.wowcompanion;

import java.util.UUID;
import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Testcontainers
class TkRetentionMigrationTest {
    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7");

    @Test
    void preservesCurrentPublicationDiagnosticsAndHistoryAccessDuringUpgrade() {
        DataSource dataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure().dataSource(dataSource).target(MigrationVersion.fromVersion("11"))
                .load().migrate();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        UUID execution = UUID.randomUUID();
        UUID publication = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO sync_execution
                    (id, workflow, dataset_key, trigger_type, provider, correlation_id, status,
                     queued_at, queue_deadline_at, execution_deadline_at)
                VALUES (?, 'current-market', 'US|Normal|Alliance', 'MANUAL', 'TK', 'upgrade',
                        'SUCCEEDED', now(), now(), now())
                """, execution);
        jdbc.update("""
                INSERT INTO market_publication
                    (id, execution_id, market_key, observed_at, retrieved_at, published_at,
                     content_fingerprint, provenance, coverage_complete, listing_records_supported,
                     source_fingerprint, source_item_count, mapped_item_count)
                VALUES (?, ?, 'US|Normal|Alliance', now(), now(), now(), 'upgrade', 'TK',
                        false, false, 'source', 2, 1)
                """, publication, execution);
        jdbc.update("""
                INSERT INTO market_current_publication (market_key, publication_id, changed_at)
                VALUES ('US|Normal|Alliance', ?, now())
                """, publication);
        jdbc.update("""
                INSERT INTO tk_identity_diagnostic (execution_id, provider_item_id, status)
                VALUES (?, 42, 'UNMATCHED')
                """, execution);
        long item = jdbc.queryForObject("""
                INSERT INTO catalog_item (canonical_id, name) VALUES (42, 'Upgrade item') RETURNING id
                """, Long.class);
        jdbc.update("""
                INSERT INTO tk_history_cache (market_key, item_id, provider_item_id, checked_at)
                VALUES ('US|Normal|Alliance', ?, 42, now())
                """, item);

        Flyway.configure().dataSource(dataSource).load().migrate();
        jdbc.update("DELETE FROM sync_execution WHERE id = ?", execution);

        assertEquals("TK", jdbc.queryForObject(
                "SELECT source_provider FROM market_publication WHERE id = ?", String.class, publication));
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM market_identity_diagnostic
                WHERE publication_id = ? AND provider_item_id = 42 AND status = 'UNMATCHED'
                """, Long.class, publication));
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM tk_history_cache WHERE item_id = ? AND last_accessed_at = checked_at
                """, Long.class, item));
    }
}

package com.wowcompanion;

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
import static org.junit.jupiter.api.Assertions.assertNull;

@Testcontainers
class SyntheticFixtureMigrationTest {
    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7");

    @Test
    void removesLegacyFixturesAndPreservesUserData() {
        DataSource dataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure()
                .dataSource(dataSource)
                .target(MigrationVersion.fromVersion("3"))
                .load()
                .migrate();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertEquals(1L, count(jdbc, """
                SELECT count(*)
                FROM market_watchlist watchlist
                JOIN catalog_item item ON item.id = watchlist.item_id
                JOIN flyway_schema_history migration ON migration.version = '3' AND migration.success
                WHERE item.canonical_id = 2841
                  AND watchlist.created_at <=
                      migration.installed_on + migration.execution_time * INTERVAL '1 millisecond'
                """));
        addUserData(jdbc);

        Flyway.configure()
                .dataSource(dataSource)
                .target(MigrationVersion.fromVersion("4"))
                .load()
                .migrate();

        assertEquals(7L, count(jdbc,
                "SELECT count(*) FROM catalog_item WHERE canonical_id IN (2770, 2771, 2840, 3576, 2841, 3356, 3357)"));

        Flyway.configure().dataSource(dataSource).load().migrate();

        assertEquals(0L, count(jdbc, "SELECT count(*) FROM market_snapshot WHERE provenance = 'SYNTHETIC_FIXTURE'"));
        assertEquals(0L, count(jdbc, "SELECT count(*) FROM market_history WHERE provenance = 'SYNTHETIC_FIXTURE'"));
        assertEquals(0L, count(jdbc, "SELECT count(*) FROM sync_workflow WHERE fixture_backed"));
        assertEquals(0L, count(jdbc, "SELECT count(*) FROM sync_attempt WHERE fixture_backed"));
        assertEquals(0L, count(jdbc,
                "SELECT count(*) FROM profession_recipe WHERE provenance = 'Blizzard sample fixture'"));
        assertEquals(0L, count(jdbc,
                "SELECT count(*) FROM profession_reference WHERE provenance = 'Forever Guide POC fixture'"));

        assertEquals(1L, count(jdbc, "SELECT count(*) FROM character_profile WHERE name = 'Owner Character'"));
        assertEquals(42, jdbc.queryForObject("""
                SELECT quantity FROM inventory_entry
                WHERE character_id = '00000000-0000-0000-0000-000000000001'
                """, Integer.class));
        assertEquals(1L, count(jdbc,
                "SELECT count(*) FROM reference_correction WHERE subject_key = 'manual-recipe'"));
        assertEquals(1L, count(jdbc,
                "SELECT count(*) FROM market_snapshot WHERE provenance = 'BLIZZARD'"));
        assertEquals(1L, count(jdbc,
                "SELECT count(*) FROM market_history WHERE provenance = 'TK'"));
        assertEquals(1L, count(jdbc,
                "SELECT count(*) FROM sync_workflow WHERE workflow = 'manual-provider'"));
        assertEquals(1L, count(jdbc,
                "SELECT count(*) FROM sync_attempt WHERE workflow = 'manual-provider' AND NOT fixture_backed"));
        assertEquals(0L, count(jdbc, "SELECT count(*) FROM sync_execution"));
        assertEquals("GLOBAL", jdbc.queryForObject("""
                SELECT dataset_key FROM sync_workflow WHERE workflow = 'manual-provider'
                """, String.class));
        assertNull(jdbc.queryForObject("""
                SELECT execution_id FROM sync_attempt WHERE workflow = 'manual-provider'
                """, java.util.UUID.class));
        assertEquals(1L, count(jdbc,
                "SELECT count(*) FROM profession_recipe WHERE canonical_id = 'MANUAL_RECIPE'"));
        assertEquals(1L, count(jdbc,
                "SELECT count(*) FROM profession_reference WHERE subject_key = 'manual-training'"));
        assertEquals(1L, count(jdbc,
                "SELECT count(*) FROM market_watchlist watchlist JOIN catalog_item item ON item.id = watchlist.item_id "
                        + "WHERE item.canonical_id = 2770"));
        assertEquals(0L, count(jdbc,
                "SELECT count(*) FROM market_watchlist watchlist JOIN catalog_item item ON item.id = watchlist.item_id "
                        + "WHERE item.canonical_id = 2841"));
        assertEquals(2L, count(jdbc,
                "SELECT count(*) FROM catalog_item WHERE canonical_id IN (2770, 2840)"));
        assertEquals(2L, count(jdbc,
                "SELECT count(*) FROM catalog_item"));
        assertEquals(0L, count(jdbc,
                "SELECT count(*) FROM catalog_item WHERE canonical_id IN (2771, 3576, 2841, 3356, 3357)"));
        assertNull(jdbc.queryForObject(
                "SELECT retrieval_observed_at FROM catalog_item WHERE canonical_id = 2770",
                java.sql.Timestamp.class));
        assertEquals("UNVERIFIED", jdbc.queryForObject(
                "SELECT verification_status FROM catalog_item WHERE canonical_id = 2770", String.class));
        assertNull(jdbc.queryForObject(
                "SELECT vendor_sell_copper FROM catalog_item WHERE canonical_id = 2770", Integer.class));
        assertEquals(120L, jdbc.queryForObject("""
                SELECT minimum_copper FROM market_snapshot snapshot
                JOIN catalog_item item ON item.id = snapshot.item_id
                WHERE item.canonical_id = 2770 AND snapshot.provenance = 'BLIZZARD'
                """, Long.class));
        assertNull(jdbc.queryForObject("""
                SELECT publication_id FROM market_snapshot snapshot
                JOIN catalog_item item ON item.id = snapshot.item_id
                WHERE item.canonical_id = 2770 AND snapshot.provenance = 'BLIZZARD'
                """, java.util.UUID.class));
        assertEquals(Boolean.FALSE, jdbc.queryForObject("""
                SELECT maximum_verified FROM market_history history
                JOIN catalog_item item ON item.id = history.item_id
                WHERE item.canonical_id = 2770 AND history.provenance = 'TK'
                """, Boolean.class));
        assertEquals(0L, count(jdbc, "SELECT count(*) FROM market_publication"));
        assertEquals(0L, count(jdbc, "SELECT count(*) FROM market_current_publication"));
        assertEquals("UNVERIFIED", jdbc.queryForObject(
                "SELECT verification_status FROM catalog_item WHERE canonical_id = 2840", String.class));
        assertNull(jdbc.queryForObject(
                "SELECT vendor_sell_copper FROM catalog_item WHERE canonical_id = 2840", Integer.class));
    }

    private static void addUserData(JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO character_profile (id, name, created_at, updated_at)
                VALUES ('00000000-0000-0000-0000-000000000001', 'Owner Character', NOW(), NOW())
                """);
        jdbc.update("""
                INSERT INTO inventory_entry (character_id, item_id, quantity, updated_at)
                SELECT '00000000-0000-0000-0000-000000000001', id, 42, NOW()
                FROM catalog_item WHERE canonical_id = 2770
                """);
        jdbc.update("""
                INSERT INTO character_profession (character_id, profession, skill_level, updated_at)
                VALUES ('00000000-0000-0000-0000-000000000001', 'Mining', 140, NOW())
                """);
        jdbc.update("""
                INSERT INTO character_goal (character_id, profession, target_skill, strategy, updated_at)
                VALUES ('00000000-0000-0000-0000-000000000001', 'Mining', 200, 'Balanced', NOW())
                """);
        jdbc.update("""
                INSERT INTO reference_correction
                    (subject_type, subject_key, field_name, corrected_value, precedence,
                     verification_status, created_at, updated_at)
                VALUES ('recipe', 'manual-recipe', 'learnedSkill', '65', 'MANUAL',
                        'UNVERIFIED', NOW(), NOW())
                """);
        jdbc.update("""
                INSERT INTO market_snapshot
                    (item_id, region, ruleset, faction, observed_at, retrieved_at,
                     minimum_copper, median_copper, supply, provenance)
                SELECT id, 'US', 'Normal', 'Alliance', NOW(), NOW(), 120, 150, 100,
                       'BLIZZARD'
                FROM catalog_item WHERE canonical_id = 2770
                """);
        jdbc.update("""
                INSERT INTO market_history
                    (item_id, region, ruleset, faction, observed_at, minimum_copper,
                     median_copper, maximum_copper, supply, provenance)
                SELECT id, 'US', 'Normal', 'Alliance', NOW(), 120, 150, NULL, 100, 'TK'
                FROM catalog_item WHERE canonical_id = 2770
                """);
        jdbc.update("""
                INSERT INTO sync_workflow (workflow, status, fixture_backed)
                VALUES ('manual-provider', 'UNAVAILABLE', FALSE)
                """);
        jdbc.update("""
                INSERT INTO sync_attempt (workflow, started_at, completed_at, status, fixture_backed)
                VALUES ('manual-provider', NOW(), NOW(), 'FAILED', FALSE),
                       ('legacy-fixture', NOW(), NOW(), 'FAILED', TRUE)
                """);
        jdbc.update("""
                INSERT INTO profession_recipe
                    (canonical_id, profession, name, output_item_id, verification_status, provenance)
                SELECT 'MANUAL_RECIPE', 'Mining', 'Manual Recipe', id, 'UNVERIFIED', 'Manual'
                FROM catalog_item WHERE canonical_id = 2840
                """);
        jdbc.update("""
                INSERT INTO profession_reference
                    (profession, subject_type, subject_key, display_name,
                     verification_status, provenance)
                VALUES ('Mining', 'training', 'manual-training', 'Manual Training',
                        'UNVERIFIED', 'Manual')
                """);
        jdbc.update("""
                DELETE FROM market_watchlist
                WHERE item_id = (SELECT id FROM catalog_item WHERE canonical_id = 2770)
                """);
        jdbc.update("""
                INSERT INTO market_watchlist (item_id, created_at)
                SELECT id, NOW() + INTERVAL '1 minute'
                FROM catalog_item WHERE canonical_id = 2770
                """);
    }

    private static long count(JdbcTemplate jdbc, String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }
}

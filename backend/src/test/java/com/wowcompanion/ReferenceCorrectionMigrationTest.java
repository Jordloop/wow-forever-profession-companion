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

@Testcontainers
class ReferenceCorrectionMigrationTest {
    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7");

    @Test
    void classifiesOnlyUnambiguousValidLegacyCorrectionsAndPreservesReviewItems() {
        DataSource dataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Flyway.configure()
                .dataSource(dataSource)
                .target(MigrationVersion.fromVersion("6"))
                .load()
                .migrate();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        seedVersionSixData(jdbc);

        Flyway.configure().dataSource(dataSource).load().migrate();
        jdbc.update("""
                INSERT INTO manual_gathering_assertion
                    (profession, canonical_item_id, evidence_kind, evidence_note)
                VALUES ('Mining', 3000000000, 'MANUAL_NOTE', 'Observed in game')
                """);

        assertCorrection(jdbc, "training", "unique-training", "displayName",
                "ACTIVE", "Mining", "Unique corrected name");
        assertCorrection(jdbc, "recipe", "UNIQUE_RECIPE", "outputItemId",
                "ACTIVE", "Mining", "3000000000");
        assertCorrection(jdbc, "training", "ambiguous-training", "minimumSkill",
                "NEEDS_REVIEW", null, "80");
        assertCorrection(jdbc, "recipe", "UNIQUE_RECIPE", "outputQuantity",
                "NEEDS_REVIEW", null, "0");
        assertCorrection(jdbc, "training", "missing-training", "rankCap",
                "NEEDS_REVIEW", null, "100");
        assertCorrection(jdbc, "training", "crossed-training", "minimumSkill",
                "NEEDS_REVIEW", "Mining", "180");
        assertCorrection(jdbc, "training", "crossed-training", "rankCap",
                "NEEDS_REVIEW", "Mining", "170");
        assertCorrection(jdbc, "training", "source-bounds", "rankCap",
                "NEEDS_REVIEW", "Mining", "20");
        assertCorrection(jdbc, "recipe", "UNIQUE_RECIPE", "unknownField",
                "NEEDS_REVIEW", null, "legacy");
        assertCorrection(jdbc, "recipe", "OVERSIZED_RECIPE", "outputItemId",
                "NEEDS_REVIEW", null, "9223372036854775808");
        assertEquals(10L, jdbc.queryForObject(
                "SELECT count(*) FROM reference_correction", Long.class));
        assertEquals(2L, jdbc.queryForObject("""
                SELECT count(*) FROM profession_reference_source
                WHERE context_key = '' AND eligibility_status IS NULL
                """, Long.class));
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM manual_gathering_assertion
                """, Long.class));
        assertEquals(3000000000L, jdbc.queryForObject("""
                SELECT canonical_item_id FROM manual_gathering_assertion
                """, Long.class));
        assertEquals("UNKNOWN", jdbc.queryForObject("""
                SELECT eligibility_status FROM manual_gathering_assertion
                """, String.class));
    }

    private static void seedVersionSixData(JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO catalog_item (canonical_id, name)
                VALUES (3000000000, 'Large canonical item')
                """);
        jdbc.update("""
                INSERT INTO profession_reference
                    (profession, subject_type, subject_key, display_name,
                     verification_status, provenance)
                VALUES ('Mining', 'training', 'unique-training', 'Training',
                        'UNVERIFIED', 'Manual')
                """);
        jdbc.update("""
                INSERT INTO profession_reference
                    (profession, subject_type, subject_key, display_name,
                     verification_status, provenance)
                VALUES ('Mining', 'training', 'ambiguous-training', 'Mining training',
                        'UNVERIFIED', 'Manual'),
                       ('Herbalism', 'training', 'ambiguous-training', 'Herbalism training',
                        'UNVERIFIED', 'Manual')
                """);
        jdbc.update("""
                INSERT INTO profession_reference
                    (profession, subject_type, subject_key, display_name,
                     verification_status, provenance)
                VALUES ('Mining', 'training', 'crossed-training', 'Crossed training',
                        'UNVERIFIED', 'Manual'),
                       ('Mining', 'training', 'source-bounds', 'Source bounds',
                        'UNVERIFIED', 'Manual')
                """);
        jdbc.update("""
                INSERT INTO profession_recipe
                    (canonical_id, profession, name, output_item_id, verification_status, provenance)
                SELECT 'UNIQUE_RECIPE', 'Mining', 'Recipe', id, 'UNVERIFIED', 'Manual'
                FROM catalog_item WHERE canonical_id = 3000000000
                """);
        jdbc.update("""
                INSERT INTO profession_recipe
                    (canonical_id, profession, name, output_item_id, verification_status, provenance)
                SELECT 'OVERSIZED_RECIPE', 'Mining', 'Oversized recipe', id, 'UNVERIFIED', 'Manual'
                FROM catalog_item WHERE canonical_id = 3000000000
                """);
        addCorrection(jdbc, "training", "unique-training", "displayName", "Unique corrected name");
        addCorrection(jdbc, "recipe", "UNIQUE_RECIPE", "outputItemId", "3000000000");
        addCorrection(jdbc, "training", "ambiguous-training", "minimumSkill", "80");
        addCorrection(jdbc, "recipe", "UNIQUE_RECIPE", "outputQuantity", "0");
        addCorrection(jdbc, "training", "missing-training", "rankCap", "100");
        addCorrection(jdbc, "training", "crossed-training", "minimumSkill", "180");
        addCorrection(jdbc, "training", "crossed-training", "rankCap", "170");
        addCorrection(jdbc, "training", "source-bounds", "rankCap", "20");
        addCorrection(jdbc, "recipe", "UNIQUE_RECIPE", "unknownField", "legacy");
        addCorrection(jdbc, "recipe", "OVERSIZED_RECIPE", "outputItemId", "9223372036854775808");
        jdbc.update("""
                INSERT INTO profession_reference_source
                    (provider, profession, subject_type, subject_key, display_name,
                     minimum_skill, rank_cap, verification_status, provenance,
                     source_observed_at, retrieved_at)
                VALUES ('FOREVERDB', 'Mining', 'training', 'source-training', 'Source training',
                        NULL, NULL, 'UNVERIFIED', 'ForeverDB attribution', NOW(), NOW()),
                       ('FOREVERDB', 'Mining', 'training', 'source-bounds', 'Source bounds',
                        25, 75, 'UNVERIFIED', 'ForeverDB source bounds', NOW(), NOW())
                """);
        jdbc.update("""
                INSERT INTO sync_execution
                    (id, workflow, dataset_key, trigger_type, correlation_id, status,
                     queued_at, queue_deadline_at, execution_deadline_at)
                VALUES ('00000000-0000-0000-0000-000000000001', 'profession-reference',
                        'GLOBAL', 'MANUAL', 'migration-fixture', 'SUCCEEDED',
                        NOW(), NOW(), NOW())
                """);
        jdbc.update("""
                INSERT INTO profession_reference_stage
                    (execution_id, provider, profession, subject_type, subject_key,
                     display_name, verification_status, provenance, source_observed_at, retrieved_at)
                VALUES ('00000000-0000-0000-0000-000000000001', 'FOREVERDB', 'Mining',
                        'training', 'source-training', 'Source training', 'UNVERIFIED',
                        'ForeverDB attribution', NOW(), NOW())
                """);
    }

    private static void addCorrection(
            JdbcTemplate jdbc, String subjectType, String subjectKey,
            String fieldName, String correctedValue) {
        jdbc.update("""
                INSERT INTO reference_correction
                    (subject_type, subject_key, field_name, corrected_value, precedence,
                     verification_status, created_at, updated_at)
                VALUES (?, ?, ?, ?, 'MANUAL', 'UNVERIFIED', NOW(), NOW())
                """, subjectType, subjectKey, fieldName, correctedValue);
    }

    private static void assertCorrection(
            JdbcTemplate jdbc,
            String subjectType,
            String subjectKey,
            String fieldName,
            String state,
            String profession,
            String correctedValue) {
        assertEquals(state, jdbc.queryForObject("""
                SELECT correction_state FROM reference_correction
                WHERE subject_type = ? AND subject_key = ? AND field_name = ?
                """, String.class, subjectType, subjectKey, fieldName));
        assertEquals(profession, jdbc.queryForObject("""
                SELECT profession FROM reference_correction
                WHERE subject_type = ? AND subject_key = ? AND field_name = ?
                """, String.class, subjectType, subjectKey, fieldName));
        assertEquals(correctedValue, jdbc.queryForObject("""
                SELECT corrected_value FROM reference_correction
                WHERE subject_type = ? AND subject_key = ? AND field_name = ?
                """, String.class, subjectType, subjectKey, fieldName));
        assertEquals("UNVERIFIED", jdbc.queryForObject("""
                SELECT verification_status FROM reference_correction
                WHERE subject_type = ? AND subject_key = ? AND field_name = ?
                """, String.class, subjectType, subjectKey, fieldName));
    }
}

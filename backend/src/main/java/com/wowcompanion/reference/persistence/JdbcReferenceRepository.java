package com.wowcompanion.reference.persistence;

import java.util.List;
import java.util.Map;
import java.time.Instant;
import java.util.UUID;

import com.wowcompanion.reference.application.ProfessionReferencePublication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcReferenceRepository implements ReferenceRepository {
    private final JdbcTemplate jdbc;

    public JdbcReferenceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Map<String, Object>> corrections() {
        return jdbc.queryForList("""
            SELECT subject_type AS "subjectType", subject_key AS "subjectKey",
                   field_name AS "fieldName", corrected_value AS "correctedValue",
                   evidence_note AS "evidenceNote", precedence,
                   verification_status AS "verificationStatus",
                   created_at AS "createdAt", updated_at AS "updatedAt"
            FROM reference_correction ORDER BY subject_type, subject_key, field_name
            """);
    }

    @Override
    public List<Map<String, Object>> professionReference(String profession) {
        return jdbc.queryForList("""
            SELECT profession, subject_type AS "subjectType", subject_key AS "subjectKey",
                   display_name AS "displayName", minimum_skill AS "minimumSkill",
                   rank_cap AS "rankCap", verification_status AS "verificationStatus",
                   provenance, source_observed_at AS "sourceObservedAt",
                   retrieved_at AS "retrievedAt"
            FROM (
                SELECT manual.profession, manual.subject_type, manual.subject_key,
                       manual.display_name, manual.minimum_skill, manual.rank_cap,
                       manual.verification_status, manual.provenance,
                       manual.source_observed_at, manual.retrieved_at
                FROM profession_reference manual
                WHERE (? = '' OR manual.profession = ?)
                UNION ALL
                SELECT source.profession, source.subject_type, source.subject_key,
                       source.display_name, source.minimum_skill, source.rank_cap,
                       source.verification_status, source.provenance,
                       source.source_observed_at, source.retrieved_at
                FROM profession_reference_source source
                WHERE (? = '' OR source.profession = ?)
                  AND NOT EXISTS (
                      SELECT 1 FROM profession_reference manual
                      WHERE manual.profession = source.profession
                        AND manual.subject_type = source.subject_type
                        AND manual.subject_key = source.subject_key
                  )
            ) AS combined
            ORDER BY profession, subject_type, minimum_skill NULLS FIRST
            """, profession, profession, profession, profession);
    }

    @Override
    public void saveCorrection(String subjectType, String subjectKey, String fieldName,
                               String correctedValue, String evidenceNote,
                               String verificationStatus) {
        jdbc.update("""
            INSERT INTO reference_correction
              (subject_type, subject_key, field_name, corrected_value, evidence_note,
               precedence, verification_status, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 'MANUAL', ?, NOW(), NOW())
            ON CONFLICT (subject_type, subject_key, field_name) DO UPDATE
              SET corrected_value = EXCLUDED.corrected_value,
                  evidence_note = EXCLUDED.evidence_note,
                  verification_status = EXCLUDED.verification_status,
                  updated_at = NOW()
            """, subjectType, subjectKey, fieldName, correctedValue, evidenceNote,
                verificationStatus);
    }

    @Override
    public void stage(
            UUID executionId,
            String provider,
            Instant sourceObservedAt,
            Instant retrievedAt,
            List<ProfessionReferencePublication.Entry> entries) {
        jdbc.batchUpdate("""
            INSERT INTO profession_reference_stage
                (execution_id, provider, profession, subject_type, subject_key,
                 display_name, minimum_skill, rank_cap, verification_status,
                 provenance, source_observed_at, retrieved_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, entries, Math.min(500, entries.size()), (statement, entry) -> {
            statement.setObject(1, executionId);
            statement.setString(2, provider);
            statement.setString(3, entry.profession());
            statement.setString(4, entry.subjectType());
            statement.setString(5, entry.subjectKey());
            statement.setString(6, entry.displayName());
            statement.setObject(7, entry.minimumSkill());
            statement.setObject(8, entry.rankCap());
            statement.setString(9, entry.verificationStatus());
            statement.setString(10, entry.provenance());
            statement.setObject(11, sourceObservedAt);
            statement.setObject(12, retrievedAt);
        });
    }

    @Override
    public void publish(ProfessionReferencePublication.Batch batch) {
        Long stagedCount = jdbc.queryForObject("""
                SELECT count(*) FROM profession_reference_stage
                WHERE execution_id = ? AND provider = ?
                """, Long.class, batch.executionId(), batch.provider());
        if (stagedCount == null || stagedCount != batch.entries().size() || stagedCount == 0) {
            throw new IllegalStateException("Profession reference staging is incomplete.");
        }
        jdbc.update("DELETE FROM profession_reference_source WHERE provider = ?", batch.provider());
        jdbc.batchUpdate("""
            INSERT INTO profession_reference_source
                (provider, profession, subject_type, subject_key, display_name,
                 minimum_skill, rank_cap, verification_status, provenance,
                 source_observed_at, retrieved_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (provider, profession, subject_type, subject_key) DO UPDATE
              SET display_name = EXCLUDED.display_name,
                  minimum_skill = EXCLUDED.minimum_skill,
                  rank_cap = EXCLUDED.rank_cap,
                  verification_status = EXCLUDED.verification_status,
                  provenance = EXCLUDED.provenance,
                  source_observed_at = EXCLUDED.source_observed_at,
                  retrieved_at = EXCLUDED.retrieved_at
                """, jdbc.query("""
                    SELECT provider, profession, subject_type, subject_key, display_name,
                           minimum_skill, rank_cap, verification_status, provenance,
                           source_observed_at, retrieved_at
                    FROM profession_reference_stage
                    WHERE execution_id = ? AND provider = ?
                    ORDER BY profession, subject_type, subject_key
                    """, (rs, rowNum) -> new SourceEntry(
                            rs.getString("provider"),
                            rs.getString("profession"),
                            rs.getString("subject_type"),
                            rs.getString("subject_key"),
                            rs.getString("display_name"),
                            (Integer) rs.getObject("minimum_skill"),
                            (Integer) rs.getObject("rank_cap"),
                            rs.getString("verification_status"),
                            rs.getString("provenance"),
                            rs.getTimestamp("source_observed_at").toInstant(),
                            rs.getTimestamp("retrieved_at").toInstant()),
                        batch.executionId(), batch.provider()),
                    Math.min(500, batch.entries().size()), (statement, entry) -> {
                        statement.setString(1, entry.provider());
                        statement.setString(2, entry.profession());
                        statement.setString(3, entry.subjectType());
                        statement.setString(4, entry.subjectKey());
                        statement.setString(5, entry.displayName());
                        statement.setObject(6, entry.minimumSkill());
                        statement.setObject(7, entry.rankCap());
                        statement.setString(8, entry.verificationStatus());
                        statement.setString(9, entry.provenance());
                        statement.setObject(10, entry.sourceObservedAt());
                        statement.setObject(11, entry.retrievedAt());
                    });
            discardStaging(batch.executionId());
        }

        @Override
        public void discardStaging(UUID executionId) {
            jdbc.update("DELETE FROM profession_reference_stage WHERE execution_id = ?", executionId);
        }

        private record SourceEntry(
                String provider,
                String profession,
                String subjectType,
                String subjectKey,
                String displayName,
                Integer minimumSkill,
                Integer rankCap,
                String verificationStatus,
                String provenance,
                Instant sourceObservedAt,
                Instant retrievedAt) {}
}

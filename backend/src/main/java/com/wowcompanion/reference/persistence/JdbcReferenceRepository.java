package com.wowcompanion.reference.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.wowcompanion.reference.application.ProfessionReferencePublication;
import com.wowcompanion.reference.application.ReferenceEffectiveRead;
import com.wowcompanion.shared.application.InvalidRequestException;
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
            SELECT id, profession, subject_type AS "subjectType",
                   context_key AS "contextKey", subject_key AS "subjectKey",
                   field_name AS "fieldName", corrected_value AS "correctedValue",
                   evidence_kind AS "evidenceKind", evidence_url AS "evidenceUrl",
                   evidence_note AS "evidenceNote", precedence, correction_state AS state,
                   resolution_issue AS "resolutionIssue",
                   verification_status AS "verificationStatus",
                   legacy_verification_status AS "legacyVerificationStatus",
                   confirmed_at AS "confirmedAt", created_at AS "createdAt",
                   updated_at AS "updatedAt"
            FROM reference_correction
            ORDER BY correction_state, profession NULLS LAST, subject_type,
                     context_key, subject_key, field_name
            """);
    }

    @Override
    public List<Map<String, Object>> professionReference(String profession) {
        return jdbc.queryForList("""
            SELECT * FROM (
                SELECT profession, subject_type AS "subjectType", context_key AS "contextKey",
                       subject_key AS "subjectKey", display_name AS "displayName",
                       minimum_skill AS "minimumSkill", rank_cap AS "rankCap",
                       eligibility_status AS "eligibilityStatus",
                       verification_status AS "verificationStatus", provenance,
                       source_provider AS "sourceProvider",
                       source_observed_at AS "sourceObservedAt", retrieved_at AS "retrievedAt",
                       'LEGACY' AS "sourceKind"
                FROM profession_reference
                WHERE (? = '' OR profession = ?)
                UNION ALL
                SELECT profession, subject_type AS "subjectType", context_key AS "contextKey",
                       subject_key AS "subjectKey", display_name AS "displayName",
                       minimum_skill AS "minimumSkill", rank_cap AS "rankCap",
                       eligibility_status AS "eligibilityStatus",
                       verification_status AS "verificationStatus", provenance,
                       provider AS "sourceProvider",
                       source_observed_at AS "sourceObservedAt", retrieved_at AS "retrievedAt",
                       'PROVIDER' AS "sourceKind"
                FROM profession_reference_source
                WHERE (? = '' OR profession = ?)
            ) combined
            ORDER BY profession, "subjectType", "contextKey", "subjectKey",
                     CASE WHEN "sourceProvider" = 'FOREVERDB' THEN 0 ELSE 1 END,
                     "sourceKind"
            """, profession, profession, profession, profession);
    }

    @Override
    public boolean referenceSubjectExists(ReferenceEffectiveRead.Identity identity) {
        if ("gathering".equals(identity.subjectType())) {
            return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM profession_reference
                    WHERE profession = ? AND subject_type = ? AND context_key = ? AND subject_key = ?
                    UNION ALL
                    SELECT 1 FROM profession_reference_source
                    WHERE profession = ? AND subject_type = ? AND context_key = ? AND subject_key = ?
                    UNION ALL
                    SELECT 1
                    FROM manual_gathering_assertion assertion
                    JOIN catalog_item item ON item.id = assertion.item_id
                    WHERE assertion.profession = ? AND assertion.activity_key = 'GATHERING'
                      AND item.canonical_id::text = ?
                )
                """, Boolean.class,
                    identity.profession(), identity.subjectType(), identity.contextKey(), identity.subjectKey(),
                    identity.profession(), identity.subjectType(), identity.contextKey(), identity.subjectKey(),
                    identity.profession(), identity.subjectKey()));
        }
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM profession_reference
                WHERE profession = ? AND subject_type = ? AND context_key = ? AND subject_key = ?
                UNION ALL
                SELECT 1 FROM profession_reference_source
                WHERE profession = ? AND subject_type = ? AND context_key = ? AND subject_key = ?
            )
            """, Boolean.class,
                identity.profession(), identity.subjectType(), identity.contextKey(), identity.subjectKey(),
                identity.profession(), identity.subjectType(), identity.contextKey(), identity.subjectKey()));
    }

    @Override
    public Map<String, Object> trainingBounds(ReferenceEffectiveRead.Identity identity) {
        return jdbc.queryForMap("""
            SELECT COALESCE(
                       (SELECT corrected_value::INTEGER FROM reference_correction correction
                        WHERE correction.profession = ? AND correction.subject_type = 'training'
                          AND correction.context_key = ? AND correction.subject_key = ?
                          AND correction.field_name = 'minimumSkill'
                          AND correction.correction_state = 'ACTIVE'),
                       source.minimum_skill) AS "minimumSkill",
                   COALESCE(
                       (SELECT corrected_value::INTEGER FROM reference_correction correction
                        WHERE correction.profession = ? AND correction.subject_type = 'training'
                          AND correction.context_key = ? AND correction.subject_key = ?
                          AND correction.field_name = 'rankCap'
                          AND correction.correction_state = 'ACTIVE'),
                       source.rank_cap) AS "rankCap"
            FROM (SELECT 1) seed
            LEFT JOIN LATERAL (
                SELECT candidate.minimum_skill, candidate.rank_cap
                FROM (
                    SELECT minimum_skill, rank_cap, 1 AS priority
                    FROM profession_reference_source
                    WHERE provider = 'FOREVERDB' AND profession = ? AND subject_type = 'training'
                      AND context_key = ? AND subject_key = ?
                      AND NULLIF(BTRIM(provenance), '') IS NOT NULL
                    UNION ALL
                    SELECT minimum_skill, rank_cap, 0 AS priority
                    FROM profession_reference
                    WHERE source_provider = 'FOREVERDB' AND profession = ? AND subject_type = 'training'
                      AND context_key = ? AND subject_key = ?
                      AND source_observed_at IS NOT NULL AND retrieved_at IS NOT NULL
                      AND NULLIF(BTRIM(provenance), '') IS NOT NULL
                ) candidate
                ORDER BY priority DESC
                LIMIT 1
            ) source ON TRUE
            """,
                identity.profession(), identity.contextKey(), identity.subjectKey(),
                identity.profession(), identity.contextKey(), identity.subjectKey(),
                identity.profession(), identity.contextKey(), identity.subjectKey(),
                identity.profession(), identity.contextKey(), identity.subjectKey());
    }

    @Override
    public List<Map<String, Object>> correctionValues(
            List<ReferenceEffectiveRead.Identity> identities) {
        if (identities.isEmpty()) {
            return List.of();
        }
        String tuples = identities.stream().map(ignored -> "(?, ?, ?, ?)")
                .collect(Collectors.joining(","));
        Object[] args = identities.stream()
                .flatMap(identity -> java.util.stream.Stream.of(
                        identity.profession(), identity.subjectType(),
                        identity.contextKey(), identity.subjectKey()))
                .toArray();
        return jdbc.queryForList("""
            SELECT id, profession, subject_type AS "subjectType",
                   context_key AS "contextKey", subject_key AS "subjectKey",
                   field_name AS "fieldName", corrected_value AS "correctedValue",
                   evidence_kind AS "evidenceKind", evidence_url AS "evidenceUrl",
                   evidence_note AS "evidenceNote",
                   verification_status AS "verificationStatus",
                   confirmed_at AS "confirmedAt"
            FROM reference_correction
            WHERE correction_state = 'ACTIVE'
              AND (profession, subject_type, context_key, subject_key) IN (""" + tuples + ")",
            args);
    }

    @Override
    public Map<String, Object> saveCorrection(
            ReferenceEffectiveRead.Identity identity,
            String fieldName,
            String correctedValue,
            String evidenceKind,
            String evidenceUrl,
            String evidenceNote) {
        jdbc.update("""
            INSERT INTO reference_correction
              (profession, subject_type, context_key, subject_key, field_name,
               corrected_value, evidence_kind, evidence_url, evidence_note, precedence,
               verification_status, correction_state, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'MANUAL', 'UNVERIFIED', 'ACTIVE', NOW(), NOW())
            ON CONFLICT (profession, subject_type, context_key, subject_key, field_name)
                WHERE correction_state = 'ACTIVE' AND profession IS NOT NULL
            DO UPDATE SET corrected_value = EXCLUDED.corrected_value,
                          evidence_kind = EXCLUDED.evidence_kind,
                          evidence_url = EXCLUDED.evidence_url,
                          evidence_note = EXCLUDED.evidence_note,
                          verification_status = 'UNVERIFIED',
                          confirmed_at = NULL,
                          updated_at = NOW()
            """, identity.profession(), identity.subjectType(), identity.contextKey(),
                identity.subjectKey(), fieldName, correctedValue, evidenceKind, evidenceUrl, evidenceNote);
        return jdbc.queryForMap("""
            SELECT id, profession, subject_type AS "subjectType",
                   context_key AS "contextKey", subject_key AS "subjectKey",
                   field_name AS "fieldName", corrected_value AS "correctedValue",
                   evidence_kind AS "evidenceKind", evidence_url AS "evidenceUrl",
                   evidence_note AS "evidenceNote", precedence, correction_state AS state,
                   verification_status AS "verificationStatus", confirmed_at AS "confirmedAt"
            FROM reference_correction
            WHERE profession = ? AND subject_type = ? AND context_key = ?
              AND subject_key = ? AND field_name = ? AND correction_state = 'ACTIVE'
            """, identity.profession(), identity.subjectType(), identity.contextKey(),
                identity.subjectKey(), fieldName);
    }

    @Override
    public Map<String, Object> resolveCorrection(
            long id,
            ReferenceEffectiveRead.Identity identity,
            String fieldName,
            String correctedValue,
            String evidenceKind,
            String evidenceUrl,
            String evidenceNote) {
        int updated = jdbc.update("""
            UPDATE reference_correction
            SET profession = ?, subject_type = ?, context_key = ?, subject_key = ?,
                field_name = ?, corrected_value = ?, evidence_kind = ?, evidence_url = ?, evidence_note = ?,
                precedence = 'MANUAL', verification_status = 'UNVERIFIED',
                correction_state = 'ACTIVE', resolution_issue = NULL, confirmed_at = NULL,
                updated_at = NOW()
            WHERE id = ? AND correction_state IN ('NEEDS_REVIEW', 'ORPHANED')
            """, identity.profession(), identity.subjectType(), identity.contextKey(),
                identity.subjectKey(), fieldName, correctedValue, evidenceKind, evidenceUrl,
                evidenceNote, id);
        if (updated != 1) {
            throw new InvalidRequestException(
                    "CORRECTION_NOT_REVIEWABLE", "The correction is not awaiting resolution.");
        }
        return jdbc.queryForMap("""
            SELECT id, profession, subject_type AS "subjectType",
                   context_key AS "contextKey", subject_key AS "subjectKey",
                   field_name AS "fieldName", corrected_value AS "correctedValue",
                   evidence_kind AS "evidenceKind", evidence_url AS "evidenceUrl",
                   evidence_note AS "evidenceNote", precedence, correction_state AS state,
                   verification_status AS "verificationStatus", confirmed_at AS "confirmedAt"
            FROM reference_correction WHERE id = ?
            """, id);
    }

    @Override
    public void confirmCorrection(long id) {
        requireUpdated(jdbc.update("""
            UPDATE reference_correction
            SET verification_status = 'USER_CONFIRMED', confirmed_at = NOW(), updated_at = NOW()
            WHERE id = ? AND correction_state = 'ACTIVE'
              AND (NULLIF(BTRIM(evidence_note), '') IS NOT NULL
                   OR NULLIF(BTRIM(evidence_url), '') IS NOT NULL)
            """, id), "CORRECTION_NOT_CONFIRMABLE");
    }

    @Override
    public void removeCorrection(long id) {
        requireUpdated(jdbc.update("DELETE FROM reference_correction WHERE id = ?", id),
                "CORRECTION_NOT_FOUND");
    }

    @Override
    public List<Map<String, Object>> gatheringAssertions(String profession) {
        return jdbc.queryForList("""
            SELECT assertion.id, assertion.profession, assertion.activity_key AS "activityKey",
                   item.canonical_id AS "subjectKey", item.name AS "displayName",
                   assertion.minimum_skill AS "minimumSkill",
                   assertion.eligibility_status AS "eligibilityStatus",
                   assertion.verification_status AS "verificationStatus",
                   assertion.evidence_kind AS "evidenceKind",
                   assertion.evidence_url AS "evidenceUrl",
                   assertion.evidence_note AS "evidenceNote",
                   assertion.confirmed_at AS "confirmedAt", assertion.promoted,
                   assertion.provenance, assertion.created_at AS "createdAt",
                   assertion.updated_at AS "updatedAt"
            FROM manual_gathering_assertion assertion
            JOIN catalog_item item ON item.id = assertion.item_id
            WHERE (? = '' OR assertion.profession = ?)
            ORDER BY assertion.profession, item.name, item.canonical_id
            """, profession, profession);
    }

    @Override
    public Map<String, Object> saveGatheringAssertion(
            String profession,
            long canonicalItemId,
            Integer minimumSkill,
            String eligibilityStatus,
            String evidenceKind,
            String evidenceUrl,
            String evidenceNote) {
        jdbc.update("""
            INSERT INTO manual_gathering_assertion
              (profession, activity_key, item_id, minimum_skill, eligibility_status,
               verification_status, promoted, evidence_kind, evidence_url, evidence_note,
               confirmed_at, provenance, created_at, updated_at)
            SELECT ?, 'GATHERING', item.id, ?, ?, 'UNVERIFIED', FALSE, ?, ?, ?,
                   NULL, 'MANUAL_ASSERTION', NOW(), NOW()
            FROM catalog_item item
            WHERE item.canonical_id = ?
            ON CONFLICT (profession, activity_key, item_id)
            DO UPDATE SET minimum_skill = EXCLUDED.minimum_skill,
                          eligibility_status = EXCLUDED.eligibility_status,
                          verification_status = 'UNVERIFIED',
                          promoted = FALSE,
                          evidence_kind = EXCLUDED.evidence_kind,
                          evidence_url = EXCLUDED.evidence_url,
                          evidence_note = EXCLUDED.evidence_note,
                          confirmed_at = NULL,
                          updated_at = NOW()
            """, profession, minimumSkill, eligibilityStatus, evidenceKind, evidenceUrl,
                evidenceNote, canonicalItemId);
        return jdbc.queryForMap("""
            SELECT assertion.id, assertion.profession, item.canonical_id AS "subjectKey",
                   item.name AS "displayName", assertion.minimum_skill AS "minimumSkill",
                   assertion.eligibility_status AS "eligibilityStatus",
                   assertion.verification_status AS "verificationStatus",
                   assertion.evidence_kind AS "evidenceKind",
                   assertion.evidence_url AS "evidenceUrl",
                   assertion.evidence_note AS "evidenceNote",
                   assertion.confirmed_at AS "confirmedAt", assertion.promoted
            FROM manual_gathering_assertion assertion
            JOIN catalog_item item ON item.id = assertion.item_id
            WHERE assertion.profession = ? AND item.canonical_id = ?
            """, profession, canonicalItemId);
    }

    @Override
    public void confirmGatheringAssertion(long id) {
        requireUpdated(jdbc.update("""
            UPDATE manual_gathering_assertion
            SET verification_status = 'USER_CONFIRMED', confirmed_at = NOW(), updated_at = NOW()
            WHERE id = ?
              AND (NULLIF(BTRIM(evidence_note), '') IS NOT NULL
                   OR NULLIF(BTRIM(evidence_url), '') IS NOT NULL)
            """, id), "ASSERTION_NOT_CONFIRMABLE");
    }

    @Override
    public void promoteGatheringAssertion(long id, boolean promoted) {
        requireUpdated(jdbc.update("""
            UPDATE manual_gathering_assertion
            SET promoted = ?, updated_at = NOW()
            WHERE id = ? AND verification_status = 'USER_CONFIRMED'
            """, promoted, id), "ASSERTION_NOT_PROMOTABLE");
    }

    @Override
    public void removeGatheringAssertion(long id) {
        jdbc.update("""
            UPDATE reference_correction correction
            SET correction_state = 'ORPHANED',
                resolution_issue = 'Manual gathering assertion was removed',
                updated_at = NOW()
            FROM manual_gathering_assertion assertion
            JOIN catalog_item item ON item.id = assertion.item_id
            WHERE assertion.id = ?
              AND correction.profession = assertion.profession
              AND correction.subject_type = 'gathering'
              AND correction.context_key = 'activity:GATHERING'
              AND correction.subject_key = item.canonical_id::text
              AND correction.correction_state = 'ACTIVE'
            """, id);
        requireUpdated(jdbc.update("DELETE FROM manual_gathering_assertion WHERE id = ?", id),
                "ASSERTION_NOT_FOUND");
        refreshCorrectionOrphanStates();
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
                (execution_id, provider, profession, subject_type, context_key, subject_key,
                 display_name, minimum_skill, rank_cap, verification_status, eligibility_status,
                 provenance, source_observed_at, retrieved_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, entries, Math.min(500, entries.size()), (statement, entry) -> {
            statement.setObject(1, executionId);
            statement.setString(2, provider);
            statement.setString(3, entry.profession());
            statement.setString(4, entry.subjectType());
            statement.setString(5, entry.contextKey());
            statement.setString(6, entry.subjectKey());
            statement.setString(7, entry.displayName());
            statement.setObject(8, entry.minimumSkill());
            statement.setObject(9, entry.rankCap());
            statement.setString(10, entry.verificationStatus());
            statement.setString(11, entry.eligibilityStatus());
            statement.setString(12, entry.provenance());
            statement.setObject(13, OffsetDateTime.ofInstant(sourceObservedAt, ZoneOffset.UTC));
            statement.setObject(14, OffsetDateTime.ofInstant(retrievedAt, ZoneOffset.UTC));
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
                (provider, profession, subject_type, context_key, subject_key, display_name,
                 minimum_skill, rank_cap, verification_status, eligibility_status, provenance,
                 source_observed_at, retrieved_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, jdbc.query("""
                    SELECT provider, profession, subject_type, context_key, subject_key,
                           display_name, minimum_skill, rank_cap, verification_status,
                           eligibility_status, provenance, source_observed_at, retrieved_at
                    FROM profession_reference_stage
                    WHERE execution_id = ? AND provider = ?
                    ORDER BY profession, subject_type, context_key, subject_key
                    """, (rs, rowNum) -> new SourceEntry(
                            rs.getString("provider"),
                            rs.getString("profession"),
                            rs.getString("subject_type"),
                            rs.getString("context_key"),
                            rs.getString("subject_key"),
                            rs.getString("display_name"),
                            (Integer) rs.getObject("minimum_skill"),
                            (Integer) rs.getObject("rank_cap"),
                            rs.getString("verification_status"),
                            rs.getString("eligibility_status"),
                            rs.getString("provenance"),
                            rs.getTimestamp("source_observed_at").toInstant(),
                            rs.getTimestamp("retrieved_at").toInstant()),
                        batch.executionId(), batch.provider()),
                    Math.min(500, batch.entries().size()), (statement, entry) -> {
                        statement.setString(1, entry.provider());
                        statement.setString(2, entry.profession());
                        statement.setString(3, entry.subjectType());
                        statement.setString(4, entry.contextKey());
                        statement.setString(5, entry.subjectKey());
                        statement.setString(6, entry.displayName());
                        statement.setObject(7, entry.minimumSkill());
                        statement.setObject(8, entry.rankCap());
                        statement.setString(9, entry.verificationStatus());
                        statement.setString(10, entry.eligibilityStatus());
                        statement.setString(11, entry.provenance());
                        statement.setObject(12, OffsetDateTime.ofInstant(
                                entry.sourceObservedAt(), ZoneOffset.UTC));
                        statement.setObject(13, OffsetDateTime.ofInstant(
                                entry.retrievedAt(), ZoneOffset.UTC));
                    });
        refreshCorrectionOrphanStates();
        discardStaging(batch.executionId());
    }

    @Override
    public void discardStaging(UUID executionId) {
        jdbc.update("DELETE FROM profession_reference_stage WHERE execution_id = ?", executionId);
    }

    private void refreshCorrectionOrphanStates() {
        jdbc.update("""
            UPDATE reference_correction correction
            SET correction_state = CASE
                    WHEN EXISTS (
                        SELECT 1 FROM profession_reference manual
                        WHERE manual.profession = correction.profession
                          AND manual.subject_type = correction.subject_type
                          AND manual.context_key = correction.context_key
                          AND manual.subject_key = correction.subject_key
                    ) OR EXISTS (
                        SELECT 1 FROM profession_reference_source source
                        WHERE source.profession = correction.profession
                          AND source.subject_type = correction.subject_type
                          AND source.context_key = correction.context_key
                          AND source.subject_key = correction.subject_key
                    ) OR correction.subject_type = 'gathering' AND EXISTS (
                        SELECT 1 FROM manual_gathering_assertion assertion
                        JOIN catalog_item item ON item.id = assertion.item_id
                        WHERE assertion.profession = correction.profession
                          AND item.canonical_id::text = correction.subject_key
                    ) THEN 'ACTIVE'
                    ELSE 'ORPHANED'
                END,
                resolution_issue = CASE
                    WHEN EXISTS (
                        SELECT 1 FROM profession_reference manual
                        WHERE manual.profession = correction.profession
                          AND manual.subject_type = correction.subject_type
                          AND manual.context_key = correction.context_key
                          AND manual.subject_key = correction.subject_key
                    ) OR EXISTS (
                        SELECT 1 FROM profession_reference_source source
                        WHERE source.profession = correction.profession
                          AND source.subject_type = correction.subject_type
                          AND source.context_key = correction.context_key
                          AND source.subject_key = correction.subject_key
                    ) OR correction.subject_type = 'gathering' AND EXISTS (
                        SELECT 1 FROM manual_gathering_assertion assertion
                        JOIN catalog_item item ON item.id = assertion.item_id
                        WHERE assertion.profession = correction.profession
                          AND item.canonical_id::text = correction.subject_key
                    ) THEN NULL
                    ELSE 'Source refresh removed the reference subject'
                END,
                updated_at = NOW()
            WHERE correction.correction_state IN ('ACTIVE', 'ORPHANED')
              AND correction.subject_type IN ('training', 'gathering')
              AND correction.profession IS NOT NULL
            """);
    }

    private static void requireUpdated(int updated, String code) {
        if (updated != 1) {
            throw new InvalidRequestException(code, "The reference record could not be updated.");
        }
    }

    private record SourceEntry(
            String provider,
            String profession,
            String subjectType,
            String contextKey,
            String subjectKey,
            String displayName,
            Integer minimumSkill,
            Integer rankCap,
            String verificationStatus,
            String eligibilityStatus,
            String provenance,
            Instant sourceObservedAt,
            Instant retrievedAt) {}
}

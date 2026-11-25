package com.wowcompanion.reference.persistence;

import java.util.List;
import java.util.Map;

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
                   provenance
            FROM profession_reference
            WHERE (? = '' OR profession = ?)
            ORDER BY profession, subject_type, minimum_skill NULLS FIRST
            """, profession, profession);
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
}

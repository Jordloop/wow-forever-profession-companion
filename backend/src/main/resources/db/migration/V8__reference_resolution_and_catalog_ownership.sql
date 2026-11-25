WITH source_candidates AS (
    SELECT profession, subject_type, context_key, subject_key,
           'minimumSkill' AS field_name, minimum_skill::BIGINT AS field_value,
           source_observed_at, retrieved_at, provenance, 0 AS source_priority
    FROM profession_reference_source
    WHERE provider = 'FOREVERDB'
      AND NULLIF(BTRIM(provenance), '') IS NOT NULL
      AND source_observed_at IS NOT NULL
      AND retrieved_at IS NOT NULL
      AND source_observed_at <= retrieved_at
      AND subject_type = 'training'
      AND minimum_skill IS NOT NULL
    UNION ALL
    SELECT profession, subject_type, context_key, subject_key,
           'rankCap', rank_cap::BIGINT,
           source_observed_at, retrieved_at, provenance, 0
    FROM profession_reference_source
    WHERE provider = 'FOREVERDB'
      AND NULLIF(BTRIM(provenance), '') IS NOT NULL
      AND source_observed_at IS NOT NULL
      AND retrieved_at IS NOT NULL
      AND source_observed_at <= retrieved_at
      AND subject_type = 'training'
      AND rank_cap IS NOT NULL
    UNION ALL
    SELECT profession, subject_type, context_key, subject_key,
           'minimumSkill', minimum_skill::BIGINT,
           source_observed_at, retrieved_at, provenance, 1
    FROM profession_reference
    WHERE source_provider = 'FOREVERDB'
      AND NULLIF(BTRIM(provenance), '') IS NOT NULL
      AND source_observed_at IS NOT NULL
      AND retrieved_at IS NOT NULL
      AND source_observed_at <= retrieved_at
      AND subject_type = 'training'
      AND minimum_skill IS NOT NULL
    UNION ALL
    SELECT profession, subject_type, context_key, subject_key,
           'rankCap', rank_cap::BIGINT,
           source_observed_at, retrieved_at, provenance, 1
    FROM profession_reference
    WHERE source_provider = 'FOREVERDB'
      AND NULLIF(BTRIM(provenance), '') IS NOT NULL
      AND source_observed_at IS NOT NULL
      AND retrieved_at IS NOT NULL
      AND source_observed_at <= retrieved_at
      AND subject_type = 'training'
      AND rank_cap IS NOT NULL
), ranked_sources AS (
    SELECT *,
           ROW_NUMBER() OVER (
               PARTITION BY profession, subject_type, context_key, subject_key, field_name
               ORDER BY source_priority, source_observed_at DESC, retrieved_at DESC,
                        provenance, field_value
           ) AS field_rank
    FROM source_candidates
), primary_bounds AS (
    SELECT profession, subject_type, context_key, subject_key,
           MAX(field_value) FILTER (
               WHERE field_name = 'minimumSkill' AND field_rank = 1) AS minimum_skill,
           MAX(field_value) FILTER (
               WHERE field_name = 'rankCap' AND field_rank = 1) AS rank_cap
    FROM ranked_sources
    GROUP BY profession, subject_type, context_key, subject_key
), manual_bounds AS (
    SELECT profession, subject_type, context_key, subject_key,
           MAX(corrected_value::BIGINT) FILTER (
               WHERE field_name = 'minimumSkill') AS minimum_skill,
           MAX(corrected_value::BIGINT) FILTER (
               WHERE field_name = 'rankCap') AS rank_cap
    FROM reference_correction
    WHERE correction_state = 'ACTIVE'
      AND subject_type = 'training'
      AND field_name IN ('minimumSkill', 'rankCap')
    GROUP BY profession, subject_type, context_key, subject_key
), invalid_intervals AS (
    SELECT manual.profession, manual.subject_type, manual.context_key, manual.subject_key
    FROM manual_bounds manual
    LEFT JOIN primary_bounds source USING (profession, subject_type, context_key, subject_key)
    WHERE COALESCE(manual.minimum_skill, source.minimum_skill)
        > COALESCE(manual.rank_cap, source.rank_cap)
)
UPDATE reference_correction correction
SET correction_state = 'NEEDS_REVIEW',
    resolution_issue = 'Legacy corrections cross the training interval bounds',
    updated_at = NOW()
FROM invalid_intervals invalid
WHERE correction.profession = invalid.profession
  AND correction.subject_type = invalid.subject_type
  AND correction.context_key = invalid.context_key
  AND correction.subject_key = invalid.subject_key
  AND correction.correction_state = 'ACTIVE'
  AND correction.subject_type = 'training'
  AND correction.field_name IN ('minimumSkill', 'rankCap');

ALTER TABLE manual_gathering_assertion
    ADD COLUMN canonical_item_id BIGINT;

UPDATE manual_gathering_assertion assertion
SET canonical_item_id = item.canonical_id
FROM catalog_item item
WHERE item.id = assertion.item_id;

ALTER TABLE manual_gathering_assertion
    ALTER COLUMN canonical_item_id SET NOT NULL,
    ADD CONSTRAINT manual_gathering_assertion_canonical_item_fk
        FOREIGN KEY (canonical_item_id)
        REFERENCES catalog_item(canonical_id) ON DELETE RESTRICT;

DROP INDEX manual_gathering_assertion_identity_idx;

DO $$
DECLARE
    constraint_name TEXT;
BEGIN
    FOR constraint_name IN
        SELECT conname
        FROM pg_constraint
        WHERE conrelid = 'manual_gathering_assertion'::regclass
          AND contype = 'f'
          AND pg_get_constraintdef(oid) LIKE 'FOREIGN KEY (item_id) REFERENCES catalog_item(id)%'
    LOOP
        EXECUTE format(
            'ALTER TABLE manual_gathering_assertion DROP CONSTRAINT %I',
            constraint_name);
    END LOOP;
END
$$;

ALTER TABLE manual_gathering_assertion
    DROP COLUMN item_id,
    DROP COLUMN promoted;

CREATE UNIQUE INDEX manual_gathering_assertion_identity_idx
    ON manual_gathering_assertion(profession, activity_key, canonical_item_id);

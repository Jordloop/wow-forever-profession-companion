ALTER TABLE reference_correction
    ADD COLUMN profession VARCHAR(32),
    ADD COLUMN context_key VARCHAR(128) NOT NULL DEFAULT '',
    ADD COLUMN correction_state VARCHAR(32) NOT NULL DEFAULT 'NEEDS_REVIEW',
    ADD COLUMN resolution_issue VARCHAR(255),
    ADD COLUMN legacy_verification_status VARCHAR(32),
    ADD COLUMN evidence_kind VARCHAR(32),
    ADD COLUMN evidence_url TEXT,
    ADD COLUMN confirmed_at TIMESTAMP WITH TIME ZONE;

UPDATE reference_correction
SET legacy_verification_status = verification_status,
    evidence_kind = CASE
        WHEN NULLIF(BTRIM(evidence_note), '') IS NOT NULL THEN 'MANUAL_NOTE'
        ELSE NULL
    END;

DO $$
DECLARE
    correction RECORD;
    candidate_count INTEGER;
    candidate_profession VARCHAR(32);
    issue VARCHAR(255);
    numeric_value NUMERIC;
    canonical_item_id BIGINT;
BEGIN
    FOR correction IN
        SELECT id, subject_type, subject_key, field_name, corrected_value,
               precedence, verification_status
        FROM reference_correction
        ORDER BY id
    LOOP
        issue := NULL;
        candidate_count := 0;
        candidate_profession := NULL;

        IF correction.precedence <> 'MANUAL' THEN
            issue := 'Unsupported legacy precedence';
        ELSIF correction.verification_status <> 'UNVERIFIED' THEN
            issue := 'Unsupported legacy verification status';
        ELSIF correction.subject_type = 'training' THEN
            IF correction.field_name IN ('displayName') THEN
                IF correction.corrected_value IS NULL
                        OR BTRIM(correction.corrected_value) = ''
                        OR LENGTH(correction.corrected_value) > 160 THEN
                    issue := 'Invalid legacy displayName value';
                END IF;
            ELSIF correction.field_name IN ('minimumSkill', 'rankCap') THEN
                IF correction.corrected_value IS NULL
                        OR correction.corrected_value !~ '^[0-9]+$' THEN
                    issue := 'Invalid legacy numeric value';
                ELSE
                    numeric_value := correction.corrected_value::NUMERIC;
                    IF numeric_value > 2147483647 THEN
                        issue := 'Legacy numeric value exceeds supported range';
                    END IF;
                END IF;
            ELSE
                issue := 'Unsupported legacy training field';
            END IF;

            IF issue IS NULL THEN
                SELECT COUNT(DISTINCT profession), MIN(profession)
                  INTO candidate_count, candidate_profession
                FROM profession_reference
                WHERE subject_type = 'training'
                  AND subject_key = correction.subject_key;
                IF candidate_count = 0 THEN
                    issue := 'Legacy training subject not found';
                ELSIF candidate_count > 1 THEN
                    issue := 'Ambiguous legacy training profession';
                END IF;
            END IF;
        ELSIF correction.subject_type = 'recipe' THEN
            IF correction.field_name IN ('name') THEN
                IF correction.corrected_value IS NULL
                        OR BTRIM(correction.corrected_value) = ''
                        OR LENGTH(correction.corrected_value) > 160 THEN
                    issue := 'Invalid legacy recipe name';
                END IF;
            ELSIF correction.field_name IN ('learnedSkill', 'outputQuantity', 'outputItemId') THEN
                IF correction.corrected_value IS NULL
                        OR correction.corrected_value !~ '^[0-9]+$' THEN
                    issue := 'Invalid legacy recipe numeric value';
                ELSE
                    numeric_value := correction.corrected_value::NUMERIC;
                    IF correction.field_name = 'outputQuantity'
                            AND (numeric_value = 0 OR numeric_value > 2147483647)
                            OR correction.field_name = 'learnedSkill'
                                AND numeric_value > 2147483647
                            OR correction.field_name = 'outputItemId'
                                AND (numeric_value = 0 OR numeric_value > 9223372036854775807) THEN
                        issue := 'Legacy recipe value outside supported range';
                    ELSIF correction.field_name = 'outputItemId' THEN
                        canonical_item_id := numeric_value::BIGINT;
                        IF NOT EXISTS (
                            SELECT 1 FROM catalog_item
                            WHERE canonical_id = canonical_item_id
                        ) THEN
                            issue := 'Legacy recipe output item not found';
                        END IF;
                    END IF;
                END IF;
            ELSE
                issue := 'Unsupported legacy recipe field';
            END IF;

            IF issue IS NULL THEN
                SELECT COUNT(DISTINCT profession), MIN(profession)
                  INTO candidate_count, candidate_profession
                FROM profession_recipe
                WHERE canonical_id = correction.subject_key;
                IF candidate_count = 0 THEN
                    issue := 'Legacy recipe subject not found';
                ELSIF candidate_count > 1 THEN
                    issue := 'Ambiguous legacy recipe profession';
                END IF;
            END IF;
        ELSE
            issue := 'Unsupported legacy subject type';
        END IF;

        IF issue IS NULL AND candidate_count = 1 THEN
            UPDATE reference_correction
            SET profession = candidate_profession,
                correction_state = 'ACTIVE',
                resolution_issue = NULL,
                verification_status = 'UNVERIFIED'
            WHERE id = correction.id;
        ELSE
            UPDATE reference_correction
            SET correction_state = 'NEEDS_REVIEW',
                resolution_issue = COALESCE(issue, 'Legacy correction identity is unresolved')
            WHERE id = correction.id;
        END IF;
    END LOOP;
END
$$;

ALTER TABLE reference_correction
    ADD CONSTRAINT reference_correction_state_check
        CHECK (correction_state IN ('ACTIVE', 'NEEDS_REVIEW', 'ORPHANED'));

DO $$
DECLARE
    constraint_name TEXT;
BEGIN
    FOR constraint_name IN
        SELECT conname
        FROM pg_constraint
        WHERE conrelid = 'reference_correction'::regclass
          AND contype = 'u'
          AND pg_get_constraintdef(oid)
              = 'UNIQUE (subject_type, subject_key, field_name)'
    LOOP
        EXECUTE format('ALTER TABLE reference_correction DROP CONSTRAINT %I', constraint_name);
    END LOOP;
END
$$;

CREATE UNIQUE INDEX reference_correction_active_identity_idx
    ON reference_correction(profession, subject_type, context_key, subject_key, field_name)
    WHERE correction_state = 'ACTIVE' AND profession IS NOT NULL;

CREATE INDEX reference_correction_review_idx
    ON reference_correction(correction_state, subject_type, subject_key);

ALTER TABLE profession_reference
    ADD COLUMN context_key VARCHAR(128) NOT NULL DEFAULT '',
    ADD COLUMN eligibility_status VARCHAR(32);

ALTER TABLE profession_reference
    DROP CONSTRAINT IF EXISTS profession_reference_profession_subject_type_subject_key_key;

ALTER TABLE profession_reference
    ADD CONSTRAINT profession_reference_context_identity_unique
        UNIQUE (profession, subject_type, context_key, subject_key),
    ADD CONSTRAINT profession_reference_eligibility_check
        CHECK (eligibility_status IS NULL
            OR eligibility_status IN ('ELIGIBLE', 'INELIGIBLE', 'UNKNOWN'));

ALTER TABLE profession_reference_source
    ADD COLUMN context_key VARCHAR(128) NOT NULL DEFAULT '',
    ADD COLUMN eligibility_status VARCHAR(32);

DO $$
DECLARE
    constraint_name TEXT;
BEGIN
    FOR constraint_name IN
        SELECT conname
        FROM pg_constraint
        WHERE conrelid = 'profession_reference_source'::regclass
          AND contype = 'u'
          AND pg_get_constraintdef(oid)
              = 'UNIQUE (provider, profession, subject_type, subject_key)'
    LOOP
        EXECUTE format('ALTER TABLE profession_reference_source DROP CONSTRAINT %I', constraint_name);
    END LOOP;
END
$$;

ALTER TABLE profession_reference_source
    ADD CONSTRAINT profession_reference_source_context_identity_unique
        UNIQUE (provider, profession, subject_type, context_key, subject_key),
    ADD CONSTRAINT profession_reference_source_eligibility_check
        CHECK (eligibility_status IS NULL
            OR eligibility_status IN ('ELIGIBLE', 'INELIGIBLE', 'UNKNOWN'));

ALTER TABLE profession_reference_stage
    ADD COLUMN context_key VARCHAR(128) NOT NULL DEFAULT '',
    ADD COLUMN eligibility_status VARCHAR(32);

DO $$
DECLARE
    constraint_name TEXT;
BEGIN
    FOR constraint_name IN
        SELECT conname
        FROM pg_constraint
        WHERE conrelid = 'profession_reference_stage'::regclass
          AND contype = 'u'
          AND pg_get_constraintdef(oid)
              = 'UNIQUE (execution_id, profession, subject_type, subject_key)'
    LOOP
        EXECUTE format('ALTER TABLE profession_reference_stage DROP CONSTRAINT %I', constraint_name);
    END LOOP;
END
$$;

ALTER TABLE profession_reference_stage
    ADD CONSTRAINT profession_reference_stage_context_identity_unique
        UNIQUE (execution_id, profession, subject_type, context_key, subject_key),
    ADD CONSTRAINT profession_reference_stage_eligibility_check
        CHECK (eligibility_status IS NULL
            OR eligibility_status IN ('ELIGIBLE', 'INELIGIBLE', 'UNKNOWN'));

ALTER TABLE profession_recipe
    ADD COLUMN source_provider VARCHAR(32),
    ADD COLUMN source_observed_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN retrieved_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE recipe_material
    ADD COLUMN verification_status VARCHAR(32) NOT NULL DEFAULT 'UNVERIFIED',
    ADD COLUMN provenance VARCHAR(64),
    ADD COLUMN source_provider VARCHAR(32),
    ADD COLUMN source_observed_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN retrieved_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE reference_correction
    ADD CONSTRAINT reference_correction_status_check
        CHECK (correction_state <> 'ACTIVE'
            OR verification_status IN ('UNVERIFIED', 'USER_CONFIRMED')),
    ADD CONSTRAINT reference_correction_evidence_kind_check
        CHECK (evidence_kind IS NULL
            OR evidence_kind IN ('IN_GAME_OBSERVATION', 'EXTERNAL_REFERENCE', 'MANUAL_NOTE')),
    ADD CONSTRAINT reference_correction_active_value_check
        CHECK (correction_state <> 'ACTIVE' OR corrected_value IS NOT NULL),
    ADD CONSTRAINT reference_correction_confirmation_check
        CHECK (correction_state <> 'ACTIVE' OR verification_status <> 'USER_CONFIRMED'
            OR (confirmed_at IS NOT NULL
                AND (NULLIF(BTRIM(evidence_note), '') IS NOT NULL
                    OR NULLIF(BTRIM(evidence_url), '') IS NOT NULL))),
    ADD CONSTRAINT reference_correction_url_scheme_check
        CHECK (evidence_url IS NULL OR evidence_url ~* '^https?://'),
    ADD CONSTRAINT reference_correction_external_evidence_url_check
        CHECK (evidence_kind <> 'EXTERNAL_REFERENCE' OR evidence_url IS NOT NULL);

CREATE TABLE manual_gathering_assertion (
    id BIGSERIAL PRIMARY KEY,
    profession VARCHAR(32) NOT NULL CHECK (profession IN ('Mining', 'Herbalism')),
    activity_key VARCHAR(32) NOT NULL DEFAULT 'GATHERING'
        CHECK (activity_key = 'GATHERING'),
    item_id BIGINT NOT NULL REFERENCES catalog_item(id) ON DELETE RESTRICT,
    minimum_skill INTEGER CHECK (minimum_skill IS NULL OR minimum_skill >= 0),
    eligibility_status VARCHAR(32) NOT NULL DEFAULT 'UNKNOWN'
        CHECK (eligibility_status IN ('ELIGIBLE', 'INELIGIBLE', 'UNKNOWN')),
    verification_status VARCHAR(32) NOT NULL DEFAULT 'UNVERIFIED'
        CHECK (verification_status IN ('UNVERIFIED', 'USER_CONFIRMED')),
    promoted BOOLEAN NOT NULL DEFAULT FALSE,
    evidence_kind VARCHAR(32)
        CHECK (evidence_kind IN ('IN_GAME_OBSERVATION', 'EXTERNAL_REFERENCE', 'MANUAL_NOTE')),
    evidence_url TEXT,
    evidence_note VARCHAR(500),
    confirmed_at TIMESTAMP WITH TIME ZONE,
    provenance VARCHAR(64) NOT NULL DEFAULT 'MANUAL_ASSERTION',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT manual_gathering_confirmation_check
        CHECK (verification_status <> 'USER_CONFIRMED'
            OR (confirmed_at IS NOT NULL
                AND (NULLIF(BTRIM(evidence_note), '') IS NOT NULL
                    OR NULLIF(BTRIM(evidence_url), '') IS NOT NULL))),
    CONSTRAINT manual_gathering_url_scheme_check
        CHECK (evidence_url IS NULL OR evidence_url ~* '^https?://'),
    CONSTRAINT manual_gathering_external_evidence_url_check
        CHECK (evidence_kind <> 'EXTERNAL_REFERENCE' OR evidence_url IS NOT NULL)
);

CREATE UNIQUE INDEX manual_gathering_assertion_identity_idx
    ON manual_gathering_assertion(profession, activity_key, item_id);

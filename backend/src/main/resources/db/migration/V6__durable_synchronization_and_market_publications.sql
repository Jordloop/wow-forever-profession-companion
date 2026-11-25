ALTER TABLE sync_workflow
    ADD COLUMN dataset_key VARCHAR(128) NOT NULL DEFAULT 'GLOBAL',
    ADD COLUMN last_retrieved_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN last_published_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN content_fingerprint VARCHAR(128),
    ADD COLUMN source_cached BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE sync_workflow
    DROP CONSTRAINT sync_workflow_workflow_key;

ALTER TABLE sync_workflow
    ADD CONSTRAINT sync_workflow_workflow_dataset_key UNIQUE (workflow, dataset_key);

ALTER TABLE catalog_item
    ADD COLUMN source_observed_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN retrieved_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN source_provider VARCHAR(32);

ALTER TABLE profession_reference
    ADD COLUMN source_observed_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN retrieved_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN source_provider VARCHAR(32);

CREATE TABLE profession_reference_source (
    id BIGSERIAL PRIMARY KEY,
    provider VARCHAR(32) NOT NULL,
    profession VARCHAR(32) NOT NULL,
    subject_type VARCHAR(32) NOT NULL,
    subject_key VARCHAR(64) NOT NULL,
    display_name VARCHAR(160) NOT NULL,
    minimum_skill INTEGER,
    rank_cap INTEGER,
    verification_status VARCHAR(32) NOT NULL,
    provenance VARCHAR(64) NOT NULL,
    source_observed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    retrieved_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (provider, profession, subject_type, subject_key)
);

CREATE INDEX profession_reference_source_subject_idx
    ON profession_reference_source(profession, subject_type, subject_key);

CREATE TABLE sync_execution (
    id UUID PRIMARY KEY,
    workflow VARCHAR(64) NOT NULL,
    dataset_key VARCHAR(128) NOT NULL,
    trigger_type VARCHAR(16) NOT NULL,
    provider VARCHAR(32),
    correlation_id VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    phase VARCHAR(32),
    progress_current BIGINT,
    progress_total BIGINT,
    queued_at TIMESTAMP WITH TIME ZONE NOT NULL,
    queue_deadline_at TIMESTAMP WITH TIME ZONE NOT NULL,
    execution_deadline_at TIMESTAMP WITH TIME ZONE NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE,
    completed_at TIMESTAMP WITH TIME ZONE,
    next_attempt_at TIMESTAMP WITH TIME ZONE,
    source_observed_at TIMESTAMP WITH TIME ZONE,
    retrieved_at TIMESTAMP WITH TIME ZONE,
    published_at TIMESTAMP WITH TIME ZONE,
    source_cached BOOLEAN NOT NULL DEFAULT FALSE,
    content_fingerprint VARCHAR(128),
    failure_code VARCHAR(64),
    failure_reason VARCHAR(255),
    retention_after TIMESTAMP WITH TIME ZONE,
    CONSTRAINT sync_execution_trigger_type_check
        CHECK (trigger_type IN ('MANUAL', 'SCHEDULED', 'STARTUP', 'RECOVERY')),
    CONSTRAINT sync_execution_status_check
        CHECK (status IN (
            'QUEUED', 'RUNNING', 'RETRY_WAIT', 'SUCCEEDED', 'UNCHANGED',
            'SUPERSEDED', 'BLOCKED', 'FAILED_PERMANENT',
            'FAILED_RETRY_EXHAUSTED', 'DEFERRED_RATE_LIMIT',
            'INTERRUPTED', 'REJECTED_CAPACITY', 'QUEUE_EXPIRED'
        )),
    CONSTRAINT sync_execution_progress_check
        CHECK ((progress_current IS NULL OR progress_current >= 0)
            AND (progress_total IS NULL OR progress_total >= 0))
);

CREATE UNIQUE INDEX sync_execution_one_active_scope_idx
    ON sync_execution(workflow, dataset_key)
    WHERE status IN ('QUEUED', 'RUNNING', 'RETRY_WAIT');

CREATE INDEX sync_execution_dispatch_idx
    ON sync_execution(status, queued_at);

CREATE INDEX sync_execution_retry_idx
    ON sync_execution(status, next_attempt_at)
    WHERE status = 'RETRY_WAIT';

CREATE INDEX sync_execution_history_idx
    ON sync_execution(workflow, dataset_key, queued_at DESC);

CREATE INDEX sync_execution_retention_idx
    ON sync_execution(retention_after)
    WHERE retention_after IS NOT NULL;

CREATE TABLE profession_reference_stage (
    execution_id UUID NOT NULL REFERENCES sync_execution(id) ON DELETE CASCADE,
    provider VARCHAR(32) NOT NULL,
    profession VARCHAR(32) NOT NULL,
    subject_type VARCHAR(32) NOT NULL,
    subject_key VARCHAR(64) NOT NULL,
    display_name VARCHAR(160) NOT NULL,
    minimum_skill INTEGER,
    rank_cap INTEGER,
    verification_status VARCHAR(32) NOT NULL,
    provenance VARCHAR(64) NOT NULL,
    source_observed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    retrieved_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (execution_id, profession, subject_type, subject_key)
);

CREATE INDEX profession_reference_stage_execution_idx
    ON profession_reference_stage(execution_id);

ALTER TABLE sync_attempt
    ADD COLUMN execution_id UUID REFERENCES sync_execution(id) ON DELETE SET NULL,
    ADD COLUMN attempt_number INTEGER,
    ADD COLUMN provider VARCHAR(32),
    ADD COLUMN retry_after_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN source_observed_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN retrieved_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN failure_code VARCHAR(64),
    ADD COLUMN safe_failure_reason VARCHAR(255),
    ADD CONSTRAINT sync_attempt_attempt_number_check
        CHECK (attempt_number IS NULL OR attempt_number > 0);

CREATE UNIQUE INDEX sync_attempt_execution_number_idx
    ON sync_attempt(execution_id, attempt_number)
    WHERE execution_id IS NOT NULL AND attempt_number IS NOT NULL;

CREATE INDEX sync_attempt_execution_started_idx
    ON sync_attempt(execution_id, started_at DESC)
    WHERE execution_id IS NOT NULL;

ALTER TABLE market_snapshot
    ALTER COLUMN minimum_copper TYPE BIGINT USING minimum_copper::BIGINT,
    ALTER COLUMN median_copper TYPE BIGINT USING median_copper::BIGINT,
    ADD COLUMN listing_count BIGINT,
    ADD COLUMN quantity_weighted_median_copper BIGINT,
    ADD COLUMN maximum_copper BIGINT,
    ADD COLUMN median_method VARCHAR(80) NOT NULL DEFAULT 'UNKNOWN',
    ADD COLUMN supply_complete BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN maximum_verified BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN publication_id UUID;

DO $$
DECLARE
    snapshot_constraint TEXT;
BEGIN
    SELECT conname INTO snapshot_constraint
    FROM pg_constraint
    WHERE conrelid = 'market_snapshot'::regclass
      AND contype = 'u'
      AND pg_get_constraintdef(oid)
          = 'UNIQUE (item_id, region, ruleset, faction, observed_at)';

    IF snapshot_constraint IS NOT NULL THEN
        EXECUTE format('ALTER TABLE market_snapshot DROP CONSTRAINT %I', snapshot_constraint);
    END IF;
END
$$;

ALTER TABLE market_history
    ALTER COLUMN minimum_copper TYPE BIGINT USING minimum_copper::BIGINT,
    ALTER COLUMN median_copper TYPE BIGINT USING median_copper::BIGINT,
    ALTER COLUMN maximum_copper TYPE BIGINT USING maximum_copper::BIGINT,
    ADD COLUMN listing_count BIGINT,
    ADD COLUMN quantity_weighted_median_copper BIGINT,
    ADD COLUMN median_method VARCHAR(80) NOT NULL DEFAULT 'UNKNOWN',
    ADD COLUMN supply_complete BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN maximum_verified BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN source_provider VARCHAR(32),
    ADD COLUMN retrieved_at TIMESTAMP WITH TIME ZONE;

CREATE TABLE market_publication (
    id UUID PRIMARY KEY,
    execution_id UUID NOT NULL UNIQUE REFERENCES sync_execution(id),
    market_key VARCHAR(128) NOT NULL,
    observed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    retrieved_at TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE NOT NULL,
    content_fingerprint VARCHAR(128) NOT NULL,
    source_cached BOOLEAN NOT NULL DEFAULT FALSE,
    provenance VARCHAR(64) NOT NULL,
    coverage_complete BOOLEAN NOT NULL,
    listing_records_supported BOOLEAN NOT NULL,
    listing_count BIGINT,
    total_supply BIGINT,
    supply_complete BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT market_publication_listing_count_check
        CHECK (listing_count IS NULL OR listing_count >= 0),
    CONSTRAINT market_publication_supply_check
        CHECK (total_supply IS NULL OR total_supply >= 0)
);

CREATE INDEX market_publication_market_published_idx
    ON market_publication(market_key, published_at DESC);

CREATE TABLE market_current_publication (
    market_key VARCHAR(128) PRIMARY KEY,
    publication_id UUID NOT NULL UNIQUE REFERENCES market_publication(id),
    changed_at TIMESTAMP WITH TIME ZONE NOT NULL
);

ALTER TABLE market_snapshot
    ADD CONSTRAINT market_snapshot_publication_fk
        FOREIGN KEY (publication_id) REFERENCES market_publication(id),
    ADD CONSTRAINT market_snapshot_listing_count_check
        CHECK (listing_count IS NULL OR listing_count >= 0),
    ADD CONSTRAINT market_snapshot_quantity_median_check
        CHECK (quantity_weighted_median_copper IS NULL OR quantity_weighted_median_copper >= 0),
    ADD CONSTRAINT market_snapshot_maximum_check
        CHECK (maximum_copper IS NULL OR maximum_copper >= 0);

ALTER TABLE market_history
    ADD CONSTRAINT market_history_listing_count_check
        CHECK (listing_count IS NULL OR listing_count >= 0),
    ADD CONSTRAINT market_history_quantity_median_check
        CHECK (quantity_weighted_median_copper IS NULL OR quantity_weighted_median_copper >= 0),
    ADD CONSTRAINT market_history_maximum_check
        CHECK (maximum_copper IS NULL OR maximum_copper >= 0);

CREATE TABLE market_listing (
    id BIGSERIAL PRIMARY KEY,
    market_key VARCHAR(128) NOT NULL,
    publication_id UUID NOT NULL REFERENCES market_publication(id) ON DELETE CASCADE,
    item_id BIGINT NOT NULL REFERENCES catalog_item(id) ON DELETE RESTRICT,
    provider VARCHAR(32) NOT NULL,
    provider_listing_id VARCHAR(128),
    unit_price_copper BIGINT NOT NULL CHECK (unit_price_copper >= 0),
    available_quantity BIGINT CHECK (available_quantity IS NULL OR available_quantity >= 0),
    time_left VARCHAR(32),
    provenance VARCHAR(64) NOT NULL
);

CREATE UNIQUE INDEX market_listing_provider_id_idx
    ON market_listing(publication_id, provider, provider_listing_id)
    WHERE provider_listing_id IS NOT NULL;

CREATE INDEX market_listing_publication_item_idx
    ON market_listing(publication_id, item_id);

CREATE TABLE market_listing_stage (
    execution_id UUID NOT NULL REFERENCES sync_execution(id) ON DELETE CASCADE,
    market_key VARCHAR(128) NOT NULL,
    item_id BIGINT NOT NULL REFERENCES catalog_item(id) ON DELETE RESTRICT,
    provider VARCHAR(32) NOT NULL,
    provider_listing_id VARCHAR(128),
    unit_price_copper BIGINT NOT NULL CHECK (unit_price_copper >= 0),
    available_quantity BIGINT CHECK (available_quantity IS NULL OR available_quantity >= 0),
    time_left VARCHAR(32),
    provenance VARCHAR(64) NOT NULL
);

CREATE UNIQUE INDEX market_listing_stage_provider_id_idx
    ON market_listing_stage(execution_id, provider, provider_listing_id)
    WHERE provider_listing_id IS NOT NULL;

CREATE INDEX market_listing_stage_execution_item_idx
    ON market_listing_stage(execution_id, item_id);

CREATE TABLE market_snapshot_stage (
    execution_id UUID NOT NULL REFERENCES sync_execution(id) ON DELETE CASCADE,
    market_key VARCHAR(128) NOT NULL,
    item_id BIGINT NOT NULL REFERENCES catalog_item(id) ON DELETE RESTRICT,
    observed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    minimum_copper BIGINT,
    listing_weighted_median_copper BIGINT,
    quantity_weighted_median_copper BIGINT,
    maximum_copper BIGINT,
    maximum_verified BOOLEAN NOT NULL DEFAULT FALSE,
    listing_count BIGINT,
    total_supply BIGINT,
    supply_complete BOOLEAN NOT NULL DEFAULT FALSE,
    coverage_complete BOOLEAN NOT NULL,
    median_method VARCHAR(80) NOT NULL,
    provenance VARCHAR(64) NOT NULL,
    PRIMARY KEY (execution_id, item_id),
    CHECK (minimum_copper IS NULL OR minimum_copper >= 0),
    CHECK (listing_weighted_median_copper IS NULL OR listing_weighted_median_copper >= 0),
    CHECK (quantity_weighted_median_copper IS NULL OR quantity_weighted_median_copper >= 0),
    CHECK (maximum_copper IS NULL OR maximum_copper >= 0),
    CHECK (listing_count IS NULL OR listing_count >= 0),
    CHECK (total_supply IS NULL OR total_supply >= 0)
);

ALTER TABLE market_snapshot
    ADD CONSTRAINT market_snapshot_publication_item_unique
        UNIQUE (publication_id, item_id);

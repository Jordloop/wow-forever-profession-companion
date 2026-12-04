CREATE SEQUENCE catalog_item_canonical_id_seq;

SELECT setval(
    'catalog_item_canonical_id_seq',
    COALESCE((SELECT MAX(canonical_id) FROM catalog_item), 0) + 1,
    FALSE);

ALTER TABLE catalog_item
    ALTER COLUMN canonical_id
        SET DEFAULT nextval('catalog_item_canonical_id_seq'),
    ADD COLUMN source_license_metadata JSONB,
    ADD COLUMN vendor_sell_source_provider VARCHAR(32),
    ADD COLUMN vendor_sell_source_observed_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN vendor_sell_retrieved_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN vendor_sell_license_metadata JSONB;

ALTER TABLE profession_reference_source
    ALTER COLUMN source_observed_at DROP NOT NULL,
    ADD COLUMN source_license_metadata JSONB;

ALTER TABLE profession_reference_stage
    ALTER COLUMN source_observed_at DROP NOT NULL,
    ADD COLUMN source_license_metadata JSONB;

ALTER TABLE profession_recipe
    ADD COLUMN source_license_metadata JSONB,
    ADD COLUMN provider_recipe_id VARCHAR(128),
    ADD COLUMN training_requirements JSONB,
    ADD COLUMN source_classification VARCHAR(32),
    ADD COLUMN skill_orange INTEGER,
    ADD COLUMN skill_yellow INTEGER,
    ADD COLUMN skill_green INTEGER,
    ADD COLUMN skill_grey INTEGER,
    ADD COLUMN trade_skill_category VARCHAR(160),
    ADD COLUMN trade_skill_category_parent VARCHAR(160),
    ADD COLUMN output_quantity_min INTEGER,
    ADD COLUMN output_quantity_max INTEGER;

CREATE UNIQUE INDEX profession_recipe_provider_identity_idx
    ON profession_recipe(source_provider, provider_recipe_id)
    WHERE source_provider IS NOT NULL AND provider_recipe_id IS NOT NULL;

ALTER TABLE recipe_material
    ADD COLUMN source_license_metadata JSONB;

ALTER TABLE sync_workflow
    ADD COLUMN transport_record_count BIGINT,
    ADD COLUMN rights_cleared_record_count BIGINT,
    ADD COLUMN usable_record_count BIGINT,
    ADD COLUMN excluded_rights_record_count BIGINT,
    ADD COLUMN excluded_contract_record_count BIGINT,
    ADD CONSTRAINT sync_workflow_coverage_counts_check CHECK (
        (transport_record_count IS NULL OR transport_record_count >= 0)
        AND (rights_cleared_record_count IS NULL OR rights_cleared_record_count >= 0)
        AND (usable_record_count IS NULL OR usable_record_count >= 0)
        AND (excluded_rights_record_count IS NULL OR excluded_rights_record_count >= 0)
        AND (excluded_contract_record_count IS NULL OR excluded_contract_record_count >= 0)
    );

ALTER TABLE sync_execution
    ADD COLUMN transport_record_count BIGINT,
    ADD COLUMN rights_cleared_record_count BIGINT,
    ADD COLUMN usable_record_count BIGINT,
    ADD COLUMN excluded_rights_record_count BIGINT,
    ADD COLUMN excluded_contract_record_count BIGINT,
    ADD CONSTRAINT sync_execution_coverage_counts_check CHECK (
        (transport_record_count IS NULL OR transport_record_count >= 0)
        AND (rights_cleared_record_count IS NULL OR rights_cleared_record_count >= 0)
        AND (usable_record_count IS NULL OR usable_record_count >= 0)
        AND (excluded_rights_record_count IS NULL OR excluded_rights_record_count >= 0)
        AND (excluded_contract_record_count IS NULL OR excluded_contract_record_count >= 0)
    );

CREATE TABLE foreverdb_request_budget (
    singleton_id SMALLINT PRIMARY KEY CHECK (singleton_id = 1),
    quota_date DATE NOT NULL,
    request_count INTEGER NOT NULL CHECK (request_count BETWEEN 1 AND 5000)
);

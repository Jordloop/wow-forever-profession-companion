ALTER TABLE market_publication
    ADD COLUMN source_fingerprint VARCHAR(64),
    ADD COLUMN source_item_count BIGINT,
    ADD COLUMN mapped_item_count BIGINT,
    ADD CONSTRAINT market_mapping_coverage_valid CHECK (
        (source_fingerprint IS NULL AND source_item_count IS NULL AND mapped_item_count IS NULL)
        OR (source_fingerprint IS NOT NULL AND source_item_count IS NOT NULL
            AND mapped_item_count IS NOT NULL AND source_item_count >= 0
            AND mapped_item_count >= 0 AND mapped_item_count <= source_item_count)
    );

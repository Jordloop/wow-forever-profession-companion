ALTER TABLE market_publication ADD COLUMN source_provider VARCHAR(32);
UPDATE market_publication publication SET source_provider = COALESCE(execution.provider, 'UNKNOWN')
FROM sync_execution execution WHERE execution.id = publication.execution_id;
ALTER TABLE market_publication ALTER COLUMN source_provider SET NOT NULL;
ALTER TABLE market_publication DROP CONSTRAINT market_publication_execution_id_fkey;

CREATE TABLE market_identity_diagnostic (
    publication_id UUID NOT NULL REFERENCES market_publication(id) ON DELETE CASCADE,
    provider_item_id BIGINT NOT NULL,
    provider_name TEXT,
    canonical_item_id BIGINT,
    catalog_name TEXT,
    candidate_canonical_item_id BIGINT,
    candidate_name TEXT,
    status VARCHAR(40) NOT NULL,
    PRIMARY KEY (publication_id, provider_item_id)
);

INSERT INTO market_identity_diagnostic
    (publication_id, provider_item_id, provider_name, canonical_item_id, catalog_name,
     candidate_canonical_item_id, candidate_name, status)
SELECT publication.id, diagnostic.provider_item_id, diagnostic.provider_name,
       diagnostic.canonical_item_id, diagnostic.catalog_name,
       diagnostic.candidate_canonical_item_id, diagnostic.candidate_name, diagnostic.status
FROM market_publication publication
JOIN tk_identity_diagnostic diagnostic ON diagnostic.execution_id = publication.execution_id
WHERE publication.source_provider = 'TK';

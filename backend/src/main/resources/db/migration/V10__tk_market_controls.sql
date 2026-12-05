CREATE TABLE tk_market_poll (
    market_key VARCHAR(128) PRIMARY KEY,
    last_requested_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE tk_provider_cooldown (
    singleton_id SMALLINT PRIMARY KEY CHECK (singleton_id = 1),
    retry_after TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE tk_history_cache (
    market_key VARCHAR(128) NOT NULL,
    item_id BIGINT NOT NULL REFERENCES catalog_item(id) ON DELETE CASCADE,
    provider_item_id BIGINT NOT NULL CHECK (provider_item_id > 0),
    checked_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (market_key, item_id)
);

CREATE INDEX tk_history_cache_checked_idx ON tk_history_cache (checked_at);
CREATE INDEX tk_market_history_retention_idx ON market_history (observed_at, id)
    WHERE source_provider = 'TK';

CREATE FUNCTION tk_history_logical_size(history market_history) RETURNS BIGINT
LANGUAGE SQL IMMUTABLE AS $$
    SELECT 128::BIGINT
        + COALESCE(octet_length(history.region), 0)
        + COALESCE(octet_length(history.ruleset), 0)
        + COALESCE(octet_length(history.faction), 0)
        + COALESCE(octet_length(history.provenance), 0)
        + COALESCE(octet_length(history.median_method), 0)
$$;

CREATE TABLE tk_history_budget (
    singleton_id SMALLINT PRIMARY KEY CHECK (singleton_id = 1),
    logical_bytes BIGINT NOT NULL CHECK (logical_bytes >= 0)
);

INSERT INTO tk_history_budget (singleton_id, logical_bytes)
SELECT 1, COALESCE(SUM(tk_history_logical_size(history)), 0)
FROM market_history history WHERE history.source_provider = 'TK';

CREATE FUNCTION tk_history_budget_change() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
DECLARE
    change BIGINT := 0;
BEGIN
    IF TG_OP <> 'INSERT' AND OLD.source_provider = 'TK' THEN
        change := change - tk_history_logical_size(OLD);
    END IF;
    IF TG_OP <> 'DELETE' AND NEW.source_provider = 'TK' THEN
        change := change + tk_history_logical_size(NEW);
    END IF;
    IF change <> 0 THEN
        UPDATE tk_history_budget SET logical_bytes = logical_bytes + change WHERE singleton_id = 1;
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER tk_history_budget_change_trigger
AFTER INSERT OR UPDATE OR DELETE ON market_history
FOR EACH ROW EXECUTE FUNCTION tk_history_budget_change();

CREATE TABLE tk_identity_diagnostic (
    execution_id UUID NOT NULL REFERENCES sync_execution(id) ON DELETE CASCADE,
    provider_item_id BIGINT NOT NULL CHECK (provider_item_id > 0),
    provider_name TEXT,
    canonical_item_id BIGINT,
    catalog_name TEXT,
    candidate_canonical_item_id BIGINT,
    candidate_name TEXT,
    status VARCHAR(40) NOT NULL,
    PRIMARY KEY (execution_id, provider_item_id)
);

CREATE TABLE tk_identity_coverage (
    execution_id UUID PRIMARY KEY REFERENCES sync_execution(id) ON DELETE CASCADE,
    total_items BIGINT NOT NULL CHECK (total_items >= 0),
    resolved_items BIGINT NOT NULL CHECK (resolved_items >= 0 AND resolved_items <= total_items)
);

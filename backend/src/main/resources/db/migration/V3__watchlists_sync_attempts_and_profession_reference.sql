CREATE TABLE market_watchlist (
    item_id BIGINT PRIMARY KEY REFERENCES catalog_item(id) ON DELETE CASCADE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE TABLE sync_attempt (
    id BIGSERIAL PRIMARY KEY,
    workflow VARCHAR(64) NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at TIMESTAMP WITH TIME ZONE,
    status VARCHAR(32) NOT NULL,
    failure_reason VARCHAR(255),
    fixture_backed BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE INDEX sync_attempt_workflow_started_idx
    ON sync_attempt(workflow, started_at DESC);

CREATE TABLE profession_reference (
    id BIGSERIAL PRIMARY KEY,
    profession VARCHAR(32) NOT NULL,
    subject_type VARCHAR(32) NOT NULL,
    subject_key VARCHAR(64) NOT NULL,
    display_name VARCHAR(160) NOT NULL,
    minimum_skill INTEGER,
    rank_cap INTEGER,
    verification_status VARCHAR(32) NOT NULL DEFAULT 'UNVERIFIED',
    provenance VARCHAR(64) NOT NULL,
    UNIQUE (profession, subject_type, subject_key)
);

INSERT INTO profession_reference
    (profession, subject_type, subject_key, display_name, minimum_skill, rank_cap, verification_status, provenance)
VALUES
    ('Mining', 'training', 'apprentice', 'Apprentice Mining', 1, 75, 'POC_VERIFIED', 'Forever Guide POC fixture'),
    ('Mining', 'training', 'journeyman', 'Journeyman Mining', 50, 150, 'POC_VERIFIED', 'Forever Guide POC fixture'),
    ('Mining', 'training', 'expert', 'Expert Mining', 125, 225, 'POC_VERIFIED', 'Forever Guide POC fixture'),
    ('Mining', 'training', 'artisan', 'Artisan Mining', 200, 300, 'POC_VERIFIED', 'Forever Guide POC fixture'),
    ('Herbalism', 'training', 'apprentice', 'Apprentice Herbalism', 1, 75, 'POC_VERIFIED', 'Forever Guide POC fixture'),
    ('Herbalism', 'training', 'journeyman', 'Journeyman Herbalism', 50, 150, 'POC_VERIFIED', 'Forever Guide POC fixture'),
    ('Herbalism', 'training', 'expert', 'Expert Herbalism', 125, 225, 'POC_VERIFIED', 'Forever Guide POC fixture'),
    ('Herbalism', 'training', 'artisan', 'Artisan Herbalism', 200, 300, 'POC_VERIFIED', 'Forever Guide POC fixture');

INSERT INTO market_watchlist (item_id)
SELECT id FROM catalog_item WHERE canonical_id IN (2770, 2841);

-- Explicit synthetic history: no provider was contacted and no live observation is claimed.
INSERT INTO market_history
    (item_id, region, ruleset, faction, observed_at, minimum_copper, median_copper,
     maximum_copper, supply, provenance)
SELECT
    i.id,
    'US',
    'Normal',
    'Alliance',
    NOW() - (hours.sequence_value * INTERVAL '1 hour'),
    100 + (hours.sequence_value % 7) * 3,
    125 + (hours.sequence_value % 9) * 2,
    NULL,
    3000 + ((167 - hours.sequence_value) % 13) * 100,
    'SYNTHETIC_FIXTURE'
FROM catalog_item i
CROSS JOIN (SELECT generate_series(0, 167) AS sequence_value) AS hours
WHERE i.canonical_id = 2770;

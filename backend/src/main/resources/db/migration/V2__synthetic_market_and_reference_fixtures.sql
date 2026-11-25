-- Domain schema followed by explicitly synthetic fixture data.

CREATE TABLE catalog_item (
    id BIGSERIAL PRIMARY KEY,
    canonical_id BIGINT NOT NULL UNIQUE,
    name VARCHAR(160) NOT NULL,
    vendor_sell_copper INTEGER,
    retrieval_observed_at TIMESTAMP WITH TIME ZONE,
    verification_status VARCHAR(32) NOT NULL DEFAULT 'UNVERIFIED'
);

CREATE TABLE provider_mapping (
    id BIGSERIAL PRIMARY KEY,
    item_id BIGINT NOT NULL REFERENCES catalog_item(id) ON DELETE CASCADE,
    provider VARCHAR(32) NOT NULL,
    provider_item_id VARCHAR(128) NOT NULL,
    UNIQUE (provider, provider_item_id)
);

CREATE TABLE market_snapshot (
    id BIGSERIAL PRIMARY KEY,
    item_id BIGINT NOT NULL REFERENCES catalog_item(id) ON DELETE CASCADE,
    region VARCHAR(16) NOT NULL,
    ruleset VARCHAR(16) NOT NULL,
    faction VARCHAR(16) NOT NULL,
    observed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    retrieved_at TIMESTAMP WITH TIME ZONE NOT NULL,
    minimum_copper INTEGER,
    median_copper INTEGER,
    supply BIGINT,
    provenance VARCHAR(32) NOT NULL,
    UNIQUE (item_id, region, ruleset, faction, observed_at)
);

CREATE TABLE market_history (
    id BIGSERIAL PRIMARY KEY,
    item_id BIGINT NOT NULL REFERENCES catalog_item(id) ON DELETE CASCADE,
    region VARCHAR(16) NOT NULL,
    ruleset VARCHAR(16) NOT NULL,
    faction VARCHAR(16) NOT NULL,
    observed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    minimum_copper INTEGER,
    median_copper INTEGER,
    maximum_copper INTEGER,
    supply BIGINT,
    provenance VARCHAR(32) NOT NULL,
    UNIQUE (item_id, region, ruleset, faction, observed_at)
);

CREATE TABLE sync_workflow (
    id BIGSERIAL PRIMARY KEY,
    workflow VARCHAR(64) NOT NULL UNIQUE,
    status VARCHAR(32) NOT NULL,
    last_attempt_at TIMESTAMP WITH TIME ZONE,
    last_success_at TIMESTAMP WITH TIME ZONE,
    observed_at TIMESTAMP WITH TIME ZONE,
    next_eligible_at TIMESTAMP WITH TIME ZONE,
    failure_reason VARCHAR(255),
    fixture_backed BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE TABLE character_profile (
    id UUID PRIMARY KEY,
    name VARCHAR(80) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE character_profession (
    id BIGSERIAL PRIMARY KEY,
    character_id UUID NOT NULL REFERENCES character_profile(id) ON DELETE CASCADE,
    profession VARCHAR(32) NOT NULL,
    skill_level INTEGER NOT NULL,
    rank_cap INTEGER,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (character_id, profession)
);

CREATE TABLE inventory_entry (
    id BIGSERIAL PRIMARY KEY,
    character_id UUID NOT NULL REFERENCES character_profile(id) ON DELETE CASCADE,
    item_id BIGINT NOT NULL REFERENCES catalog_item(id) ON DELETE CASCADE,
    quantity INTEGER,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (character_id, item_id)
);

CREATE TABLE character_goal (
    id BIGSERIAL PRIMARY KEY,
    character_id UUID NOT NULL REFERENCES character_profile(id) ON DELETE CASCADE,
    profession VARCHAR(32) NOT NULL,
    target_skill INTEGER NOT NULL,
    strategy VARCHAR(32) NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (character_id, profession)
);

CREATE TABLE profession_recipe (
    id BIGSERIAL PRIMARY KEY,
    canonical_id VARCHAR(64) NOT NULL UNIQUE,
    profession VARCHAR(32) NOT NULL,
    name VARCHAR(160) NOT NULL,
    learned_skill INTEGER,
    output_item_id BIGINT REFERENCES catalog_item(id),
    output_quantity INTEGER,
    verification_status VARCHAR(32) NOT NULL DEFAULT 'UNVERIFIED',
    provenance VARCHAR(64) NOT NULL
);

CREATE TABLE recipe_material (
    id BIGSERIAL PRIMARY KEY,
    recipe_id BIGINT NOT NULL REFERENCES profession_recipe(id) ON DELETE CASCADE,
    item_id BIGINT NOT NULL REFERENCES catalog_item(id),
    quantity INTEGER NOT NULL,
    UNIQUE (recipe_id, item_id)
);

CREATE TABLE reference_correction (
    id BIGSERIAL PRIMARY KEY,
    subject_type VARCHAR(32) NOT NULL,
    subject_key VARCHAR(64) NOT NULL,
    field_name VARCHAR(64) NOT NULL,
    corrected_value VARCHAR(255),
    evidence_note VARCHAR(500),
    precedence VARCHAR(32) NOT NULL DEFAULT 'MANUAL',
    verification_status VARCHAR(32) NOT NULL DEFAULT 'UNVERIFIED',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (subject_type, subject_key, field_name)
);

INSERT INTO catalog_item (canonical_id, name, vendor_sell_copper, retrieval_observed_at, verification_status)
VALUES
    (2770, 'Copper Ore', 5, NOW(), 'POC_VERIFIED'),
    (2771, 'Tin Ore', 25, NOW(), 'POC_VERIFIED'),
    (2840, 'Copper Bar', 10, NOW(), 'POC_VERIFIED'),
    (3576, 'Tin Bar', 35, NOW(), 'POC_VERIFIED'),
    (2841, 'Bronze Bar', 50, NOW(), 'POC_VERIFIED'),
    (3356, 'Kingsblood', 30, NOW(), 'POC_VERIFIED'),
    (3357, 'Liferoot', 75, NOW(), 'POC_VERIFIED');

INSERT INTO provider_mapping (item_id, provider, provider_item_id)
SELECT id, 'BLIZZARD', canonical_id::text FROM catalog_item;

INSERT INTO market_snapshot (item_id, region, ruleset, faction, observed_at, retrieved_at, minimum_copper, median_copper, supply, provenance)
SELECT id, 'US', 'Normal', 'Alliance', NOW() - INTERVAL '24 minutes', NOW(), 109, 140, 3899, 'SYNTHETIC_FIXTURE'
FROM catalog_item WHERE canonical_id = 2770;
INSERT INTO market_snapshot (item_id, region, ruleset, faction, observed_at, retrieved_at, minimum_copper, median_copper, supply, provenance)
SELECT id, 'US', 'Normal', 'Alliance', NOW() - INTERVAL '24 minutes', NOW(), 115, 128, 3213, 'SYNTHETIC_FIXTURE'
FROM catalog_item WHERE canonical_id = 2840;
INSERT INTO market_snapshot (item_id, region, ruleset, faction, observed_at, retrieved_at, minimum_copper, median_copper, supply, provenance)
SELECT id, 'US', 'Normal', 'Alliance', NOW() - INTERVAL '24 minutes', NOW(), 209, 240, 1782, 'SYNTHETIC_FIXTURE'
FROM catalog_item WHERE canonical_id = 2771;
INSERT INTO market_snapshot (item_id, region, ruleset, faction, observed_at, retrieved_at, minimum_copper, median_copper, supply, provenance)
SELECT id, 'US', 'Normal', 'Alliance', NOW() - INTERVAL '24 minutes', NOW(), 190, 191, 5304, 'SYNTHETIC_FIXTURE'
FROM catalog_item WHERE canonical_id = 2841;

INSERT INTO sync_workflow (workflow, status, last_attempt_at, last_success_at, observed_at, next_eligible_at, fixture_backed)
VALUES
    ('catalog', 'FIXTURE_VERIFIED', NOW(), NOW(), NOW(), NULL, TRUE),
    ('current-market', 'FIXTURE_VERIFIED', NOW(), NOW(), NOW() - INTERVAL '24 minutes', NOW() + INTERVAL '1 hour', TRUE),
    ('market-history', 'FIXTURE_ONLY', NOW(), NULL, NULL, NULL, TRUE),
    ('profession-reference', 'FIXTURE_ONLY', NOW(), NULL, NULL, NULL, TRUE);

INSERT INTO profession_recipe (canonical_id, profession, name, learned_skill, output_item_id, output_quantity, verification_status, provenance)
VALUES
    ('MINE_SMELT_COPPER', 'Mining', 'Smelt Copper', 1,
     (SELECT id FROM catalog_item WHERE canonical_id = 2840), 1, 'POC_VERIFIED', 'Blizzard sample fixture'),
    ('MINE_SMELT_TIN', 'Mining', 'Smelt Tin', 65,
     (SELECT id FROM catalog_item WHERE canonical_id = 3576), 1, 'POC_VERIFIED', 'Blizzard sample fixture'),
    ('MINE_SMELT_BRONZE', 'Mining', 'Smelt Bronze', 65,
     (SELECT id FROM catalog_item WHERE canonical_id = 2841), 2, 'POC_VERIFIED', 'Blizzard sample fixture');

INSERT INTO recipe_material (recipe_id, item_id, quantity)
SELECT r.id, i.id, m.quantity
FROM profession_recipe r
JOIN (VALUES
    ('MINE_SMELT_COPPER', 2770, 1),
    ('MINE_SMELT_TIN', 2771, 1),
    ('MINE_SMELT_BRONZE', 2840, 1),
    ('MINE_SMELT_BRONZE', 3576, 1)
) AS m(recipe_key, canonical_id, quantity)
  ON m.recipe_key = r.canonical_id
JOIN catalog_item i ON i.canonical_id = m.canonical_id;

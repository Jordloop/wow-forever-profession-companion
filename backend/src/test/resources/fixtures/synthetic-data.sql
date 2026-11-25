INSERT INTO catalog_item (canonical_id, name, vendor_sell_copper, verification_status)
VALUES
    (2770, 'Copper Ore', 5, 'UNVERIFIED'),
    (2771, 'Tin Ore', 25, 'UNVERIFIED'),
    (2840, 'Copper Bar', 10, 'UNVERIFIED'),
    (3576, 'Tin Bar', 35, 'UNVERIFIED'),
    (2841, 'Bronze Bar', 50, 'UNVERIFIED'),
    (3356, 'Kingsblood', 30, 'UNVERIFIED'),
    (3357, 'Liferoot', 75, 'UNVERIFIED');

INSERT INTO market_snapshot
    (item_id, region, ruleset, faction, observed_at, retrieved_at,
     minimum_copper, median_copper, supply, provenance)
SELECT id, 'US', 'Normal', 'Alliance', TIMESTAMPTZ '2026-11-25 12:00:00+00',
       TIMESTAMPTZ '2026-11-25 12:01:00+00', 109, 140, 3899, 'SYNTHETIC_FIXTURE'
FROM catalog_item WHERE canonical_id = 2770;

INSERT INTO market_snapshot
    (item_id, region, ruleset, faction, observed_at, retrieved_at,
     minimum_copper, median_copper, supply, provenance)
SELECT id, 'US', 'Normal', 'Alliance', TIMESTAMPTZ '2026-11-25 12:00:00+00',
       TIMESTAMPTZ '2026-11-25 12:01:00+00', 115, 128, 3213, 'SYNTHETIC_FIXTURE'
FROM catalog_item WHERE canonical_id = 2840;

INSERT INTO market_snapshot
    (item_id, region, ruleset, faction, observed_at, retrieved_at,
     minimum_copper, median_copper, supply, provenance)
SELECT id, 'US', 'Normal', 'Alliance', TIMESTAMPTZ '2026-11-25 12:00:00+00',
       TIMESTAMPTZ '2026-11-25 12:01:00+00', 209, 240, 1782, 'SYNTHETIC_FIXTURE'
FROM catalog_item WHERE canonical_id = 2771;

INSERT INTO market_snapshot
    (item_id, region, ruleset, faction, observed_at, retrieved_at,
     minimum_copper, median_copper, supply, provenance)
SELECT id, 'US', 'Normal', 'Alliance', TIMESTAMPTZ '2026-11-25 12:00:00+00',
       TIMESTAMPTZ '2026-11-25 12:01:00+00', 190, 191, 5304, 'SYNTHETIC_FIXTURE'
FROM catalog_item WHERE canonical_id = 2841;

INSERT INTO sync_workflow
    (workflow, status, last_attempt_at, last_success_at, observed_at, next_eligible_at, fixture_backed)
VALUES
    ('catalog', 'FIXTURE_VERIFIED', NOW(), NOW(), NOW(), NULL, TRUE),
    ('current-market', 'FIXTURE_VERIFIED', NOW(), NOW(), NOW(), NOW() + INTERVAL '1 hour', TRUE),
    ('market-history', 'FIXTURE_ONLY', NOW(), NULL, NULL, NULL, TRUE),
    ('profession-reference', 'FIXTURE_ONLY', NOW(), NULL, NULL, NULL, TRUE);

INSERT INTO sync_attempt
    (workflow, started_at, completed_at, status, fixture_backed)
VALUES
    ('current-market', TIMESTAMPTZ '2026-11-25 12:01:00+00',
     TIMESTAMPTZ '2026-11-25 12:01:01+00', 'COMPLETED', TRUE);

INSERT INTO profession_recipe
    (canonical_id, profession, name, learned_skill, output_item_id, output_quantity,
     verification_status, provenance)
VALUES
    ('MINE_SMELT_COPPER', 'Mining', 'Smelt Copper', 1,
     (SELECT id FROM catalog_item WHERE canonical_id = 2840), 1, 'UNVERIFIED', 'Test-only synthetic fixture'),
    ('MINE_SMELT_TIN', 'Mining', 'Smelt Tin', 65,
     (SELECT id FROM catalog_item WHERE canonical_id = 3576), 1, 'UNVERIFIED', 'Test-only synthetic fixture'),
    ('MINE_SMELT_BRONZE', 'Mining', 'Smelt Bronze', 65,
     (SELECT id FROM catalog_item WHERE canonical_id = 2841), 2, 'UNVERIFIED', 'Test-only synthetic fixture');

INSERT INTO recipe_material (recipe_id, item_id, quantity)
SELECT recipe.id, item.id, material.quantity
FROM profession_recipe recipe
JOIN (VALUES
    ('MINE_SMELT_COPPER', 2770, 1),
    ('MINE_SMELT_TIN', 2771, 1),
    ('MINE_SMELT_BRONZE', 2840, 1),
    ('MINE_SMELT_BRONZE', 3576, 1)
) AS material(recipe_key, canonical_id, quantity)
  ON material.recipe_key = recipe.canonical_id
JOIN catalog_item item ON item.canonical_id = material.canonical_id;

INSERT INTO profession_reference
    (profession, subject_type, subject_key, display_name, minimum_skill, rank_cap,
     verification_status, provenance)
VALUES
    ('Mining', 'training', 'apprentice', 'Apprentice Mining', 1, 75, 'UNVERIFIED', 'Test-only synthetic fixture'),
    ('Mining', 'training', 'journeyman', 'Journeyman Mining', 50, 150, 'UNVERIFIED', 'Test-only synthetic fixture'),
    ('Mining', 'training', 'expert', 'Expert Mining', 125, 225, 'UNVERIFIED', 'Test-only synthetic fixture'),
    ('Mining', 'training', 'artisan', 'Artisan Mining', 200, 300, 'UNVERIFIED', 'Test-only synthetic fixture'),
    ('Herbalism', 'training', 'apprentice', 'Apprentice Herbalism', 1, 75, 'UNVERIFIED', 'Test-only synthetic fixture'),
    ('Herbalism', 'training', 'journeyman', 'Journeyman Herbalism', 50, 150, 'UNVERIFIED', 'Test-only synthetic fixture'),
    ('Herbalism', 'training', 'expert', 'Expert Herbalism', 125, 225, 'UNVERIFIED', 'Test-only synthetic fixture'),
    ('Herbalism', 'training', 'artisan', 'Artisan Herbalism', 200, 300, 'UNVERIFIED', 'Test-only synthetic fixture');

INSERT INTO market_watchlist (item_id)
SELECT id FROM catalog_item WHERE canonical_id IN (2770, 2841);

INSERT INTO market_history
    (item_id, region, ruleset, faction, observed_at, minimum_copper, median_copper,
     maximum_copper, supply, provenance)
SELECT
    item.id,
    'US',
    'Normal',
    'Alliance',
    TIMESTAMPTZ '2026-11-25 12:00:00+00' - (hours.sequence_value * INTERVAL '1 hour'),
    100 + (hours.sequence_value % 7) * 3,
    125 + (hours.sequence_value % 9) * 2,
    NULL,
    3000 + ((167 - hours.sequence_value) % 13) * 100,
    'SYNTHETIC_FIXTURE'
FROM catalog_item item
CROSS JOIN (SELECT generate_series(0, 167) AS sequence_value) AS hours
WHERE item.canonical_id = 2770;

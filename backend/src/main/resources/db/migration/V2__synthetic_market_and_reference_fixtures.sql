-- Synthetic local fixtures. These are test/reference demonstrations, not live data.

INSERT INTO catalog_item (canonical_id, name, vendor_sell_copper, retrieval_observed_at, verification_status)
VALUES
    (2770, 'Copper Ore', 5, NOW(), 'POC_VERIFIED'),
    (2771, 'Tin Ore', 25, NOW(), 'POC_VERIFIED'),
    (2840, 'Copper Bar', 10, NOW(), 'POC_VERIFIED'),
    (3576, 'Tin Bar', 35, NOW(), 'POC_VERIFIED'),
    (2841, 'Bronze Bar', 50, NOW(), 'POC_VERIFIED'),
    (3356, 'Kingsblood', 30, NOW(), 'POC_VERIFIED'),
    (3357, 'Liferoot', 75, NOW(), 'POC_VERIFIED')
ON CONFLICT (canonical_id) DO NOTHING;

INSERT INTO provider_mapping (item_id, provider, provider_item_id)
SELECT id, 'BLIZZARD', canonical_id::text FROM catalog_item
ON CONFLICT (provider, provider_item_id) DO NOTHING;

INSERT INTO market_snapshot (item_id, region, ruleset, faction, observed_at, retrieved_at, minimum_copper, median_copper, supply, provenance)
SELECT id, 'US', 'Normal', 'Alliance', NOW() - INTERVAL '24 minutes', NOW(), 109, 140, 3899, 'SYNTHETIC_FIXTURE'
FROM catalog_item WHERE canonical_id = 2770
ON CONFLICT DO NOTHING;

INSERT INTO market_snapshot (item_id, region, ruleset, faction, observed_at, retrieved_at, minimum_copper, median_copper, supply, provenance)
SELECT id, 'US', 'Normal', 'Alliance', NOW() - INTERVAL '24 minutes', NOW(), 115, 128, 3213, 'SYNTHETIC_FIXTURE'
FROM catalog_item WHERE canonical_id = 2840
ON CONFLICT DO NOTHING;

INSERT INTO market_snapshot (item_id, region, ruleset, faction, observed_at, retrieved_at, minimum_copper, median_copper, supply, provenance)
SELECT id, 'US', 'Normal', 'Alliance', NOW() - INTERVAL '24 minutes', NOW(), 209, 240, 1782, 'SYNTHETIC_FIXTURE'
FROM catalog_item WHERE canonical_id = 2771
ON CONFLICT DO NOTHING;

INSERT INTO market_snapshot (item_id, region, ruleset, faction, observed_at, retrieved_at, minimum_copper, median_copper, supply, provenance)
SELECT id, 'US', 'Normal', 'Alliance', NOW() - INTERVAL '24 minutes', NOW(), 190, 191, 5304, 'SYNTHETIC_FIXTURE'
FROM catalog_item WHERE canonical_id = 2841
ON CONFLICT DO NOTHING;

INSERT INTO sync_workflow (workflow, status, last_attempt_at, last_success_at, observed_at, next_eligible_at, fixture_backed)
VALUES
    ('catalog', 'FIXTURE_VERIFIED', NOW(), NOW(), NOW(), NULL, TRUE),
    ('current-market', 'FIXTURE_VERIFIED', NOW(), NOW(), NOW() - INTERVAL '24 minutes', NOW() + INTERVAL '1 hour', TRUE),
    ('market-history', 'FIXTURE_ONLY', NOW(), NULL, NULL, NULL, TRUE),
    ('profession-reference', 'FIXTURE_ONLY', NOW(), NULL, NULL, NULL, TRUE)
ON CONFLICT (workflow) DO NOTHING;

INSERT INTO profession_recipe (canonical_id, profession, name, learned_skill, output_item_id, output_quantity, verification_status, provenance)
VALUES
    ('MINE_SMELT_COPPER', 'Mining', 'Smelt Copper', 1,
     (SELECT id FROM catalog_item WHERE canonical_id = 2840), 1, 'POC_VERIFIED', 'Blizzard sample fixture'),
    ('MINE_SMELT_TIN', 'Mining', 'Smelt Tin', 65,
     (SELECT id FROM catalog_item WHERE canonical_id = 3576), 1, 'POC_VERIFIED', 'Blizzard sample fixture'),
    ('MINE_SMELT_BRONZE', 'Mining', 'Smelt Bronze', 65,
     (SELECT id FROM catalog_item WHERE canonical_id = 2841), 2, 'POC_VERIFIED', 'Blizzard sample fixture')
ON CONFLICT (canonical_id) DO NOTHING;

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
JOIN catalog_item i ON i.canonical_id = m.canonical_id
ON CONFLICT DO NOTHING;

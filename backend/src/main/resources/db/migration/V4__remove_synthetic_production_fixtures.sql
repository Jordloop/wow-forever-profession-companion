DELETE FROM market_snapshot
WHERE provenance = 'SYNTHETIC_FIXTURE';

DELETE FROM market_history
WHERE provenance = 'SYNTHETIC_FIXTURE';

DELETE FROM profession_recipe
WHERE provenance = 'Blizzard sample fixture';

DELETE FROM profession_reference
WHERE provenance = 'Forever Guide POC fixture';

DELETE FROM sync_attempt
WHERE fixture_backed = TRUE;

DELETE FROM sync_workflow
WHERE fixture_backed = TRUE;

DELETE FROM market_watchlist watchlist
USING catalog_item item, flyway_schema_history migration
WHERE watchlist.item_id = item.id
  AND item.canonical_id IN (2770, 2841)
  AND migration.version = '3'
  AND migration.success
  AND watchlist.created_at <=
      migration.installed_on + migration.execution_time * INTERVAL '1 millisecond';

UPDATE catalog_item item
SET retrieval_observed_at = NULL,
    verification_status = 'UNVERIFIED',
    vendor_sell_copper = NULL
WHERE item.verification_status = 'POC_VERIFIED'
  AND item.retrieval_observed_at <= (
      SELECT installed_on + execution_time * INTERVAL '1 millisecond'
      FROM flyway_schema_history
      WHERE version = '2'
        AND success
  )
  AND (item.canonical_id, item.name, item.vendor_sell_copper) IN (
      (2770, 'Copper Ore', 5),
      (2771, 'Tin Ore', 25),
      (2840, 'Copper Bar', 10),
      (3576, 'Tin Bar', 35),
      (2841, 'Bronze Bar', 50),
      (3356, 'Kingsblood', 30),
      (3357, 'Liferoot', 75)
  );

DELETE FROM catalog_item item
WHERE item.verification_status = 'UNVERIFIED'
  AND item.retrieval_observed_at IS NULL
  AND (item.canonical_id, item.name, item.vendor_sell_copper) IN (
      (2770, 'Copper Ore', 5),
      (2771, 'Tin Ore', 25),
      (2840, 'Copper Bar', 10),
      (3576, 'Tin Bar', 35),
      (2841, 'Bronze Bar', 50),
      (3356, 'Kingsblood', 30),
      (3357, 'Liferoot', 75)
  )
  AND NOT EXISTS (
      SELECT 1 FROM inventory_entry entry WHERE entry.item_id = item.id
  )
  AND NOT EXISTS (
      SELECT 1 FROM market_watchlist watchlist WHERE watchlist.item_id = item.id
  )
  AND NOT EXISTS (
      SELECT 1 FROM market_snapshot snapshot WHERE snapshot.item_id = item.id
  )
  AND NOT EXISTS (
      SELECT 1 FROM market_history history WHERE history.item_id = item.id
  )
  AND NOT EXISTS (
      SELECT 1 FROM profession_recipe recipe WHERE recipe.output_item_id = item.id
  )
  AND NOT EXISTS (
      SELECT 1 FROM recipe_material material WHERE material.item_id = item.id
  )
  AND NOT EXISTS (
      SELECT 1
      FROM provider_mapping mapping
      WHERE mapping.item_id = item.id
        AND (mapping.provider <> 'BLIZZARD' OR mapping.provider_item_id <> item.canonical_id::text)
  );

DELETE FROM catalog_item item
WHERE item.verification_status = 'UNVERIFIED'
  AND item.retrieval_observed_at IS NULL
  AND (item.canonical_id, item.name) IN (
      (2770, 'Copper Ore'),
      (2771, 'Tin Ore'),
      (2840, 'Copper Bar'),
      (3576, 'Tin Bar'),
      (2841, 'Bronze Bar'),
      (3356, 'Kingsblood'),
      (3357, 'Liferoot')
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

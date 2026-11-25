DELETE FROM reference_correction
WHERE evidence_note = 'Synthetic persistence regression';

DELETE FROM sync_execution
WHERE trigger_type = 'MANUAL'
  AND failure_code = 'PROVIDER_NOT_CONFIGURED';

DELETE FROM sync_workflow
WHERE workflow = 'current-market'
  AND dataset_key = 'US|Normal|Alliance'
  AND status = 'BLOCKED'
  AND failure_reason = 'No provider is configured for this workflow.';

DELETE FROM character_profile
WHERE name IN ('Fixture Character', 'Bulk Rollback Character',
               'CP03 API Unknown', 'CP03 API Recorded');

DELETE FROM sync_attempt
WHERE fixture_backed = TRUE;

DELETE FROM sync_workflow
WHERE fixture_backed = TRUE;

DELETE FROM market_watchlist watchlist
USING catalog_item item
WHERE watchlist.item_id = item.id
  AND item.canonical_id IN (2770, 2841);

DELETE FROM profession_reference
WHERE provenance = 'Test-only synthetic fixture';

DELETE FROM profession_recipe
WHERE provenance = 'Test-only synthetic fixture';

DELETE FROM market_history
WHERE provenance = 'SYNTHETIC_FIXTURE';

DELETE FROM market_snapshot
WHERE provenance = 'SYNTHETIC_FIXTURE';

DELETE FROM catalog_item
WHERE canonical_id IN (2770, 2771, 2840, 3576, 2841, 3356, 3357);

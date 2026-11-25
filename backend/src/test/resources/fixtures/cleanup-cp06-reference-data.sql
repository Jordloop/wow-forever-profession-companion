DELETE FROM reference_correction
WHERE subject_key IN ('CP06_RECIPE', '990000001', '990000002');

DELETE FROM manual_gathering_assertion assertion
USING catalog_item item
WHERE assertion.item_id = item.id
  AND item.canonical_id IN (990000001, 990000002);

DELETE FROM profession_reference_source
WHERE provenance = 'CP06 ForeverDB reference';

DELETE FROM profession_reference
WHERE provenance = 'CP06 ForeverDB reference';

DELETE FROM profession_recipe
WHERE canonical_id = 'CP06_RECIPE';

DELETE FROM catalog_item
WHERE canonical_id IN (990000001, 990000002);

DELETE FROM sync_execution
WHERE correlation_id = 'cp06-reference-refresh';

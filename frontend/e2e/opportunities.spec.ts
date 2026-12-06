import { expect, test } from '@playwright/test';

const marketScope = { region: 'US', ruleset: 'Normal', faction: 'Alliance' };
const amount = (
  value: string | null,
  reasons: string[] = value == null ? ['MARKET_PRICE_UNKNOWN'] : [],
) => ({
  value,
  reasons,
});
const price = {
  unitCopper: 125,
  availability: 'AVAILABLE',
  provenance: 'Synthetic E2E fixture',
  observedAt: '2026-12-05T19:00:00Z',
  retrievedAt: '2026-12-05T19:01:00Z',
  publishedAt: null,
  freshness: 'STALE',
};

function historicalPrice(median: string | null, valid: number, expected: number) {
  return {
    medianHistoricalPriceCopper: amount(median),
    currentPriceCopper: amount('125'),
    currentPriceVsHistoricalPercent: median == null ? null : 13.64,
    validObservationCount: valid,
    expectedObservationCount: expected,
    coveragePercent: (valid / expected) * 100,
    firstObservedHour: valid ? '2026-12-01T10:00:00Z' : null,
    lastObservedHour: valid ? '2026-12-05T10:00:00Z' : null,
    sufficientCoverage: valid >= expected / 2,
    limitations: valid >= expected ? [] : ['HISTORY_COVERAGE_INCOMPLETE'],
  };
}

function historicalProfit(median: string | null, valid: number, expected: number) {
  const period = (sampleCount: number, expectedHours: number) => ({
    medianProfitPerCraft: amount(median),
    percentile25ProfitPerCraft: amount(median),
    percentile75ProfitPerCraft: amount(median),
    currentOutputPriceCopper: amount('200'),
    medianHistoricalOutputPriceCopper: amount('180'),
    currentPriceVsHistoricalPercent: 11.11,
    positiveProfitPeriodPercent: median == null ? null : 70,
    validObservationCount: sampleCount,
    expectedObservationCount: expectedHours,
    coveragePercent: (sampleCount / expectedHours) * 100,
    firstMatchedHour: sampleCount ? '2026-12-01T10:00:00Z' : null,
    lastMatchedHour: sampleCount ? '2026-12-05T10:00:00Z' : null,
    sufficientCoverage: sampleCount >= expectedHours / 2,
    limitations: sampleCount >= expectedHours ? [] : ['HISTORY_COVERAGE_INCOMPLETE'],
  });
  return {
    quantileMethod: 'UTC_HOUR_NEAREST_RANK',
    sevenDay: period(valid, expected),
    thirtyDay: period(median == null ? 0 : 500, 720),
  };
}

function sellVersusProcess(batches: number) {
  const advantage = 86 * batches;
  const amountValue = (value: number) => amount(String(value));
  const proceeds = (perCraft: number, total: number) => ({
    perCraft: amountValue(perCraft),
    singleStackPerCraft: amountValue(perCraft),
    requestedCrafts: amountValue(total),
    singleStackRequestedCrafts: amountValue(total + 25),
    ownedStock: amountValue(total),
    singleStackOwnedStock: amountValue(total + 25),
  });
  return {
    direct: { policy: { saleCutPercent: 5 }, warnings: [] },
    comparison: {
      ownedCraftsAvailable: amount('57'),
      sellingInputs: proceeds(351, 351 * batches),
      processingOutputs: proceeds(437, 437 * batches),
      processingAdvantagePerCraft: amount('86'),
      singleStackProcessingAdvantagePerCraft: amount('86'),
      processingAdvantageRequested: amountValue(advantage),
      singleStackProcessingAdvantageRequested: amountValue(advantage + 25),
      processingAdvantageOwnedStock: amount('4902'),
      singleStackProcessingAdvantageOwnedStock: amount('4927'),
    },
    eligibility: 'VERIFIED',
    eligibilityReasons: [],
    skillRequirementsMet: true,
    limitations: ['SALES_PROBABILITY_UNKNOWN', 'REALIZED_PROFIT_UNKNOWN'],
  };
}

function opportunities(url: URL) {
  const profession = url.searchParams.get('profession');
  const scenario = url.searchParams.get('scenario') ?? 'LOWEST_ASK';
  const crafting = [
    {
      rank: 1,
      recipeId: 'TAILOR-1',
      profession: 'Tailoring',
      name: 'Weave Linen Bag',
      outputItemId: 2182,
      eligibility: 'CONDITIONAL',
      eligibilityReasons: ['RECIPE_SKILL_REQUIREMENT_UNVERIFIED'],
      recipeKnowledge: 'UNKNOWN',
      executionStatus: 'CONDITIONAL',
      profitabilityStatus: 'CALCULATED',
      economicProfitPerCraft: amount('100'),
      inventoryCashRequired: amount(null, ['INVENTORY_QUANTITY_UNKNOWN']),
      canUseOwnedMaterials: false,
      ownedMaterialStatus: 'UNKNOWN',
      acquisitionEvaluationStatus: 'NOT_EVALUATED_LIMIT',
      historicalProfitability: historicalProfit('100', 120, 168),
      direct: {
        recipeId: 'TAILOR-1',
        characterId: null,
        batches: 1,
        scenario,
        calculatedAt: '2026-12-05T19:00:00Z',
        marketScope,
        mappingCoverage: null,
        recipe: {
          id: 'TAILOR-1',
          profession: 'Tailoring',
          name: 'Weave Linen Bag',
          learnedSkill: 10,
          outputQuantity: 1,
          outputItemId: 2182,
          outputItemName: 'Linen Bag',
          outputItemSourceProvider: null,
          outputItemSourceObservedAt: null,
          outputItemRetrievedAt: null,
          verificationStatus: 'UNVERIFIED',
          provenance: 'Synthetic E2E fixture',
          effectiveFields: {},
        },
        policy: {
          saleCutPercent: 5,
          feeRounding: 'FLOOR_WHOLE_COPPER',
          feeAggregation: 'PER_OUTPUT_ITEM_FOR_ALL_BATCHES',
          depositLossesIncluded: false,
          priceDisclaimer:
            'Snapshot asking prices are indicative, not guaranteed purchases or sales.',
        },
        warnings: ['MARKET_STALE'],
        reasons: [],
        availability: 'CALCULATED',
        materials: [],
        outputs: [{ itemId: 2182, name: 'Linen Bag', market: price }],
        calculation: {
          materials: [],
          outputs: [{ itemId: 2182, quantity: amount('1') }],
          totalMaterialMarketValue: amount('90'),
          buyAllAcquisitionCost: amount('90'),
          inventoryCashRequired: amount(null, ['INVENTORY_QUANTITY_UNKNOWN']),
          ownedOpportunityCost: amount(null),
          grossOutputValue: amount('200'),
          auctionFee: amount('10'),
          netSaleProceeds: amount('190'),
          economicProfit: amount('100'),
        },
      },
      acquisition: null,
    },
    {
      rank: 2,
      recipeId: 'MINING-1',
      profession: 'Mining',
      name: 'Smelt Bronze',
      outputItemId: 2840,
      eligibility: 'UNKNOWN',
      eligibilityReasons: ['CHARACTER_NOT_SELECTED'],
      recipeKnowledge: 'UNKNOWN',
      executionStatus: 'CONDITIONAL',
      profitabilityStatus: 'INCOMPLETE',
      economicProfitPerCraft: amount(null),
      inventoryCashRequired: amount(null),
      canUseOwnedMaterials: false,
      ownedMaterialStatus: 'UNKNOWN',
      acquisitionEvaluationStatus: 'NOT_EVALUATED_LIMIT',
      historicalProfitability: historicalProfit(null, 0, 720),
      direct: {
        recipeId: 'MINING-1',
        characterId: null,
        batches: 1,
        scenario,
        calculatedAt: '2026-12-05T19:00:00Z',
        marketScope,
        mappingCoverage: null,
        recipe: {
          id: 'MINING-1',
          profession: 'Mining',
          name: 'Smelt Bronze',
          learnedSkill: 25,
          outputQuantity: 1,
          outputItemId: 2840,
          outputItemName: 'Bronze Bar',
          outputItemSourceProvider: null,
          outputItemSourceObservedAt: null,
          outputItemRetrievedAt: null,
          verificationStatus: 'UNVERIFIED',
          provenance: 'Synthetic E2E fixture',
          effectiveFields: {},
        },
        policy: {
          saleCutPercent: 5,
          feeRounding: 'FLOOR_WHOLE_COPPER',
          feeAggregation: 'PER_OUTPUT_ITEM_FOR_ALL_BATCHES',
          depositLossesIncluded: false,
          priceDisclaimer:
            'Snapshot asking prices are indicative, not guaranteed purchases or sales.',
        },
        warnings: ['MARKET_STALE'],
        reasons: ['MARKET_PRICE_UNKNOWN'],
        availability: 'INCOMPLETE',
        materials: [],
        outputs: [],
        calculation: null,
      },
      acquisition: null,
    },
  ].filter((item) => !profession || item.profession === profession);

  return {
    calculatedAt: '2026-12-05T19:00:00Z',
    characterId: null,
    scenario,
    eligibilityFilter: url.searchParams.get('eligibility') ?? 'AVAILABLE',
    marketScope,
    mappingCoverage: {
      marketKey: 'US|Normal|Alliance',
      sourceComplete: false,
      mappingComplete: false,
      totalItems: 100,
      mappedItems: 80,
      unresolvedItems: 20,
      executionId: 'fixture',
      observedAt: '2026-12-05T19:00:00Z',
    },
    availableProfessions: ['Mining', 'Tailoring'],
    candidateLimitReached: true,
    acquisitionEvaluationComplete: false,
    ownedMaterialSearchComplete: false,
    resultsTruncated: true,
    ownedMaterialsOnly: url.searchParams.get('ownedMaterialsOnly') === 'true',
    crafting,
    gathering: [
      {
        rank: 1,
        profession: 'Mining',
        itemId: '2770',
        name: 'Copper Ore',
        eligibility: 'UNKNOWN',
        eligibilityReasons: ['CHARACTER_NOT_SELECTED'],
        minimumSkill: 1,
        characterSkill: null,
        referenceEligibility: 'ELIGIBLE',
        marketPrice: price,
        marketValueStatus: 'ESTIMATED',
        historicalMarketPrice: {
          sevenDay: historicalPrice('100', 120, 168),
          thirtyDay: historicalPrice('110', 500, 720),
        },
        reference: {
          profession: 'Mining',
          subjectType: 'gathering',
          contextKey: 'DEFAULT',
          subjectKey: '2770',
          displayName: 'Copper Ore',
          sourceDisplayName: 'Copper Ore',
          itemSourceProvider: null,
          minimumSkill: 1,
          rankCap: null,
          eligibilityStatus: 'ELIGIBLE',
          verificationStatus: 'FOREVER_VERIFIED',
          provenance: 'Synthetic E2E fixture',
          fields: {},
        },
      },
    ],
    limitations: ['CRAFTING_CANDIDATE_LIMIT_REACHED', 'ACQUISITION_EVALUATION_LIMIT_REACHED'],
    warnings: ['MARKET_STALE', 'MARKET_MAPPING_INCOMPLETE'],
  };
}

test('renders ranked views, scenario filters, and responsive details', async ({ page }) => {
  const requestedScenarios: string[] = [];
  const comparisonBatches: string[] = [];
  await page.route('**/api/v1/opportunities**', async (route) => {
    const url = new URL(route.request().url());
    requestedScenarios.push(url.searchParams.get('scenario') ?? '');
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify(opportunities(url)),
    });
  });
  await page.route('**/api/v1/opportunities/recipes/**/sell-versus-process**', async (route) => {
    const url = new URL(route.request().url());
    const batches = url.searchParams.get('batches') ?? '1';
    comparisonBatches.push(batches);
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify(sellVersusProcess(Number(batches))),
    });
  });
  await page.route('**/api/v1/markets/watchlist', (route) => route.fulfill({ json: [] }));
  await page.route('**/api/v1/markets/2770**', (route) =>
    route.fulfill({
      json: {
        id: 2770,
        name: 'Copper Ore',
        vendorSellCopper: 2,
        minimumCopper: 120,
        medianCopper: 130,
        quantityWeightedMedianCopper: 125,
        supply: 10,
        listingCount: 2,
        observedAt: '2026-12-05T19:00:00Z',
        retrievedAt: '2026-12-05T19:01:00Z',
        provenance: 'Synthetic E2E fixture',
        region: 'US',
        ruleset: 'Normal',
        faction: 'Alliance',
        listingRecordsSupported: false,
      },
    }),
  );
  await page.route('**/api/v1/catalog/items/2770**', (route) =>
    route.fulfill({ json: { id: 2770, name: 'Copper Ore', vendorSellCopper: 2 } }),
  );

  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Opportunities', exact: true })).toBeVisible();
  await expect(page.getByText('This is a partial ranking')).toBeVisible();
  await expect(page.getByRole('cell', { name: 'Incomplete estimate' })).toBeVisible();
  await expect(page.getByText('Not evaluated').first()).toBeVisible();

  const recipeLink = page.getByRole('link', { name: 'View recipe in Professions' });
  await expect(recipeLink).toHaveAttribute('href', /profession=Tailoring.*recipeId=TAILOR-1/);

  await page.getByLabel('Crafting sort').selectOption('PROFIT');
  const rows = page.locator('table[aria-label="Crafting opportunities"] tbody tr');
  await expect(rows.first()).toContainText('Weave Linen Bag');
  await expect(page.locator('th[aria-sort="descending"]')).toContainText(
    'Estimated profit / craft',
  );
  await page.getByRole('button', { name: 'Smelt Bronze', exact: true }).click();
  await expect(page.locator('.detail-panel h2')).toHaveText('Smelt Bronze');
  await page.getByRole('button', { name: 'Weave Linen Bag', exact: true }).click();
  await expect(page.locator('.detail-panel h2')).toHaveText('Weave Linen Bag');
  await expect(page.getByRole('heading', { name: 'Sell inputs or process?' })).toBeVisible();
  await page.getByLabel('Craft quantity').fill('57');
  await expect.poll(() => comparisonBatches.at(-1)).toBe('57');
  await expect(page.locator('.processing-advantage dd').nth(0)).toHaveText('86c');
  await expect(page.locator('.processing-advantage dd').nth(1)).toHaveText('49s 2c');
  await page.getByLabel('Profession filter').selectOption('Tailoring');
  await expect(page.locator('table[aria-label="Crafting opportunities"] tbody tr')).toHaveCount(1);
  await page.getByLabel('Pricing scenario').selectOption('QUANTITY_WEIGHTED_MEDIAN');
  await expect
    .poll(() => requestedScenarios[requestedScenarios.length - 1])
    .toBe('QUANTITY_WEIGHTED_MEDIAN');

  await page.getByRole('button', { name: 'Gathering', exact: true }).click();
  await expect(page.locator('table[aria-label="Gathering opportunities"]')).toBeVisible();
  await expect(page.getByRole('columnheader', { name: 'Current value / unit' })).toBeVisible();
  await page.getByRole('button', { name: 'Copper Ore', exact: true }).click();
  await expect(page.locator('.detail-panel > h2')).toHaveText('Copper Ore');
  await expect(page.getByRole('link', { name: 'View resource in Market' })).toHaveAttribute(
    'href',
    /itemId=2770/,
  );

  await page.setViewportSize({ width: 390, height: 844 });
  const columns = await page.locator('.workspace-grid').evaluate((element) => {
    return getComputedStyle(element).gridTemplateColumns;
  });
  expect(columns.split(' ').length).toBe(1);
  const tableScroll = await page.locator('.table-scroll:visible').evaluate((element) => ({
    contentWidth: element.scrollWidth,
    viewportWidth: element.clientWidth,
  }));
  expect(tableScroll.contentWidth).toBeGreaterThan(tableScroll.viewportWidth);
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth > document.documentElement.clientWidth,
    ),
  ).toBe(false);
});

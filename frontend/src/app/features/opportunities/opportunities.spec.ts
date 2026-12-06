import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  ApiService,
  type AcquisitionPlanView,
  type Character,
  type CraftingOpportunity,
  type HistoricalProfitabilityPeriod,
  type HistoricalMarketPricePeriod,
  type GatheringOpportunity,
  type OpportunitiesResponse,
  type OpportunityAcquisition,
  type ProfitabilityAmount,
  type ProfitabilityMarket,
  type ProfitabilityResponse,
  type SellVersusProcessResponse,
  type ProfessionRecipe,
  type ProfessionReference,
  type OpportunityEligibilityFilter,
} from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { routes } from '../../app.routes';
import { InventoryDrafts } from '../inventory/inventory-drafts';
import { SynchronizationCoordinator } from '../../core/synchronization-coordinator';
import { OpportunitiesPage } from './opportunities';

const marketScope = { region: 'US', ruleset: 'Normal', faction: 'Alliance' };
const amount = (value: string | null, reasons: string[] = []): ProfitabilityAmount => ({
  value,
  reasons,
});
const marketPrice = (freshness: ProfitabilityMarket['freshness']): ProfitabilityMarket => ({
  unitCopper: 125,
  availability: 'AVAILABLE',
  provenance: 'Synthetic unit-test fixture',
  observedAt: '2026-12-05T19:00:00Z',
  retrievedAt: '2026-12-05T19:01:00Z',
  publishedAt: null,
  freshness,
});

function recipe(id: string, profession: string, name: string): ProfessionRecipe {
  return {
    id,
    profession,
    name,
    learnedSkill: 25,
    outputQuantity: 1,
    outputItemId: 2840,
    outputItemName: 'Bronze Bar',
    outputItemSourceProvider: null,
    outputItemSourceObservedAt: '2026-12-01T10:00:00Z',
    outputItemRetrievedAt: '2026-12-01T10:01:00Z',
    verificationStatus: 'UNVERIFIED',
    provenance: 'Synthetic unit-test fixture',
    effectiveFields: {},
  };
}

function estimate(
  recipeId: string,
  profession: string,
  name: string,
  profit: string | null,
  freshness: ProfitabilityMarket['freshness'] = 'FRESH',
): ProfitabilityResponse {
  return {
    recipeId,
    characterId: null,
    batches: 1,
    scenario: 'LOWEST_ASK',
    calculatedAt: '2026-12-05T19:00:00Z',
    marketScope,
    mappingCoverage: null,
    recipe: recipe(recipeId, profession, name),
    policy: {
      saleCutPercent: 5,
      feeRounding: 'FLOOR_WHOLE_COPPER',
      feeAggregation: 'PER_OUTPUT_ITEM_FOR_ALL_BATCHES',
      depositLossesIncluded: false,
      priceDisclaimer: 'Snapshot asking prices are indicative, not guaranteed purchases or sales.',
    },
    warnings: freshness === 'STALE' ? ['MARKET_STALE'] : [],
    reasons: profit === null ? ['MARKET_PRICE_UNKNOWN'] : [],
    availability: profit === null ? 'INCOMPLETE' : 'CALCULATED',
    materials: [
      {
        itemId: 2770,
        name: 'Copper Ore',
        effectiveFields: {},
        market: marketPrice(freshness),
        inventory: { quantity: null, updatedAt: null, freshness: 'UNKNOWN' },
      },
    ],
    outputs: [{ itemId: 2840, market: marketPrice(freshness) }],
    calculation: {
      materials: [
        {
          itemId: 2770,
          required: amount('2'),
          owned: amount(null, ['INVENTORY_QUANTITY_UNKNOWN']),
          additionalNeeded: amount(null, ['INVENTORY_QUANTITY_UNKNOWN']),
        },
      ],
      outputs: [{ itemId: 2840, quantity: amount('1') }],
      totalMaterialMarketValue: amount('80'),
      buyAllAcquisitionCost: amount('80'),
      inventoryCashRequired: amount(null, ['INVENTORY_QUANTITY_UNKNOWN']),
      ownedOpportunityCost: amount(null, ['INVENTORY_QUANTITY_UNKNOWN']),
      grossOutputValue: amount('200'),
      auctionFee: amount('10'),
      netSaleProceeds: amount('190'),
      economicProfit: amount(profit, profit === null ? ['MARKET_PRICE_UNKNOWN'] : []),
    },
  };
}

function sellVersusProcess(recipeId: string, batches: number): SellVersusProcessResponse {
  const proceeds = (perCraft: string, requestedCrafts: string, ownedStock: string) => ({
    perCraft: amount(perCraft),
    singleStackPerCraft: amount(perCraft),
    requestedCrafts: amount(requestedCrafts),
    singleStackRequestedCrafts: amount(requestedCrafts === '20007' ? '19982' : requestedCrafts),
    ownedStock: amount(ownedStock),
    singleStackOwnedStock: amount(ownedStock === '20007' ? '19982' : ownedStock),
  });
  return {
    direct: estimate(recipeId, 'Tailoring', 'Tailoring Shirt', '100'),
    comparison: {
      ownedCraftsAvailable: amount('57'),
      sellingInputs: proceeds('351', String(351 * batches), '20007'),
      processingOutputs: proceeds('437', String(437 * batches), '24909'),
      processingAdvantagePerCraft: amount('86'),
      singleStackProcessingAdvantagePerCraft: amount('86'),
      processingAdvantageRequested: amount(String(86 * batches)),
      singleStackProcessingAdvantageRequested: amount(
        batches === 57 ? '4927' : String(86 * batches),
      ),
      processingAdvantageOwnedStock: amount('4902'),
      singleStackProcessingAdvantageOwnedStock: amount('4927'),
    },
    eligibility: 'CONFIRMED',
    eligibilityReasons: [],
    skillRequirementsMet: true,
    limitations: ['SALES_PROBABILITY_UNKNOWN', 'REALIZED_PROFIT_UNKNOWN'],
  };
}

function conditionalPlan(): AcquisitionPlanView {
  return {
    plan: {
      status: 'CONDITIONAL',
      steps: [
        {
          action: 'CRAFT',
          itemId: 2770,
          name: 'Copper Ore',
          quantity: '2',
          recipeId: 'SMELT-COPPER',
          recipeName: 'Smelt Copper',
          batches: '1',
          produced: '2',
          surplus: '0',
          eligibility: 'CONDITIONAL',
        },
      ],
      surplus: [],
      cashRequired: amount('30'),
      ownedOpportunityCost: amount('0'),
      economicMaterialCost: amount('30'),
      limitations: ['RECIPE_KNOWLEDGE_UNKNOWN'],
    },
    economicProfit: amount('160'),
    cashSavings: amount('50'),
  };
}

function acquisition(conditional: boolean): OpportunityAcquisition {
  return {
    verified: null,
    conditional: conditional ? conditionalPlan() : null,
    items: [],
    references: [],
    limitations: [],
    warnings: [],
    selectionPolicy: 'LOWEST_ECONOMIC_COST_THEN_CASH',
  };
}

function historicalPeriod(
  median: string | null,
  positivePercent: number | null,
  sufficientCoverage: boolean,
  expectedObservationCount: number,
): HistoricalProfitabilityPeriod {
  const validObservationCount = sufficientCoverage ? Math.ceil(expectedObservationCount * 0.7) : 0;
  return {
    medianProfitPerCraft: amount(
      median,
      median == null ? ['HISTORICAL_OBSERVATIONS_UNAVAILABLE'] : [],
    ),
    percentile25ProfitPerCraft: amount(median),
    percentile75ProfitPerCraft: amount(median),
    currentOutputPriceCopper: amount('120'),
    medianHistoricalOutputPriceCopper: amount('100'),
    currentPriceVsHistoricalPercent: 20,
    positiveProfitPeriodPercent: positivePercent,
    validObservationCount,
    expectedObservationCount,
    coveragePercent: sufficientCoverage ? 70 : 0,
    firstMatchedHour: sufficientCoverage ? '2026-12-01T10:00:00Z' : null,
    lastMatchedHour: sufficientCoverage ? '2026-12-05T10:00:00Z' : null,
    sufficientCoverage,
    limitations: sufficientCoverage ? [] : ['INSUFFICIENT_HISTORICAL_COVERAGE'],
  };
}

function historicalEstimate(
  median: string | null,
  positivePercent: number | null,
  sufficientCoverage: boolean,
) {
  return {
    quantileMethod: 'UTC_HOUR_NEAREST_RANK',
    sevenDay: historicalPeriod(median, positivePercent, sufficientCoverage, 168),
    thirtyDay: historicalPeriod(median, positivePercent, sufficientCoverage, 720),
  };
}

function craft(
  rank: number,
  id: string,
  profession: string,
  name: string,
  profit: string | null,
  evaluation: string,
  options: {
    acquisition?: OpportunityAcquisition | null;
    freshness?: ProfitabilityMarket['freshness'];
    history?: {
      medianProfit: string | null;
      positivePercent: number | null;
      sufficientCoverage: boolean;
    };
  } = {},
): CraftingOpportunity {
  return {
    rank,
    recipeId: id,
    profession,
    name,
    outputItemId: 2840,
    eligibility: rank === 1 ? 'CONDITIONAL' : 'UNKNOWN',
    eligibilityReasons:
      rank === 1 ? ['RECIPE_SKILL_REQUIREMENT_UNVERIFIED'] : ['CHARACTER_NOT_SELECTED'],
    recipeKnowledge: 'UNKNOWN',
    executionStatus: 'CONDITIONAL',
    profitabilityStatus: profit == null ? 'INCOMPLETE' : 'CALCULATED',
    economicProfitPerCraft: amount(profit, profit == null ? ['MARKET_PRICE_UNKNOWN'] : []),
    inventoryCashRequired: amount(null, ['INVENTORY_QUANTITY_UNKNOWN']),
    canUseOwnedMaterials: false,
    ownedMaterialStatus: 'UNKNOWN',
    acquisitionEvaluationStatus: evaluation,
    direct: estimate(id, profession, name, profit, options.freshness),
    acquisition: options.acquisition ?? null,
    historicalProfitability: historicalEstimate(
      options.history?.medianProfit ?? null,
      options.history?.positivePercent ?? null,
      options.history?.sufficientCoverage ?? false,
    ),
  };
}

function gatheringOpportunity(
  profession: string,
  itemId: string,
  name: string,
  rank: number,
  freshness: ProfitabilityMarket['freshness'],
): GatheringOpportunity {
  const reference: ProfessionReference = {
    profession,
    subjectType: 'gathering',
    contextKey: 'DEFAULT',
    subjectKey: itemId,
    displayName: name,
    sourceDisplayName: name,
    minimumSkill: 1,
    rankCap: null,
    eligibilityStatus: 'ELIGIBLE',
    verificationStatus: 'VERIFIED',
    provenance: 'Synthetic unit-test fixture',
    fields: {},
  };
  return {
    rank,
    profession,
    itemId,
    name,
    eligibility: 'UNKNOWN',
    eligibilityReasons: ['CHARACTER_NOT_SELECTED'],
    minimumSkill: 1,
    characterSkill: null,
    referenceEligibility: 'ELIGIBLE',
    marketPrice: marketPrice(freshness),
    marketValueStatus: 'ESTIMATED',
    historicalMarketPrice: {
      sevenDay: historicalPricePeriod('100', true, 168),
      thirtyDay: historicalPricePeriod('110', true, 720),
    },
    reference,
  };
}

function historicalPricePeriod(
  median: string | null,
  sufficientCoverage: boolean,
  expectedObservationCount: number,
): HistoricalMarketPricePeriod {
  const validObservationCount = sufficientCoverage ? Math.ceil(expectedObservationCount * 0.7) : 0;
  return {
    medianHistoricalPriceCopper: amount(median),
    currentPriceCopper: amount('125'),
    currentPriceVsHistoricalPercent: median == null ? null : 13.64,
    validObservationCount,
    expectedObservationCount,
    coveragePercent: sufficientCoverage ? 70 : 0,
    firstObservedHour: sufficientCoverage ? '2026-12-01T10:00:00Z' : null,
    lastObservedHour: sufficientCoverage ? '2026-12-05T10:00:00Z' : null,
    sufficientCoverage,
    limitations: sufficientCoverage ? [] : ['INSUFFICIENT_HISTORICAL_COVERAGE'],
  };
}

function response(
  scenario: OpportunitiesResponse['scenario'] = 'LOWEST_ASK',
  characterId: string | null = null,
  ownedMaterialsOnly = false,
  profession: string | null = null,
  eligibilityFilter: OpportunityEligibilityFilter = 'AVAILABLE',
): OpportunitiesResponse {
  let crafting = [
    craft(1, 'TAILOR-1', 'Tailoring', 'Tailoring Shirt', '100', 'EVALUATED', {
      acquisition: acquisition(true),
      history: { medianProfit: '200', positivePercent: 70, sufficientCoverage: true },
    }),
    craft(2, 'MINING-1', 'Mining', 'Smelt Bronze', '50', 'EVALUATED', {
      acquisition: acquisition(false),
      freshness: 'STALE',
      history: { medianProfit: '300', positivePercent: 90, sufficientCoverage: true },
    }),
    craft(3, 'TAILOR-2', 'Tailoring', 'Unpriced Robe', null, 'NOT_EVALUATED_LIMIT'),
  ];
  let gathering = [
    gatheringOpportunity('Mining', '2770', 'Copper Ore', 1, 'STALE'),
    gatheringOpportunity('Herbalism', '2447', 'Peacebloom', 2, 'UNKNOWN'),
  ];
  if (profession) {
    crafting = crafting.filter((item) => item.profession === profession);
    gathering = gathering.filter((item) => item.profession === profession);
  }
  return {
    calculatedAt: '2026-12-05T19:00:00Z',
    characterId,
    scenario,
    eligibilityFilter,
    marketScope,
    mappingCoverage: {
      marketKey: 'US|Normal|Alliance',
      sourceComplete: false,
      mappingComplete: false,
      totalItems: 100,
      mappedItems: 80,
      unresolvedItems: 20,
      executionId: 'market-run',
      observedAt: '2026-12-05T19:00:00Z',
    },
    availableProfessions: ['Herbalism', 'Mining', 'Tailoring'],
    candidateLimitReached: true,
    acquisitionEvaluationComplete: false,
    ownedMaterialSearchComplete: false,
    resultsTruncated: true,
    ownedMaterialsOnly,
    crafting,
    gathering,
    limitations: [
      'CRAFTING_CANDIDATE_LIMIT_REACHED',
      'ACQUISITION_EVALUATION_LIMIT_REACHED',
      'OPPORTUNITIES_EVALUATED_INDEPENDENTLY',
    ],
    warnings: ['MARKET_STALE', 'MARKET_MAPPING_INCOMPLETE'],
  };
}

const liveMarket = {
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
  provenance: 'Synthetic unit-test fixture',
  region: 'US',
  ruleset: 'Normal',
  faction: 'Alliance',
} as const;

describe('OpportunitiesPage', () => {
  let fixture: ComponentFixture<OpportunitiesPage>;
  let context: ApplicationContext;
  const workflows = signal<
    Array<{ workflow: string; datasetKey: string; publishedAt: string | null }>
  >([]);
  let api: {
    opportunities: ReturnType<typeof vi.fn>;
    character: ReturnType<typeof vi.fn>;
    profitability: ReturnType<typeof vi.fn>;
    acquisition: ReturnType<typeof vi.fn>;
    sellVersusProcess: ReturnType<typeof vi.fn>;
    market: ReturnType<typeof vi.fn>;
    item: ReturnType<typeof vi.fn>;
    watchlist: ReturnType<typeof vi.fn>;
    addWatchlist: ReturnType<typeof vi.fn>;
    removeWatchlist: ReturnType<typeof vi.fn>;
  };

  const settle = async () => {
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  };

  beforeEach(async () => {
    localStorage.removeItem('profession-companion.default-character-id');
    context = new ApplicationContext();
    context.selectCharacter(null);
    workflows.set([]);
    api = {
      opportunities: vi.fn(
        (profession, characterId, scenario, _interval, ownedOnly, eligibilityFilter) =>
          of(response(scenario, characterId, ownedOnly, profession, eligibilityFilter)),
      ),
      character: vi.fn(() =>
        of({
          id: 'character-one',
          name: 'Test Character',
          professions: [{ profession: 'Mining', skillLevel: 50, rankCap: 75 }],
          inventory: [{ itemId: 2770, name: 'Copper Ore', quantity: null, updatedAt: null }],
        } satisfies Character),
      ),
      profitability: vi.fn(() => of(estimate('TAILOR-1', 'Tailoring', 'Tailoring Shirt', '100'))),
      acquisition: vi.fn(),
      sellVersusProcess: vi.fn((recipeId, batches) => of(sellVersusProcess(recipeId, batches))),
      market: vi.fn(() => of(liveMarket)),
      item: vi.fn(() => of({ id: 2770, name: 'Copper Ore', vendorSellCopper: 2 })),
      watchlist: vi.fn(() => of([])),
      addWatchlist: vi.fn(() => of({})),
      removeWatchlist: vi.fn(() => of(undefined)),
    };
    await TestBed.configureTestingModule({
      imports: [OpportunitiesPage],
      providers: [
        provideRouter(routes),
        { provide: ApiService, useValue: api },
        { provide: ApplicationContext, useValue: context },
        { provide: InventoryDrafts, useValue: { savedVersionFor: () => 0 } },
        { provide: SynchronizationCoordinator, useValue: { workflows } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(OpportunitiesPage);
    await settle();
  });

  it('renders dynamic professions, partial rankings, and unknown estimates without recalculating economics', () => {
    expect(fixture.nativeElement.textContent).toContain('Tailoring');
    expect(fixture.nativeElement.textContent).toContain('This is a partial ranking');
    expect(fixture.nativeElement.textContent).toContain(
      'Acquisition alternatives were not evaluated',
    );
    expect(fixture.nativeElement.textContent).toContain('Conditional');
    expect(fixture.nativeElement.textContent).toContain('Material acquisition:');
    expect(fixture.nativeElement.textContent).toContain('Incomplete estimate');
    expect(fixture.nativeElement.textContent).toContain(
      'Character skill requirements: Conditional',
    );
    expect(fixture.nativeElement.textContent).toContain('Recipe knowledge is not tracked');
    expect(fixture.nativeElement.textContent).toContain('Character eligibility');
    expect(fixture.nativeElement.textContent).toContain('Current ranking');
    expect(api.profitability).not.toHaveBeenCalled();
    expect(api.acquisition).not.toHaveBeenCalled();
  });

  it('sorts only returned candidates deterministically and filters by profession', async () => {
    const sort = fixture.nativeElement.querySelector(
      'select[aria-label="Crafting sort"]',
    ) as HTMLSelectElement;
    sort.value = 'PROFIT';
    sort.dispatchEvent(new Event('change'));
    await settle();

    let rows = Array.from(
      fixture.nativeElement.querySelectorAll('table[aria-label="Crafting opportunities"] tbody tr'),
    ) as HTMLTableRowElement[];
    expect(rows[0]?.textContent).toContain('Tailoring Shirt');
    expect(rows[1]?.textContent).toContain('Smelt Bronze');
    expect(rows[2]?.textContent).toContain('Unpriced Robe');

    const profitSort = fixture.nativeElement.querySelector(
      'button.sort-button',
    ) as HTMLButtonElement;
    profitSort.click();
    await settle();
    rows = Array.from(
      fixture.nativeElement.querySelectorAll('table[aria-label="Crafting opportunities"] tbody tr'),
    ) as HTMLTableRowElement[];
    expect(rows[0]?.textContent).toContain('Smelt Bronze');
    expect(rows[1]?.textContent).toContain('Tailoring Shirt');
    expect(rows[2]?.textContent).toContain('Unpriced Robe');

    const profession = fixture.nativeElement.querySelector(
      'select[aria-label="Profession filter"]',
    ) as HTMLSelectElement;
    profession.value = 'Tailoring';
    profession.dispatchEvent(new Event('change'));
    await settle();
    expect(api.opportunities).toHaveBeenLastCalledWith(
      'Tailoring',
      null,
      'LOWEST_ASK',
      7,
      false,
      'AVAILABLE',
    );
    expect(fixture.nativeElement.textContent).toContain('Tailoring Shirt');
    expect(fixture.nativeElement.textContent).not.toContain('Smelt Bronze');
  });

  it('sorts historical metrics and labels low-coverage estimates as unreliable', async () => {
    let sort = fixture.nativeElement.querySelector(
      'select[aria-label="Crafting sort"]',
    ) as HTMLSelectElement;
    sort.value = 'HISTORICAL_PROFIT';
    sort.dispatchEvent(new Event('change'));
    await settle();
    let rows = Array.from(
      fixture.nativeElement.querySelectorAll('table[aria-label="Crafting opportunities"] tbody tr'),
    ) as HTMLTableRowElement[];
    expect(rows[0]?.textContent).toContain('Smelt Bronze');
    expect(rows[1]?.textContent).toContain('Tailoring Shirt');
    expect(rows[2]?.textContent).toContain('Unpriced Robe');
    expect(rows[2]?.textContent).toContain('Limited');

    sort = fixture.nativeElement.querySelector(
      'select[aria-label="Crafting sort"]',
    ) as HTMLSelectElement;
    sort.value = 'HISTORICAL_CONSISTENCY';
    sort.dispatchEvent(new Event('change'));
    await settle();
    rows = Array.from(
      fixture.nativeElement.querySelectorAll('table[aria-label="Crafting opportunities"] tbody tr'),
    ) as HTMLTableRowElement[];
    expect(rows[0]?.textContent).toContain('Smelt Bronze');
    expect(rows[1]?.textContent).toContain('Tailoring Shirt');

    const unpriced = rows.find((row) => row.textContent?.includes('Unpriced Robe'));
    (unpriced?.querySelector('button.row-select') as HTMLButtonElement).click();
    await settle();
    expect(fixture.nativeElement.textContent).toContain('Historical estimated profitability');
    expect(fixture.nativeElement.textContent).toContain('Direct-material results');
    expect(fixture.nativeElement.textContent).toContain('Limited baseline');
    expect(fixture.nativeElement.textContent).toContain('No aligned observations');
  });

  it('requests owned-material filtering and refreshes when the character changes', async () => {
    context.selectCharacter('character-one');
    await settle();
    expect(api.opportunities).toHaveBeenLastCalledWith(
      null,
      'character-one',
      'LOWEST_ASK',
      7,
      false,
      'AVAILABLE',
    );
    expect(api.character).toHaveBeenCalledWith('character-one');

    const owned = fixture.nativeElement.querySelector(
      'input[aria-label="Uses owned materials"]',
    ) as HTMLInputElement;
    expect(owned.disabled).toBe(false);
    owned.click();
    await settle();
    expect(api.opportunities).toHaveBeenLastCalledWith(
      null,
      'character-one',
      'LOWEST_ASK',
      7,
      true,
      'AVAILABLE',
    );
    expect(fixture.nativeElement.textContent).toContain('Owned-material search is incomplete');

    const scenario = fixture.nativeElement.querySelector(
      'select[aria-label="Pricing scenario"]',
    ) as HTMLSelectElement;
    scenario.value = 'QUANTITY_WEIGHTED_MEDIAN';
    scenario.dispatchEvent(new Event('change'));
    await settle();
    expect(api.opportunities).toHaveBeenLastCalledWith(
      null,
      'character-one',
      'QUANTITY_WEIGHTED_MEDIAN',
      7,
      true,
      'AVAILABLE',
    );
    const eligibility = fixture.nativeElement.querySelector(
      'select[aria-label="Character eligibility filter"]',
    ) as HTMLSelectElement;
    eligibility.value = 'POTENTIAL';
    eligibility.dispatchEvent(new Event('change'));
    await settle();
    expect(api.opportunities).toHaveBeenLastCalledWith(
      null,
      'character-one',
      'QUANTITY_WEIGHTED_MEDIAN',
      7,
      true,
      'POTENTIAL',
    );
  });

  it('refreshes for a new market publication but not unrelated synchronization updates', async () => {
    const requestCount = api.opportunities.mock.calls.length;
    workflows.set([
      {
        workflow: 'current-market',
        datasetKey: 'US|Normal|Alliance',
        publishedAt: null,
      },
    ]);
    await settle();
    expect(api.opportunities).toHaveBeenCalledTimes(requestCount);

    workflows.set([
      {
        workflow: 'current-market',
        datasetKey: 'US|Normal|Alliance',
        publishedAt: '2026-12-05T20:00:00Z',
      },
    ]);
    await settle();
    expect(api.opportunities).toHaveBeenCalledTimes(requestCount + 1);
  });

  it('distinguishes unevaluated acquisition paths and exposes confirmed record navigation', async () => {
    const activity = fixture.nativeElement.querySelector(
      'tr.selected-row button.row-select',
    ) as HTMLButtonElement;
    activity.click();
    await settle();

    const professionLink = fixture.nativeElement.querySelector(
      'a[href^="/professions?"]',
    ) as HTMLAnchorElement;
    expect(professionLink?.getAttribute('href')).toContain('profession=Tailoring');
    expect(professionLink?.getAttribute('href')).toContain('recipeId=TAILOR-1');
    expect(fixture.nativeElement.textContent).toContain('Estimated economic profit');

    const buyOrCraft = (
      Array.from(fixture.nativeElement.querySelectorAll('button')) as HTMLButtonElement[]
    ).find((button) => button.textContent?.includes('Buy or craft')) as HTMLButtonElement;
    buyOrCraft.click();
    await settle();
    expect(fixture.nativeElement.textContent).toContain('Only a conditional alternative');
    const preview = (
      Array.from(fixture.nativeElement.querySelectorAll('button')) as HTMLButtonElement[]
    ).find((button) =>
      button.textContent?.includes('Preview conditional crafting'),
    ) as HTMLButtonElement;
    preview.click();
    await settle();
    expect(fixture.nativeElement.textContent).toContain('Conditional preview:');

    const incompleteRow = (
      Array.from(fixture.nativeElement.querySelectorAll('tbody tr')) as HTMLTableRowElement[]
    ).find((row) => row.textContent?.includes('Unpriced Robe'));
    (incompleteRow?.querySelector('button.row-select') as HTMLButtonElement).click();
    await settle();
    buyOrCraft.click();
    await settle();
    expect(fixture.nativeElement.textContent).toContain(
      'Acquisition alternatives were not evaluated for this activity',
    );
    expect(api.acquisition).not.toHaveBeenCalled();
  });

  it('shows gathering value, unknown owned quantities, freshness, and contextual links', async () => {
    const gatheringTab = (
      Array.from(fixture.nativeElement.querySelectorAll('.tabs button')) as HTMLButtonElement[]
    ).find((button) => button.textContent?.trim() === 'Gathering') as HTMLButtonElement;
    gatheringTab.click();
    await settle();

    expect(fixture.nativeElement.textContent).toContain('Current value / unit');
    expect(fixture.nativeElement.textContent).toContain('Stale');
    expect(fixture.nativeElement.textContent).toContain('Copper Ore');
    expect(fixture.nativeElement.textContent).toContain('No character is selected');

    context.selectCharacter('character-one');
    await settle();
    expect(fixture.nativeElement.textContent).toContain('Recorded inventory: Unknown');
    expect(fixture.nativeElement.textContent).toContain('View resource in Professions');
    expect(fixture.nativeElement.textContent).toContain('View resource in Market');
    expect(api.market).toHaveBeenCalledWith(2770);
    expect(api.item).toHaveBeenCalledWith(2770);
  });

  it('shows signed historical changes and links gathering materials to processing comparisons', async () => {
    const gatheringTab = (
      Array.from(fixture.nativeElement.querySelectorAll('.tabs button')) as HTMLButtonElement[]
    ).find((button) => button.textContent?.trim() === 'Gathering') as HTMLButtonElement;
    gatheringTab.click();
    await settle();

    expect(fixture.nativeElement.textContent).toContain('+13.64%');
    expect(fixture.nativeElement.querySelector('.detail-panel h2')?.textContent).toContain(
      'Copper Ore',
    );
    const compareButton = (
      Array.from(
        fixture.nativeElement.querySelectorAll('.related-processing button'),
      ) as HTMLButtonElement[]
    )[0];
    expect(compareButton.textContent).toContain('Compare Tailoring Shirt');
    compareButton.click();
    await settle();

    expect(fixture.nativeElement.textContent).toContain('Sell inputs or process?');
    expect(fixture.nativeElement.textContent).toContain('3s 51c');
    expect(fixture.nativeElement.textContent).toContain('4s 37c');
    expect(fixture.nativeElement.textContent).toContain('86c');
    expect(api.sellVersusProcess).toHaveBeenLastCalledWith('TAILOR-1', 1, 'LOWEST_ASK', null, '7');

    const batches = fixture.nativeElement.querySelector(
      '.sell-process-details input[type="number"]',
    ) as HTMLInputElement;
    batches.value = '57';
    batches.dispatchEvent(new Event('input'));
    await settle();
    expect(api.sellVersusProcess).toHaveBeenLastCalledWith('TAILOR-1', 57, 'LOWEST_ASK', null, '7');
    expect(fixture.nativeElement.textContent).toContain('49s 2c');
    expect(fixture.nativeElement.textContent).toContain('49s 27c');
  });
});

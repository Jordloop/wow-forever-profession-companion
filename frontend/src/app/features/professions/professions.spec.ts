import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { of, Subject, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  ApiService,
  type AcquisitionResponse,
  type EffectiveReferenceField,
  type ProfessionReference,
  type ProfessionRecipe,
  type RecipeMaterial,
  type ProfitabilityResponse,
} from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { SynchronizationCoordinator } from '../../core/synchronization-coordinator';
import { formatDateTime } from '../../shared/formatting';
import { InventoryDrafts } from '../inventory/inventory-drafts';
import { ProfessionsPage } from './professions';
import { ActivityDetails } from './activity-details';

describe('ProfessionsPage effective reference consumption', () => {
  let fixture: ComponentFixture<ProfessionsPage>;
  let api: {
    recipes: ReturnType<typeof vi.fn>;
    professionReference: ReturnType<typeof vi.fn>;
    recipeMaterials: ReturnType<typeof vi.fn>;
    profitability: ReturnType<typeof vi.fn>;
    acquisition: ReturnType<typeof vi.fn>;
    character: ReturnType<typeof vi.fn>;
    market: ReturnType<typeof vi.fn>;
    item: ReturnType<typeof vi.fn>;
    watchlist: ReturnType<typeof vi.fn>;
    addWatchlist: ReturnType<typeof vi.fn>;
    removeWatchlist: ReturnType<typeof vi.fn>;
  };

  const providerField = (value: unknown): EffectiveReferenceField => ({
    sourceValue: value,
    assertions: [],
    sources: [
      {
        value,
        provider: 'FOREVERDB',
        provenance: 'ForeverDB recipe reference',
        sourceObservedAt: '2025-01-01T00:00:00Z',
        retrievedAt: '2025-01-01T00:01:00Z',
        verificationStatus: 'UNVERIFIED',
        eligible: true,
      },
    ],
    effectiveValue: value,
    precedence: 'PRIMARY_SOURCE',
    verificationStatus: 'UNVERIFIED',
    sourceProvider: 'FOREVERDB',
    provenance: 'ForeverDB recipe reference',
    sourceObservedAt: '2025-01-01T00:00:00Z',
    retrievedAt: '2025-01-01T00:01:00Z',
    correctionId: null,
    correctionEvidenceKind: null,
    correctionEvidenceUrl: null,
    correctionEvidenceNote: null,
    unresolved: false,
  });

  const recipe = (id: string, profession: string): ProfessionRecipe => ({
    id,
    profession,
    name: id,
    learnedSkill: 1,
    outputQuantity: 1,
    outputItemId: null,
    outputItemName: null,
    outputItemSourceProvider: null,
    outputItemSourceObservedAt: null,
    outputItemRetrievedAt: null,
    verificationStatus: null,
    provenance: null,
    effectiveFields: {},
  });

  const material = (recipeId: string): RecipeMaterial => ({
    recipeId,
    profession: 'Mining',
    itemId: 2770,
    name: `${recipeId} material`,
    itemSourceProvider: 'FOREVERDB',
    itemSourceObservedAt: null,
    itemRetrievedAt: null,
    quantity: 1,
    verificationStatus: 'UNVERIFIED',
    provenance: 'ForeverDB',
    effectiveFields: {},
  });

  const amount = (value: string | null, reasons: string[] = []) => ({ value, reasons });
  const estimate = (): ProfitabilityResponse => ({
    recipeId: 'RECIPE_1',
    characterId: 'test-character',
    batches: 1,
    scenario: 'LOWEST_ASK',
    marketScope: { region: 'US', ruleset: 'Normal', faction: 'Alliance' },
    mappingCoverage: null,
    policy: {
      saleCutPercent: 5,
      feeRounding: 'FLOOR_WHOLE_COPPER',
      feeAggregation: 'PER_OUTPUT_ITEM_FOR_ALL_BATCHES',
      depositLossesIncluded: false,
      priceDisclaimer:
        'Snapshot asking prices are indicative, not guaranteed purchase or sale prices.',
    },
    warnings: [],
    reasons: [],
    availability: 'CALCULATED',
    materials: [
      {
        itemId: 2770,
        market: {
          unitCopper: 0,
          availability: 'AVAILABLE',
          provenance: 'TK',
          observedAt: '2026-01-01T10:00:00Z',
          retrievedAt: null,
          publishedAt: null,
          freshness: 'FRESH',
        },
        inventory: { quantity: 0, updatedAt: null, freshness: 'DISABLED' },
      },
    ],
    outputs: [],
    calculation: {
      materials: [
        { itemId: 2770, required: amount('8'), owned: amount('0'), additionalNeeded: amount('8') },
      ],
      outputs: [{ itemId: 2840, quantity: amount('2') }],
      totalMaterialMarketValue: amount('0'),
      buyAllAcquisitionCost: amount('0'),
      inventoryCashRequired: amount('0'),
      ownedOpportunityCost: amount('0'),
      grossOutputValue: amount(null, ['MARKET_PRICE_UNKNOWN']),
      auctionFee: amount(null, ['MARKET_PRICE_UNKNOWN']),
      netSaleProceeds: amount(null, ['MARKET_PRICE_UNKNOWN']),
      economicProfit: amount(null, ['MARKET_PRICE_UNKNOWN']),
    },
  });

  const analysis = (): AcquisitionResponse => {
    const direct = estimate();
    direct.calculation!.inventoryCashRequired = amount('130');
    direct.calculation!.economicProfit = amount('35');
    const verified: AcquisitionResponse['verified'] = {
      plan: {
        status: 'VERIFIED',
        steps: [
          {
            action: 'BUY',
            itemId: 2770,
            name: 'Copper Ore',
            quantity: '8',
            recipeId: null,
            recipeName: null,
            batches: null,
            produced: null,
            surplus: null,
            eligibility: null,
          },
        ],
        surplus: [],
        cashRequired: amount('130'),
        ownedOpportunityCost: amount('20'),
        economicMaterialCost: amount('150'),
        limitations: [],
      },
      economicProfit: amount('35'),
      cashSavings: amount('0'),
    };
    const conditional: AcquisitionResponse['conditional'] = {
      plan: {
        ...verified.plan,
        status: 'CONDITIONAL',
        steps: [
          {
            action: 'CRAFT',
            itemId: 2770,
            name: 'Copper Ore',
            quantity: '8',
            recipeId: 'recipe',
            recipeName: 'Smelting',
            batches: '4',
            produced: '9',
            surplus: '1',
            eligibility: 'CONDITIONAL',
          },
        ],
        surplus: [{ itemId: 2770, name: 'Copper Ore', quantity: '1' }],
        cashRequired: amount('30'),
        economicMaterialCost: amount('50'),
        limitations: ['RECIPE_KNOWLEDGE_UNKNOWN'],
      },
      economicProfit: amount('135'),
      cashSavings: amount('100'),
    };
    return {
      direct,
      verified,
      conditional,
      items: [],
      references: [],
      limitations: ['PLANNING_BRANCH_LIMIT'],
      warnings: ['MARKET_STALE', 'INVENTORY_STALE'],
      selectionPolicy: 'LOWEST_ECONOMIC_COST_THEN_CASH',
    };
  };

  beforeEach(async () => {
    api = {
      profitability: vi.fn(() => of(estimate())),
      acquisition: vi.fn(),
      market: vi.fn(() => of(null)),
      item: vi.fn(() => of({ id: 2770, name: 'Copper Ore', vendorSellCopper: null })),
      watchlist: vi.fn(() => of([])),
      addWatchlist: vi.fn(() => of({})),
      removeWatchlist: vi.fn(() => of(undefined)),
      recipes: vi.fn(() =>
        of([
          {
            id: 'RECIPE_1',
            profession: 'Mining',
            name: 'Corrected recipe name',
            learnedSkill: 25,
            outputQuantity: 2,
            outputItemId: 2840,
            outputItemName: 'Copper Bar',
            outputItemSourceProvider: 'FOREVERDB',
            outputItemSourceObservedAt: null,
            outputItemRetrievedAt: null,
            verificationStatus: 'UNVERIFIED',
            provenance: 'ForeverDB recipe reference',
            effectiveFields: {
              name: {
                ...providerField('Corrected recipe name'),
                sourceValue: 'Source recipe name',
              },
              learnedSkill: providerField(25),
              outputQuantity: providerField(2),
              outputItemId: providerField(2840),
            },
          },
        ]),
      ),
      character: vi.fn(() => of({ id: 'test-character', name: 'Test character', professions: [] })),
      professionReference: vi.fn(() => of([])),
      recipeMaterials: vi.fn(() =>
        of([
          {
            itemId: 2770,
            name: 'Copper Ore',
            itemSourceProvider: 'FOREVERDB',
            itemSourceObservedAt: null,
            itemRetrievedAt: null,
            quantity: 8,
            effectiveFields: {
              quantity: { ...providerField(8), sourceValue: 3 },
            },
          },
        ]),
      ),
    };
    await TestBed.configureTestingModule({
      imports: [ProfessionsPage],
      providers: [
        { provide: ApiService, useValue: api },
        { provide: SynchronizationCoordinator, useValue: { workflows: signal([]) } },
        provideRouter([]),
      ],
    }).compileComponents();
    TestBed.inject(ApplicationContext).selectCharacter('test-character');
    fixture = TestBed.createComponent(ProfessionsPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  });

  it('renders effective recipe values and contextual ForeverDB attribution', () => {
    const observedAt = '2025-01-01T00:00:00Z';
    fixture.componentInstance.recipes.update((recipes) =>
      recipes.map((recipe) => ({
        ...recipe,
        outputItemSourceObservedAt: observedAt,
        outputItemRetrievedAt: '2025-01-01T00:01:00Z',
      })),
    );
    fixture.componentInstance.showMaterials('RECIPE_1');
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Corrected recipe name');
    expect(fixture.nativeElement.textContent).toContain('Required skill: 25');
    const link = fixture.nativeElement.querySelector(
      'app-source-attribution a[href="https://foreverdb.net"]',
    ) as HTMLAnchorElement | null;
    expect(link?.textContent).toBe('ForeverDB.net');

    const time = fixture.nativeElement.querySelector(
      `time[datetime="${observedAt}"]`,
    ) as HTMLTimeElement | null;
    expect(time?.textContent?.trim()).toBe(formatDateTime(observedAt));
    expect(time?.title).toBe(observedAt);
  });

  it('credits provider-reported recipes when per-record source metadata is absent', () => {
    fixture.componentInstance.recipes.set([
      {
        ...recipe('UNSOURCED_RECIPE', 'Mining'),
        sourceProvider: 'FOREVERDB',
        sources: [],
      },
    ]);
    fixture.componentInstance.showMaterials('UNSOURCED_RECIPE');
    fixture.detectChanges();

    expect(
      fixture.nativeElement.querySelector(
        'app-activity-details app-source-attribution a[href="https://foreverdb.net"]',
      ),
    ).not.toBeNull();
  });

  it('renders effective material quantities rather than their source values', async () => {
    fixture.componentInstance.showMaterials('RECIPE_1');
    await fixture.whenStable();
    fixture.detectChanges();

    const row = fixture.nativeElement.querySelector('app-activity-details tbody tr') as HTMLElement;
    expect(row.textContent).toContain('Copper Ore');
    expect(row.querySelectorAll('td')[0].textContent?.trim()).toBe('8');
  });

  it('summarizes provider difficulty thresholds without inferring missing values', async () => {
    fixture.componentInstance.recipes.update((items) =>
      items.map((item) => ({
        ...item,
        skillOrange: 25,
        skillYellow: 35,
        skillGreen: 45,
        skillGrey: 55,
      })),
    );
    fixture.componentInstance.showMaterials('RECIPE_1');
    await fixture.whenStable();
    fixture.detectChanges();

    const difficulty = fixture.nativeElement.querySelector('.difficulty') as HTMLElement;
    expect(difficulty.querySelector('.orange')?.textContent?.trim()).toBe('25');
    expect(difficulty.querySelector('.yellow')?.textContent?.trim()).toBe('35');
    expect(difficulty.querySelector('.green')?.textContent?.trim()).toBe('45');
    expect(difficulty.querySelector('.gray')?.textContent?.trim()).toBe('55');
    expect(difficulty.parentElement?.textContent).toContain('Provider-reported skill thresholds');
    fixture.componentInstance.recipes.update((items) =>
      items.map((item) => ({ ...item, skillGreen: null })),
    );
    fixture.detectChanges();
    expect(difficulty.querySelector('.green')?.textContent?.trim()).toBe('--');
  });

  it('surfaces reference limitations while retaining closed field-level provenance', async () => {
    const conflicting = providerField(25);
    conflicting.sources.push({ ...conflicting.sources[0], value: 30 });
    const manual = { ...providerField('Corrected recipe name'), precedence: 'MANUAL' };
    const unresolved = { ...providerField(null), unresolved: true };
    fixture.componentInstance.recipes.update((items) =>
      items.map((item) => ({
        ...item,
        effectiveFields: { name: manual, learnedSkill: conflicting },
      })),
    );
    api.recipeMaterials.mockReturnValueOnce(
      of([{ ...material('RECIPE_1'), effectiveFields: { quantity: unresolved } }]),
    );
    fixture.componentInstance.showMaterials('RECIPE_1');
    await fixture.whenStable();
    fixture.detectChanges();

    const details = fixture.nativeElement.querySelector(
      'app-activity-details > details',
    ) as HTMLDetailsElement;
    const technical = details.querySelector('details.technical') as HTMLDetailsElement;
    expect(technical.open).toBe(false);
    const summary = details.querySelectorAll('.detail-section')[1];
    expect(summary.textContent).toContain('Recipe name: manual correction applied');
    expect(summary.textContent).toContain('Required skill: conflicting source observations');
    expect(summary.textContent).toContain('RECIPE_1 material — Material quantity: unresolved');
    expect(summary.textContent).toContain(
      'Some reference values are provider-reported or unverified',
    );
    expect(technical.textContent).toContain('learnedSkill');
    expect(technical.textContent).toContain('Source provider: FOREVERDB');
    technical.open = true;
    expect(technical.open).toBe(true);

    fixture.componentInstance.recipes.update((items) =>
      items.map((item) => ({
        ...item,
        verificationStatus: 'PROVIDER_REPORTED',
        effectiveFields: {},
      })),
    );
    fixture.componentInstance.materials.update((items) =>
      items.map((item) => ({ ...item, verificationStatus: 'VERIFIED', effectiveFields: {} })),
    );
    fixture.detectChanges();
    expect(summary.textContent).toContain(
      'Some reference values are provider-reported or unverified',
    );
  });

  it('consolidates linked sources and qualifies stale or missing market observations and coverage', async () => {
    const response = estimate();
    response.materials[0].market.provenance = 'Auction House TK';
    response.materials[0].market.freshness = 'STALE';
    response.outputs = [
      {
        itemId: 2840,
        market: { ...response.materials[0].market, observedAt: null, freshness: 'UNKNOWN' },
      },
    ];
    response.mappingCoverage = {
      marketKey: 'US|Normal|Alliance',
      sourceComplete: false,
      mappingComplete: false,
      totalItems: 100,
      mappedItems: 90,
      unresolvedItems: 10,
      executionId: 'generation',
      observedAt: '2026-01-01T10:00:00Z',
    };
    const providerSource = {
      key: 'other',
      label: 'Reference provider',
      licence: 'Test licence',
      url: 'https://example.test/',
    };
    fixture.componentInstance.recipes.update((items) =>
      items.map((item) => ({ ...item, sources: [providerSource] })),
    );
    api.recipeMaterials.mockReturnValueOnce(
      of([{ ...material('RECIPE_1'), sources: [providerSource] }]),
    );
    api.profitability.mockReturnValue(of(response));
    fixture.componentInstance.showMaterials('RECIPE_1');
    await fixture.whenStable();
    fixture.detectChanges();

    const sections = fixture.nativeElement.querySelectorAll(
      '.detail-section',
    ) as NodeListOf<HTMLElement>;
    expect(sections[0].textContent).toContain('Buy-all acquisition cost');
    expect(sections[0].textContent).toContain('0c');
    expect(sections[0].textContent).toContain('Rounded down per output item');
    expect(sections[2].textContent).toContain('US · Normal · Alliance');
    expect(sections[2].textContent).toContain(
      'Stale; indicative; some observation times or freshness unknown',
    );
    expect(sections[2].textContent).toContain('90.0%');
    expect(sections[2].textContent).toContain('10 unresolved');
    expect(sections[2].textContent).toContain('Source coverage is incomplete');
    expect(sections[2].textContent).toContain('Mapping is incomplete');
    expect(sections[3].querySelectorAll('a[href="https://foreverdb.net"]')).toHaveLength(1);
    expect(sections[3].querySelectorAll('a[href="https://auctionhouse.tk.gg/"]')).toHaveLength(1);
    expect(sections[3].querySelectorAll('a[href="https://example.test/"]')).toHaveLength(1);
    expect(sections[3].textContent).toContain('TK data is derived from Blizzard data');

    response.materials[0].market = {
      ...response.materials[0].market,
      observedAt: null,
      freshness: 'FRESH',
      provenance: null,
    };
    response.outputs = [];
    response.mappingCoverage = null;
    api.profitability.mockReturnValue(of(response));
    const detail = fixture.debugElement.query(By.directive(ActivityDetails))
      .componentInstance as ActivityDetails;
    detail.retryProfitability();
    fixture.detectChanges();
    expect(sections[2].textContent).toContain('Unknown');
    expect(sections[2].textContent).toContain('Mapping coverage unknown');
    expect(sections[3].querySelector('a[href="https://auctionhouse.tk.gg/"]')).toBeNull();
  });

  it('credits a source value even when observations are not separately listed', () => {
    fixture.componentInstance.recipes.update((recipes) =>
      recipes.map((item) => ({
        ...item,
        effectiveFields: { learnedSkill: { ...providerField(25), sources: [] } },
      })),
    );
    fixture.componentInstance.showMaterials('RECIPE_1');
    fixture.detectChanges();
    const field = Array.from(
      fixture.nativeElement.querySelectorAll('.field') as NodeListOf<HTMLElement>,
    ).find((element) => element.textContent?.includes('learnedSkill'))!;
    expect(
      field.querySelector('app-source-attribution a[href="https://foreverdb.net"]'),
    ).not.toBeNull();
  });

  it('credits a catalog-sourced fallback name beside a manual reference', () => {
    fixture.componentInstance.referenceData.set([
      {
        profession: 'Mining',
        subjectType: 'gathering',
        contextKey: 'activity:GATHERING',
        subjectKey: '2770',
        displayName: null,
        sourceDisplayName: 'Copper Ore',
        itemSourceProvider: 'FOREVERDB',
        sourceDisplayNameFromCatalog: true,
        minimumSkill: 10,
        rankCap: null,
        eligibilityStatus: 'UNKNOWN',
        verificationStatus: 'UNVERIFIED',
        provenance: null,
        fields: {},
      },
    ]);
    fixture.componentInstance.selectReference(fixture.componentInstance.referenceData()[0]);
    fixture.detectChanges();
    const reference = fixture.nativeElement.querySelector('app-activity-details') as HTMLElement;
    expect(reference.querySelector('a[href="https://foreverdb.net"]')).not.toBeNull();
  });

  it('offers a retry instead of an empty success state after a load failure', () => {
    api.recipes.mockReturnValueOnce(throwError(() => new Error('unavailable')));
    fixture.componentInstance.load('Mining');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('No recipe reference is available');
    const retry = Array.from(
      fixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.includes('Retry profession data'));
    retry?.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.error()).toBeNull();
  });

  it('retains the active profession and its open materials when reselected', async () => {
    const component = fixture.componentInstance;
    component.showMaterials('RECIPE_1');
    await fixture.whenStable();
    fixture.detectChanges();
    const requests = api.recipes.mock.calls.length;
    component.choose('Mining');
    fixture.detectChanges();
    expect(component.recipes()).toHaveLength(1);
    expect(component.materials()).toHaveLength(1);
    expect(api.recipes).toHaveBeenCalledTimes(requests);
    component.choose('Herbalism');
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    const herbalismRequests = api.recipes.mock.calls.length;
    component.choose('Herbalism');
    fixture.detectChanges();
    expect(component.recipes()).toHaveLength(1);
    expect(api.recipes).toHaveBeenCalledTimes(herbalismRequests);
  });

  it('does not show skills from a previous character after switching', async () => {
    const old = new Subject<{
      id: string;
      name: string;
      professions: Array<{ profession: string; skillLevel: number; rankCap: number | null }>;
    }>();
    api.character.mockReturnValueOnce(old);
    TestBed.inject(ApplicationContext).selectCharacter('old');
    fixture.detectChanges();
    TestBed.inject(ApplicationContext).selectCharacter('new');
    fixture.detectChanges();
    old.next({
      id: 'old',
      name: 'Old',
      professions: [{ profession: 'Mining', skillLevel: 99, rankCap: null }],
    });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(fixture.componentInstance.character()?.id).not.toBe('old');
    expect(fixture.nativeElement.textContent).not.toContain('99 /');
  });

  it('allows profession browsing without a character', async () => {
    TestBed.inject(ApplicationContext).selectCharacter(null);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain(
      'No character selected; inventory-aware values are unavailable.',
    );
    expect(fixture.nativeElement.textContent).toContain('Corrected recipe name');
    fixture.componentInstance.showMaterials('RECIPE_1');
    fixture.detectChanges();
    expect(api.profitability).toHaveBeenLastCalledWith('RECIPE_1', 1, 'LOWEST_ASK', null, '7');
  });

  it('retains shared profession data when character changes', () => {
    const oldRecipes = new Subject<ProfessionRecipe[]>();
    const oldReferences = new Subject<ProfessionReference[]>();
    const oldRecipe = recipe('OLD_HERBALISM_RECIPE', 'Herbalism');
    api.recipes.mockReturnValueOnce(oldRecipes);
    api.professionReference.mockReturnValueOnce(oldReferences);

    fixture.componentInstance.choose('Herbalism');
    fixture.detectChanges();
    TestBed.inject(ApplicationContext).selectCharacter('another-character');
    fixture.detectChanges();
    oldRecipes.next([oldRecipe]);
    oldReferences.next([
      {
        profession: 'Herbalism',
        subjectType: 'training',
        contextKey: '',
        subjectKey: 'old-herbalism-training',
        displayName: null,
        sourceDisplayName: null,
        minimumSkill: null,
        rankCap: null,
        eligibilityStatus: 'UNKNOWN',
        verificationStatus: null,
        provenance: null,
        fields: {},
      },
    ]);

    expect(fixture.componentInstance.recipes()).toContain(oldRecipe);
    expect(fixture.componentInstance.referenceData()).toHaveLength(1);
  });

  it('keeps only the latest profession load after stale success and failure responses', () => {
    const oldRecipes = new Subject<ProfessionRecipe[]>();
    const oldReference = new Subject<ProfessionReference[]>();
    const currentRecipe = recipe('HERBALISM_RECIPE', 'Herbalism');
    const currentReference = {
      profession: 'Herbalism',
      subjectType: 'training',
      contextKey: '',
      subjectKey: 'herbalism-training',
      displayName: 'Herbalism Training',
      sourceDisplayName: null,
      minimumSkill: 1,
      rankCap: 75,
      eligibilityStatus: 'UNKNOWN',
      verificationStatus: 'UNVERIFIED',
      provenance: null,
      fields: {},
    };
    api.recipes.mockReturnValueOnce(oldRecipes).mockReturnValueOnce(of([currentRecipe]));
    api.professionReference
      .mockReturnValueOnce(oldReference)
      .mockReturnValueOnce(of([currentReference]));

    fixture.componentInstance.load('Mining');
    fixture.detectChanges();
    fixture.componentInstance.choose('Herbalism');
    fixture.detectChanges();
    oldRecipes.next([recipe('MINING_RECIPE', 'Mining')]);
    oldReference.error(new Error('stale failure'));
    fixture.detectChanges();

    expect(fixture.componentInstance.profession()).toBe('Herbalism');
    expect(fixture.componentInstance.recipes()).toEqual([currentRecipe]);
    expect(fixture.componentInstance.referenceData()).toEqual([currentReference]);
    expect(fixture.componentInstance.error()).toBeNull();
    expect(fixture.componentInstance.loading()).toBe(false);
  });

  it('does not let an older recipe-material success replace the selected recipe', () => {
    const oldMaterials = new Subject<RecipeMaterial[]>();
    const first = recipe('MINING_RECIPE_A', 'Mining');
    const second = recipe('MINING_RECIPE_B', 'Mining');
    api.recipeMaterials
      .mockReturnValueOnce(oldMaterials)
      .mockReturnValueOnce(of([material(second.id)]));
    fixture.componentInstance.recipes.set([first, second]);

    fixture.componentInstance.showMaterials(first.id);
    fixture.componentInstance.showMaterials(second.id);
    oldMaterials.next([material(first.id)]);
    fixture.detectChanges();

    expect(fixture.componentInstance.selectedRecipe()).toBe(second.id);
    expect(fixture.componentInstance.materials()).toEqual([material(second.id)]);
  });

  it('ignores an older recipe-material failure after a newer selection succeeds', () => {
    const oldMaterials = new Subject<RecipeMaterial[]>();
    const first = recipe('MINING_RECIPE_A', 'Mining');
    const second = recipe('MINING_RECIPE_B', 'Mining');
    api.recipeMaterials
      .mockReturnValueOnce(oldMaterials)
      .mockReturnValueOnce(of([material(second.id)]));
    fixture.componentInstance.recipes.set([first, second]);

    fixture.componentInstance.showMaterials(first.id);
    fixture.componentInstance.showMaterials(second.id);
    oldMaterials.error(new Error('stale failure'));
    fixture.detectChanges();

    expect(fixture.componentInstance.materials()).toEqual([material(second.id)]);
    expect(fixture.componentInstance.error()).toBeNull();
  });

  it('renders six materials with shortages, sufficient stock and unknown quantities', () => {
    const response = estimate();
    const quantities = [
      ['8', '3', '5'],
      ['8', '8', '0'],
      ['8', '0', '8'],
      ['8', null, null],
      ['8', null, null],
      [null, '10', null],
    ];
    response.calculation!.materials = quantities.map(([required, owned, needed], index) => ({
      itemId: index + 1,
      required: amount(required),
      owned: amount(owned),
      additionalNeeded: amount(needed),
    }));
    api.profitability.mockReturnValue(of(response));
    api.recipeMaterials.mockReturnValueOnce(
      of(
        Array.from({ length: 6 }, (_, index) => ({
          ...material('RECIPE_1'),
          itemId: index + 1,
          name: `Material ${index + 1}`,
          quantity: index === 5 ? null : 8,
        })),
      ),
    );
    fixture.componentInstance.character.set({
      id: 'test-character',
      name: 'Test',
      inventory: [
        { itemId: 1, name: 'Material 1', quantity: 3, updatedAt: '' },
        { itemId: 2, name: 'Material 2', quantity: 8, updatedAt: '' },
        { itemId: 3, name: 'Material 3', quantity: 0, updatedAt: '' },
        { itemId: 4, name: 'Material 4', quantity: null, updatedAt: '' },
        { itemId: 6, name: 'Material 6', quantity: 10, updatedAt: '' },
      ],
    });
    fixture.componentInstance.showMaterials('RECIPE_1');
    fixture.detectChanges();

    const rows = Array.from(
      fixture.nativeElement.querySelectorAll(
        'app-activity-details tbody tr',
      ) as NodeListOf<HTMLElement>,
    );
    expect(rows).toHaveLength(6);
    const cells = (row: HTMLElement) =>
      Array.from(row.querySelectorAll('td')).map((cell) => cell.textContent?.trim());
    expect(cells(rows[0])).toEqual(['8', '3', '5', '--']);
    expect(rows[0].querySelector('.shortage')?.textContent?.trim()).toBe('5');
    expect(cells(rows[1])).toEqual(['8', '8', '0', '--']);
    expect(rows[1].querySelector('.sufficient')?.textContent?.trim()).toBe('0');
    expect(cells(rows[2])).toEqual(['8', '0', '8', '--']);
    expect(cells(rows[3])).toEqual(['8', '--', '--', '--']);
    expect(cells(rows[4])).toEqual(['8', '--', '--', '--']);
    expect(cells(rows[5])).toEqual(['--', '10', '--', '--']);
    expect(fixture.nativeElement.textContent).toContain('Complete crafts supported: 0');
    expect(rows[5].querySelector('.unknown')).not.toBeNull();
  });

  it('distinguishes known zero, unknown inventory and market prices for recipe details', () => {
    api.market.mockImplementation((id: number) =>
      of({
        id,
        minimumCopper: 0,
        medianCopper: 12,
        quantityWeightedMedianCopper: 0,
        observedAt: '2026-01-01T10:00:00Z',
      }),
    );
    fixture.componentInstance.character.set({
      id: 'test-character',
      name: 'Test',
      inventory: [{ itemId: 2770, name: 'Copper Ore', quantity: 16, updatedAt: '' }],
    });
    fixture.componentInstance.showMaterials('RECIPE_1');
    fixture.detectChanges();
    fixture.detectChanges();
    const detail = fixture.nativeElement.querySelector('app-activity-details') as HTMLElement;
    expect(detail.textContent).toContain('Complete crafts supported: 2');
    expect(detail.textContent).toContain('0c');
    expect(detail.querySelector('a[href*="itemId=2840"]')).not.toBeNull();
    fixture.componentInstance.character.set({ id: 'test-character', name: 'Test', inventory: [] });
    fixture.detectChanges();
    expect(detail.textContent).toContain('Complete crafts supported: --');
  });

  it('uses the selected scenario and batch for material and economic results', () => {
    const response = estimate();
    response.scenario = 'QUANTITY_WEIGHTED_MEDIAN';
    response.batches = 3;
    response.calculation!.materials[0].required = amount('24');
    response.calculation!.outputs[0].quantity = amount('6');
    response.calculation!.economicProfit = amount('-105');
    response.materials[0].market.unitCopper = 15;
    fixture.componentInstance.showMaterials('RECIPE_1');
    fixture.detectChanges();
    const detail = fixture.debugElement.query(By.directive(ActivityDetails))
      .componentInstance as ActivityDetails;
    api.profitability.mockReturnValue(of(response));
    detail.scenario.set('QUANTITY_WEIGHTED_MEDIAN');
    detail.setBatches(3);
    fixture.detectChanges();
    expect(api.profitability).toHaveBeenLastCalledWith(
      'RECIPE_1',
      3,
      'QUANTITY_WEIGHTED_MEDIAN',
      'test-character',
      '7',
    );
    const text = fixture.nativeElement.querySelector('app-activity-details').textContent;
    expect(text).toContain('6 Copper Bar');
    expect(text).toContain('24');
    expect(text).toContain('15c');
    expect(text).toContain('-1s 5c');
    expect(fixture.nativeElement.querySelector('.summary-stats .shortage')).not.toBeNull();
  });

  it('presents the feasible plan and lets conditional crafting be previewed explicitly', () => {
    const response = analysis();
    response.direct.materials[0].market.freshness = 'STALE';
    response.references = [
      {
        recipeId: 'recipe',
        recipe: {
          ...recipe('recipe', 'Mining'),
          sourceProvider: 'FOREVERDB',
          effectiveFields: { learnedSkill: { ...providerField(10), precedence: 'MANUAL' } },
        },
        materials: [material('recipe')],
      },
    ];
    response.items = [
      {
        itemId: 2770,
        name: 'Copper Ore',
        market: {
          ...response.direct.materials[0].market,
          observedAt: null,
          freshness: 'UNKNOWN',
          provenance: 'Auction House TK',
        },
        inventory: { quantity: 0, updatedAt: null, freshness: 'UNKNOWN' },
      },
    ];
    api.acquisition.mockReturnValue(of(response));
    fixture.componentInstance.showMaterials('RECIPE_1');
    fixture.detectChanges();
    const detail = fixture.debugElement.query(By.directive(ActivityDetails))
      .componentInstance as ActivityDetails;
    detail.acquisitionMode.set('PLAN');
    fixture.detectChanges();
    const panel = fixture.nativeElement.querySelector('app-activity-details') as HTMLElement;
    expect(api.acquisition).toHaveBeenLastCalledWith(
      'RECIPE_1',
      1,
      'LOWEST_ASK',
      'test-character',
      '7',
    );
    expect(panel.textContent).toContain('Buy 8 Copper Ore');
    expect(panel.textContent).toContain('Planned acquisition cash required: 1s 30c');
    expect(panel.textContent).toContain('Estimated cash savings: 0c');
    expect(panel.textContent).toContain('planning choices bounded');
    expect(panel.textContent).toContain('Market data is stale');
    detail.conditionalPreview.set(true);
    fixture.detectChanges();
    expect(panel.textContent).toContain('not a confirmed executable plan');
    expect(panel.textContent).toContain('intermediate recipe knowledge unknown');
    expect(panel.textContent).toContain('Craft 9 Copper Ore using Smelting');
    expect(panel.textContent).toContain('1s 35c');
    expect(panel.textContent).toContain('Remaining surplus');
    expect(panel.textContent).toContain('1s');
    expect(panel.textContent).toContain('recipe — Required skill: manual correction applied');
    expect(panel.textContent).toContain('some observation times or freshness unknown');
    expect(panel.querySelector('a[href="https://auctionhouse.tk.gg/"]')).not.toBeNull();
    expect(detail.materialValue()?.value).toBe('50');
    expect(detail.cashRequired()?.value).toBe('30');
    expect(detail.ownedOpportunityCost()?.value).toBe('20');
    expect(detail.economicProfit()?.value).toBe('135');
  });

  it('surfaces acquisition errors and permits retry', () => {
    api.acquisition
      .mockReturnValueOnce(throwError(() => new Error('offline')))
      .mockReturnValue(of(analysis()));
    fixture.componentInstance.showMaterials('RECIPE_1');
    fixture.detectChanges();
    const detail = fixture.debugElement.query(By.directive(ActivityDetails))
      .componentInstance as ActivityDetails;
    detail.acquisitionMode.set('PLAN');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Economics could not be calculated.');
    detail.retryProfitability();
    fixture.detectChanges();
    expect(detail.acquisition()).not.toBeNull();
    expect(detail.profitabilityError()).toBeNull();
  });

  it('recalculates acquisition on context changes and ignores old responses', () => {
    const pending = new Subject<AcquisitionResponse>();
    const current = analysis();
    current.direct.batches = 3;
    current.direct.scenario = 'QUANTITY_WEIGHTED_MEDIAN';
    api.acquisition.mockReturnValueOnce(pending).mockReturnValue(of(current));
    fixture.componentInstance.showMaterials('RECIPE_1');
    fixture.detectChanges();
    const detail = fixture.debugElement.query(By.directive(ActivityDetails))
      .componentInstance as ActivityDetails;
    detail.acquisitionMode.set('PLAN');
    fixture.detectChanges();
    expect(detail.profitabilityLoading()).toBe(true);
    TestBed.inject(ApplicationContext).selectCharacter(null);
    detail.scenario.set('QUANTITY_WEIGHTED_MEDIAN');
    detail.setBatches(3);
    fixture.detectChanges();
    pending.next(analysis());
    fixture.detectChanges();
    expect(api.acquisition).toHaveBeenLastCalledWith(
      'RECIPE_1',
      3,
      'QUANTITY_WEIGHTED_MEDIAN',
      null,
      '7',
    );
    expect(detail.profitability()?.batches).toBe(3);
    expect(detail.profitabilityLoading()).toBe(false);
    detail.conditionalPreview.set(true);
    TestBed.inject(ApplicationContext).selectCharacter('new-character');
    fixture.detectChanges();
    expect(detail.conditionalPreview()).toBe(false);
    const calls = api.acquisition.mock.calls.length;
    TestBed.inject(InventoryDrafts).markSaved('new-character');
    fixture.detectChanges();
    expect(api.acquisition).toHaveBeenCalledTimes(calls + 1);
    TestBed.inject(ApplicationContext).selectCharacter(null);
    fixture.detectChanges();
    detail.acquisitionMode.set('DIRECT');
    fixture.detectChanges();
    expect(detail.acquisition()).toBeNull();
    expect(api.profitability).toHaveBeenLastCalledWith(
      'RECIPE_1',
      3,
      'QUANTITY_WEIGHTED_MEDIAN',
      null,
      '7',
    );
  });

  it('recalculates after character and saved inventory changes without stale responses', () => {
    const old = new Subject<ProfitabilityResponse>();
    api.profitability.mockReturnValueOnce(old);
    fixture.componentInstance.showMaterials('RECIPE_1');
    fixture.detectChanges();
    const response = estimate();
    response.calculation!.economicProfit = amount('42');
    api.profitability.mockReturnValue(of(response));
    TestBed.inject(ApplicationContext).selectCharacter('another-character');
    old.next(estimate());
    fixture.detectChanges();
    expect(api.profitability).toHaveBeenLastCalledWith(
      'RECIPE_1',
      1,
      'LOWEST_ASK',
      'another-character',
      '7',
    );
    expect(fixture.nativeElement.textContent).toContain('42c');
    TestBed.inject(InventoryDrafts).markSaved('another-character');
    fixture.detectChanges();
    expect(api.profitability).toHaveBeenCalledTimes(3);
    expect(fixture.componentInstance.selectedRecipe()).toBe('RECIPE_1');
  });

  it('shows partial unknowns, zero and freshness warnings without fabricating prices', () => {
    const response = estimate();
    response.warnings = ['MARKET_STALE', 'INVENTORY_STALE', 'MARKET_MAPPING_INCOMPLETE'];
    response.materials[0].inventory.freshness = 'STALE';
    response.calculation!.inventoryCashRequired = amount(null, ['INVENTORY_QUANTITY_UNKNOWN']);
    fixture.componentInstance.showMaterials('RECIPE_1');
    api.profitability.mockReturnValue(of(response));
    fixture.detectChanges();
    const detail = fixture.nativeElement.querySelector('app-activity-details') as HTMLElement;
    expect(detail.textContent).toContain('0c');
    expect(detail.textContent).toContain('inventory quantity unknown');
    expect(detail.textContent).toContain('market price unavailable or unmapped');
    expect(detail.textContent).toContain('Market data is stale; estimates are indicative.');
    expect(detail.textContent).toContain('Some recorded inventory may be out of date.');
    expect(detail.querySelector('[aria-label="Inventory may be out of date"]')).not.toBeNull();
  });

  it('shows loading and errors, rejects invalid batches and retries', () => {
    const pending = new Subject<ProfitabilityResponse>();
    api.profitability.mockReturnValueOnce(pending);
    fixture.componentInstance.showMaterials('RECIPE_1');
    fixture.detectChanges();
    const detail = fixture.debugElement.query(By.directive(ActivityDetails))
      .componentInstance as ActivityDetails;
    expect(fixture.nativeElement.textContent).toContain('Calculating economics');
    pending.error(new Error('offline'));
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Economics could not be calculated.');
    detail.setBatches(0);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Enter a positive whole number of crafts.');
    detail.setBatches(1);
    fixture.detectChanges();
    expect(detail.profitabilityError()).toBeNull();
  });

  it('uses cached gathering prices and known zero inventory without inventing eligibility', () => {
    api.market.mockReturnValue(
      of({
        minimumCopper: 0,
        medianCopper: 100,
        quantityWeightedMedianCopper: 25,
        supply: 0,
        supplyComplete: true,
        listingCount: 0,
        observedAt: '2026-01-01T10:00:00Z',
        retrievedAt: '2026-01-01T10:01:00Z',
        provenance: 'SYNTHETIC',
      }),
    );
    api.item.mockReturnValue(of({ id: 2770, name: 'Ore', vendorSellCopper: 0 }));
    fixture.componentInstance.character.set({
      id: 'test-character',
      name: 'Test',
      inventory: [{ itemId: 2770, name: 'Ore', quantity: 0, updatedAt: '' }],
    });
    fixture.componentInstance.selectReference({
      profession: 'Mining',
      subjectType: 'gathering',
      contextKey: 'activity:GATHERING',
      subjectKey: '2770',
      displayName: 'Ore',
      sourceDisplayName: null,
      minimumSkill: 1,
      rankCap: null,
      eligibilityStatus: 'UNKNOWN',
      verificationStatus: null,
      provenance: null,
      fields: {},
    });
    fixture.detectChanges();
    fixture.detectChanges();
    const detail = fixture.nativeElement.querySelector('app-activity-details') as HTMLElement;
    expect(detail.textContent).toContain('Eligibility: --');
    expect(detail.textContent).toContain('25c');
    expect(detail.textContent).toContain('0c');
    expect(detail.querySelector('a[href*="itemId=2770"]')).not.toBeNull();
    const watch = detail.querySelector(
      'button[aria-label="Add Ore to watchlist"]',
    ) as HTMLButtonElement;
    watch.click();
    expect(api.addWatchlist).toHaveBeenCalledWith(2770);
  });

  it('reloads inventory after a save and shows variable output ranges', () => {
    fixture.componentInstance.recipes.update((items) =>
      items.map((item) => ({
        ...item,
        outputQuantity: null,
        outputQuantityMin: 1,
        outputQuantityMax: 3,
      })),
    );
    fixture.componentInstance.showMaterials('RECIPE_1');
    const updated = estimate();
    updated.calculation!.materials[0].owned = amount('5');
    updated.calculation!.materials[0].additionalNeeded = amount('3');
    updated.calculation!.outputs[0].quantity = amount(null, ['REFERENCE_QUANTITY_UNKNOWN']);
    api.profitability.mockReturnValue(of(updated));
    api.character.mockReturnValueOnce(
      of({
        id: 'test-character',
        name: 'Test',
        inventory: [{ itemId: 2770, name: 'Copper Ore', quantity: 5, updatedAt: '' }],
      }),
    );
    TestBed.inject(InventoryDrafts).markSaved('test-character');
    fixture.detectChanges();
    fixture.detectChanges();
    const detail = fixture.nativeElement.querySelector('app-activity-details') as HTMLElement;
    expect(detail.textContent).toContain('-- Copper Bar');
    const cells = detail.querySelectorAll('tbody tr td');
    expect(cells[1].textContent?.trim()).toBe('5');
    expect(cells[2].textContent?.trim()).toBe('3');
  });

  it('uses profession capabilities and independent filters rather than record counts', () => {
    const page = fixture.componentInstance;
    page.recipes.set([]);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Recipes');
    expect(fixture.nativeElement.textContent).toContain('Gathering');
    page.setRecipeFilter('copper');
    page.setGatheringFilter('ore');
    expect(page.recipeFilter()).toBe('copper');
    expect(page.gatheringFilter()).toBe('ore');
    page.choose('Herbalism');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('nav[aria-label="Recipes pagination"]')).toBeNull();
    expect(fixture.nativeElement.textContent).toContain('Gathering');
    expect(fixture.nativeElement.querySelector('.workspace-grid.hybrid')).toBeNull();
  });

  it('orders training ranks by cap when minimum skills are unavailable', () => {
    const rank = (name: string, cap: number): ProfessionReference => ({
      profession: 'Mining',
      subjectType: 'training',
      contextKey: '',
      subjectKey: name,
      displayName: name,
      sourceDisplayName: null,
      minimumSkill: null,
      rankCap: cap,
      eligibilityStatus: 'UNKNOWN',
      verificationStatus: null,
      provenance: null,
      fields: {},
    });
    const page = fixture.componentInstance;
    page.referenceData.set([
      rank('Artisan', 300),
      rank('Apprentice', 75),
      { ...rank('Expert', 225), minimumSkill: 125 },
    ]);
    expect(page.training().map((item) => item.displayName)).toEqual([
      'Apprentice',
      'Expert',
      'Artisan',
    ]);
    expect(page.rankRange(page.training()[0])).toBe('75');
  });

  it('filters the full recipe list and resets pagination without affecting gathering', () => {
    const page = fixture.componentInstance;
    page.recipes.set(
      Array.from({ length: 30 }, (_, index) =>
        recipe(`Recipe ${String(index).padStart(2, '0')}`, 'Mining'),
      ),
    );
    page.recipePage.set(1);
    page.setGatheringFilter('ore');
    page.setRecipeFilter('CIPE 29');
    expect(page.recipePage()).toBe(0);
    expect(page.visibleRecipes().map((item) => item.name)).toEqual(['Recipe 29']);
    expect(page.gatheringFilter()).toBe('ore');
  });
});

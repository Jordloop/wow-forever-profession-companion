import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, Subject, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  ApiService,
  type EffectiveReferenceField,
  type ProfessionRecipe,
  type ProfessionReference,
  type RecipeMaterial,
} from '../../core/api.service';
import { formatDateTime } from '../../shared/formatting';
import { ReferenceDataPage } from './reference-data';
import {
  sourceAttribution,
  sourceAttributionForSources,
  sourceAttributionForValue,
} from '../../shared/source-attribution';

describe('ReferenceDataPage', () => {
  it('does not credit a provider for data explicitly marked synthetic', () => {
    expect(sourceAttribution('FOREVERDB', 'SYNTHETIC_FIXTURE')).toEqual([]);
    expect(sourceAttribution('FOREVERDB', 'provider observation')).toEqual(['foreverdb']);
    const sources = [
      { value: 'Synthetic name', provider: 'FOREVERDB', provenance: 'SYNTHETIC_FIXTURE' },
      { value: 'Verified name', provider: 'FOREVERDB', provenance: 'provider observation' },
    ];
    expect(sourceAttributionForValue(sources, 'Synthetic name')).toEqual([]);
    expect(sourceAttributionForValue(sources, 'Verified name')).toEqual(['foreverdb']);
    expect(sourceAttribution('TK', 'Auction House TK')).toEqual(['tk']);
    expect(
      sourceAttributionForSources([
        { provider: 'FOREVERDB' },
        { provider: 'TK' },
        { provenance: 'Auction House TK' },
      ]),
    ).toEqual(['foreverdb', 'tk']);
  });

  let fixture: ComponentFixture<ReferenceDataPage>;
  let api: {
    items: ReturnType<typeof vi.fn>;
    professionReference: ReturnType<typeof vi.fn>;
    corrections: ReturnType<typeof vi.fn>;
    gatheringAssertions: ReturnType<typeof vi.fn>;
    recipes: ReturnType<typeof vi.fn>;
    recipeMaterials: ReturnType<typeof vi.fn>;
    saveCorrection: ReturnType<typeof vi.fn>;
    updateCorrection: ReturnType<typeof vi.fn>;
    resolveCorrection: ReturnType<typeof vi.fn>;
    confirmCorrection: ReturnType<typeof vi.fn>;
    removeCorrection: ReturnType<typeof vi.fn>;
    saveGatheringAssertion: ReturnType<typeof vi.fn>;
    confirmGatheringAssertion: ReturnType<typeof vi.fn>;
    removeGatheringAssertion: ReturnType<typeof vi.fn>;
  };

  const reference = (profession: string, subjectKey: string): ProfessionReference => ({
    profession,
    subjectType: 'training',
    contextKey: '',
    subjectKey,
    displayName: `${profession} Training`,
    sourceDisplayName: null,
    minimumSkill: 1,
    rankCap: 75,
    eligibilityStatus: 'UNKNOWN',
    verificationStatus: 'UNVERIFIED',
    provenance: null,
    fields: {},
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

  const effectiveField = (
    effectiveValue: unknown,
    sourceValue: unknown,
    overrides: Partial<EffectiveReferenceField> = {},
  ): EffectiveReferenceField => ({
    sourceValue,
    sources: [],
    assertions: [],
    effectiveValue,
    precedence: 'PRIMARY_SOURCE',
    verificationStatus: 'UNVERIFIED',
    sourceProvider: 'FOREVERDB',
    provenance: 'ForeverDB',
    sourceObservedAt: null,
    retrievedAt: null,
    correctionId: null,
    correctionEvidenceKind: null,
    correctionEvidenceUrl: null,
    correctionEvidenceNote: null,
    unresolved: false,
    ...overrides,
  });

  beforeEach(async () => {
    api = {
      items: vi.fn(() => of([])),
      professionReference: vi.fn(() => of([])),
      corrections: vi.fn(() => of([])),
      gatheringAssertions: vi.fn(() => of([])),
      recipes: vi.fn(() => of([])),
      recipeMaterials: vi.fn(() => of([])),
      saveCorrection: vi.fn(() => of({})),
      updateCorrection: vi.fn(() => of({})),
      resolveCorrection: vi.fn(() => of({})),
      confirmCorrection: vi.fn(() => of({})),
      removeCorrection: vi.fn(() => of({})),
      saveGatheringAssertion: vi.fn(() => of({})),
      confirmGatheringAssertion: vi.fn(() => of({})),
      removeGatheringAssertion: vi.fn(() => of({})),
    };
    await TestBed.configureTestingModule({
      imports: [ReferenceDataPage],
      providers: [{ provide: ApiService, useValue: api }],
    }).compileComponents();
    fixture = TestBed.createComponent(ReferenceDataPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  });

  it('distinguishes successful empty data from refresh failure without clearing prior state', () => {
    expect(fixture.nativeElement.textContent).toContain(
      'No missing or conflicting fields found in the loaded records.',
    );
    api.professionReference.mockReturnValue(throwError(() => new Error('unavailable')));
    fixture.componentInstance.load();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain(
      'Refresh failed. Showing the last successfully loaded reference data.',
    );
    expect(fixture.nativeElement.textContent).not.toContain(
      'No missing or conflicting fields found in the loaded records.',
    );
    expect(fixture.componentInstance.loaded()).toBe(true);
  });

  it('does not show empty success states after an initial load failure', async () => {
    api.professionReference.mockReturnValue(throwError(() => new Error('unavailable')));
    const failedFixture = TestBed.createComponent(ReferenceDataPage);
    failedFixture.detectChanges();
    await failedFixture.whenStable();
    failedFixture.detectChanges();

    expect(failedFixture.nativeElement.textContent).toContain(
      'Reference data could not be loaded. Try again.',
    );
    expect(failedFixture.nativeElement.textContent).not.toContain(
      'No missing or conflicting fields found in the loaded records.',
    );
    api.professionReference.mockReturnValue(of([]));
    const retry = Array.from(
      failedFixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.includes('Retry reference data'));
    retry?.click();
    failedFixture.detectChanges();
    expect(failedFixture.componentInstance.loaded()).toBe(true);
    expect(failedFixture.componentInstance.error()).toBeNull();
  });

  it('credits provider-reported recipes without per-record source metadata', () => {
    fixture.componentInstance.recipes.set([
      {
        ...recipe('UNSOURCED_RECIPE', 'Mining'),
        sourceProvider: 'FOREVERDB',
        sources: [],
      },
    ]);
    const browseTab = Array.from(
      fixture.nativeElement.querySelectorAll(
        '.workspace-tabs button',
      ) as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.trim() === 'Browse');
    browseTab?.click();
    fixture.detectChanges();

    expect(
      fixture.nativeElement.querySelector(
        'section.panel app-source-attribution a[href="https://foreverdb.net"]',
      ),
    ).not.toBeNull();
  });

  it('ignores stale reference success and recipe failure after changing professions', () => {
    const oldReference = new Subject<ProfessionReference[]>();
    const oldRecipes = new Subject<ProfessionRecipe[]>();
    const currentReference = reference('Herbalism', 'herbalism-training');
    const currentRecipe = recipe('HERBALISM_RECIPE', 'Herbalism');
    api.professionReference
      .mockReturnValueOnce(oldReference)
      .mockReturnValueOnce(of([currentReference]));
    api.recipes.mockReturnValueOnce(oldRecipes).mockReturnValueOnce(of([currentRecipe]));

    fixture.componentInstance.load();
    fixture.componentInstance.onProfessionChange('Herbalism');
    oldReference.next([reference('Mining', 'mining-training')]);
    oldRecipes.error(new Error('stale failure'));
    fixture.detectChanges();

    expect(fixture.componentInstance.profession).toBe('Herbalism');
    expect(fixture.componentInstance.referenceRows()).toEqual([currentReference]);
    expect(fixture.componentInstance.recipes()).toEqual([currentRecipe]);
    expect(fixture.componentInstance.error()).toBeNull();
    expect(fixture.componentInstance.loading()).toBe(false);
  });

  it('ignores stale reference failure and recipe success after changing professions', () => {
    const oldReference = new Subject<ProfessionReference[]>();
    const oldRecipes = new Subject<ProfessionRecipe[]>();
    const currentReference = reference('Herbalism', 'herbalism-training');
    const currentRecipe = recipe('HERBALISM_RECIPE', 'Herbalism');
    api.professionReference
      .mockReturnValueOnce(oldReference)
      .mockReturnValueOnce(of([currentReference]));
    api.recipes.mockReturnValueOnce(oldRecipes).mockReturnValueOnce(of([currentRecipe]));

    fixture.componentInstance.load();
    fixture.componentInstance.onProfessionChange('Herbalism');
    oldReference.error(new Error('stale failure'));
    oldRecipes.next([recipe('MINING_RECIPE', 'Mining')]);
    fixture.detectChanges();

    expect(fixture.componentInstance.referenceRows()).toEqual([currentReference]);
    expect(fixture.componentInstance.recipes()).toEqual([currentRecipe]);
    expect(fixture.componentInstance.error()).toBeNull();
    expect(fixture.componentInstance.loading()).toBe(false);
  });

  it('keeps recipe materials scoped to the latest recipe selection', () => {
    const oldMaterials = new Subject<RecipeMaterial[]>();
    const first = recipe('MINING_RECIPE_A', 'Mining');
    const second = recipe('MINING_RECIPE_B', 'Mining');
    api.recipeMaterials
      .mockReturnValueOnce(oldMaterials)
      .mockReturnValueOnce(of([material(second.id)]));
    fixture.componentInstance.recipes.set([first, second]);

    fixture.componentInstance.selectRecipe(first);
    fixture.componentInstance.selectRecipe(second);
    oldMaterials.next([material(first.id)]);
    fixture.detectChanges();

    expect(fixture.componentInstance.selectedRecipeId()).toBe(second.id);
    expect(fixture.componentInstance.materialsForRecipeId()).toBe(second.id);
    expect(fixture.componentInstance.materials()).toEqual([material(second.id)]);
  });

  it('ignores a stale recipe-material failure after a newer selection succeeds', () => {
    const oldMaterials = new Subject<RecipeMaterial[]>();
    const first = recipe('MINING_RECIPE_A', 'Mining');
    const second = recipe('MINING_RECIPE_B', 'Mining');
    api.recipeMaterials
      .mockReturnValueOnce(oldMaterials)
      .mockReturnValueOnce(of([material(second.id)]));
    fixture.componentInstance.recipes.set([first, second]);

    fixture.componentInstance.selectRecipe(first);
    fixture.componentInstance.selectRecipe(second);
    oldMaterials.error(new Error('stale failure'));
    fixture.detectChanges();

    expect(fixture.componentInstance.materials()).toEqual([material(second.id)]);
    expect(fixture.componentInstance.error()).toBeNull();
    expect(fixture.componentInstance.loadingMaterials()).toBe(false);
  });

  it('does not let an old correction success reset a newer profession form', () => {
    const pending = new Subject<unknown>();
    api.saveCorrection.mockReturnValue(pending);
    fixture.componentInstance.subjectKey = 'apprentice';
    fixture.componentInstance.fieldName = 'minimumSkill';
    fixture.componentInstance.correctedValue = '35';

    fixture.componentInstance.saveCorrection();
    fixture.componentInstance.onProfessionChange('Herbalism');
    pending.next({});
    fixture.detectChanges();

    expect(fixture.componentInstance.profession).toBe('Herbalism');
    expect(fixture.componentInstance.subjectKey).toBe('apprentice');
    expect(fixture.componentInstance.saving()).toBe(false);
    expect(fixture.componentInstance.error()).toBeNull();
  });

  it('ignores an old correction failure after the profession changes', () => {
    const pending = new Subject<unknown>();
    api.saveCorrection.mockReturnValue(pending);
    fixture.componentInstance.subjectKey = 'apprentice';
    fixture.componentInstance.fieldName = 'minimumSkill';
    fixture.componentInstance.correctedValue = '35';

    fixture.componentInstance.saveCorrection();
    fixture.componentInstance.onProfessionChange('Herbalism');
    pending.error(new Error('stale failure'));
    fixture.detectChanges();

    expect(fixture.componentInstance.profession).toBe('Herbalism');
    expect(fixture.componentInstance.error()).toBeNull();
    expect(fixture.componentInstance.loading()).toBe(false);
  });

  it('saves explicit unknown gathering eligibility for a canonical item', () => {
    fixture.componentInstance.assertionItem.set({
      id: 2771,
      name: 'Silverleaf',
      vendorSellCopper: null,
      retrievedAt: null,
      verificationStatus: 'UNVERIFIED',
    });
    fixture.componentInstance.assertionMinimumSkill = '';
    fixture.componentInstance.assertionEligibility = 'UNKNOWN';

    fixture.componentInstance.saveAssertion();
    fixture.detectChanges();

    expect(api.saveGatheringAssertion).toHaveBeenCalledWith({
      profession: 'Mining',
      canonicalItemId: 2771,
      minimumSkill: null,
      eligibilityStatus: 'UNKNOWN',
      evidenceKind: null,
      evidenceUrl: '',
      evidenceNote: '',
    });

    expect(fixture.nativeElement.textContent).toContain('Gathering reference saved as unverified.');
  });

  it('credits a catalog name without attributing the manual gathering assertion', async () => {
    api.gatheringAssertions.mockReturnValue(
      of([
        {
          id: 1,
          profession: 'Mining',
          subjectKey: 2770,
          displayName: 'Copper Ore',
          itemSourceProvider: 'FOREVERDB',
          minimumSkill: 10,
          eligibilityStatus: 'UNKNOWN',
          verificationStatus: 'UNVERIFIED',
          evidenceKind: 'MANUAL_NOTE',
          evidenceUrl: null,
          evidenceNote: null,
          confirmedAt: null,
          provenance: 'MANUAL',
        },
      ]),
    );
    api.professionReference.mockReturnValue(
      of([
        {
          ...reference('Mining', '2770'),
          subjectType: 'gathering',
          displayName: null,
          sourceDisplayName: 'Copper Ore',
          itemSourceProvider: 'FOREVERDB',
          sourceDisplayNameFromCatalog: true,
          minimumSkill: null,
        },
      ]),
    );
    fixture.componentInstance.load();
    await fixture.whenStable();
    fixture.detectChanges();

    const gatheringTab = Array.from(
      fixture.nativeElement.querySelectorAll(
        '.workspace-tabs button',
      ) as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.trim() === 'Gathering');
    gatheringTab?.click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Catalog item source');
    expect(
      fixture.nativeElement.querySelector(
        '.selected-details app-source-attribution a[href="https://foreverdb.net"]',
      ),
    ).not.toBeNull();
    const gap = Array.from(
      fixture.nativeElement.querySelectorAll('tbody tr') as NodeListOf<HTMLTableRowElement>,
    ).find((row) => row.textContent?.includes('Copper Ore'));
    expect(gap).toBeDefined();
  });

  it('keeps linked ForeverDB provenance in details instead of repeating it in Browse tables', async () => {
    api.professionReference.mockReturnValue(
      of([
        {
          profession: 'Mining',
          subjectType: 'training',
          contextKey: '',
          subjectKey: 'apprentice',
          displayName: 'Apprentice Mining',
          sourceDisplayName: 'Apprentice Mining',
          minimumSkill: 1,
          rankCap: 75,
          eligibilityStatus: 'UNKNOWN',
          verificationStatus: 'UNVERIFIED',
          provenance: 'ForeverDB',
          fields: {
            minimumSkill: {
              sourceValue: 1,
              assertions: [],
              sources: [
                {
                  value: 1,
                  provider: 'FOREVERDB',
                  provenance: 'ForeverDB',
                  sourceObservedAt: '2025-01-01T00:00:00Z',
                  retrievedAt: '2025-01-01T00:01:00Z',
                  verificationStatus: 'UNVERIFIED',
                  eligible: true,
                },
                {
                  value: 2,
                  provider: 'FOREVERDB',
                  provenance: 'Conflicting legacy observation',
                  sourceObservedAt: null,
                  retrievedAt: null,
                  verificationStatus: 'UNVERIFIED',
                  eligible: false,
                },
              ],
              effectiveValue: 1,
              precedence: 'PRIMARY_SOURCE',
              verificationStatus: 'UNVERIFIED',
              sourceProvider: 'FOREVERDB',
              provenance: 'ForeverDB',
              sourceObservedAt: null,
              retrievedAt: null,
              correctionId: null,
              correctionEvidenceKind: null,
              correctionEvidenceUrl: null,
              correctionEvidenceNote: null,
              unresolved: false,
            },
            rankCap: {
              sourceValue: 75,
              assertions: [],
              sources: [],
              effectiveValue: 75,
              precedence: 'PRIMARY_SOURCE',
              verificationStatus: 'UNVERIFIED',
              sourceProvider: 'FOREVERDB',
              provenance: 'ForeverDB',
              sourceObservedAt: null,
              retrievedAt: null,
              correctionId: null,
              correctionEvidenceKind: null,
              correctionEvidenceUrl: null,
              correctionEvidenceNote: null,
              unresolved: false,
            },
          },
        },
      ]),
    );
    api.corrections.mockReturnValue(
      of([
        {
          id: 8,
          profession: 'Mining',
          subjectType: 'training',
          contextKey: '',
          subjectKey: 'apprentice',
          fieldName: 'minimumSkill',
          correctedValue: '2',
          evidenceKind: 'EXTERNAL_REFERENCE',
          evidenceUrl: 'https://foreverdb.net/reference',
          evidenceNote: null,
          precedence: 'MANUAL',
          state: 'ACTIVE',
          resolutionIssue: null,
          verificationStatus: 'UNVERIFIED',
          confirmedAt: null,
        },
      ]),
    );
    fixture.componentInstance.load();
    await fixture.whenStable();
    const reviewTab = Array.from(
      fixture.nativeElement.querySelectorAll(
        '.workspace-tabs button',
      ) as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.trim() === 'Review');
    reviewTab?.click();
    fixture.detectChanges();

    const gapRow = Array.from(
      fixture.nativeElement.querySelectorAll('tbody tr') as NodeListOf<HTMLTableRowElement>,
    ).find((row) => row.textContent?.includes('Conflicting'));
    expect(gapRow).toBeDefined();
    gapRow?.querySelector('button')?.click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Apprentice Mining');
    expect(fixture.nativeElement.textContent).toContain('Minimum skill');
    const link = fixture.nativeElement.querySelector(
      'app-source-attribution a[href="https://foreverdb.net"]',
    ) as HTMLAnchorElement | null;
    expect(link?.textContent).toBe('ForeverDB.net');
    expect(fixture.nativeElement.textContent).toContain('Conflicting legacy observation');
    expect(fixture.nativeElement.textContent).toContain('Source observation: 2');
    const observedAt = '2025-01-01T00:00:00Z';
    const time = fixture.nativeElement.querySelector(
      `time[datetime="${observedAt}"]`,
    ) as HTMLTimeElement | null;
    expect(time?.textContent?.trim()).toBe(formatDateTime(observedAt));
    expect(time?.title).toBe(observedAt);
    expect(
      fixture.nativeElement.querySelectorAll(
        'app-source-attribution a[href="https://foreverdb.net"]',
      ).length,
    ).toBeGreaterThan(1);
    const correctionsTab = Array.from(
      fixture.nativeElement.querySelectorAll(
        '.workspace-tabs button',
      ) as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.trim() === 'Corrections');
    correctionsTab?.click();
    fixture.detectChanges();
    const manualSection = fixture.nativeElement.querySelector('.corrections-layout');
    expect(manualSection?.textContent).toContain('Open evidence');
    expect(
      manualSection?.querySelector('a[href="https://foreverdb.net/reference"]'),
    ).not.toBeNull();
    expect(manualSection?.querySelector('app-source-attribution a')).toBeNull();
    const browseTab = Array.from(
      fixture.nativeElement.querySelectorAll(
        '.workspace-tabs button',
      ) as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.trim() === 'Browse');
    browseTab?.click();
    fixture.detectChanges();
    const rankCap = Array.from(
      fixture.nativeElement.querySelectorAll('tr') as NodeListOf<HTMLTableRowElement>,
    ).find((row) => row.textContent?.includes('Rank cap'));
    expect(rankCap?.textContent).toContain('Provider');
    expect(
      fixture.nativeElement.querySelectorAll(
        '.browse-layout table app-source-attribution a[href="https://foreverdb.net"]',
      ).length,
    ).toBe(0);
    expect(
      fixture.nativeElement.querySelector(
        '.browse-layout .detail-panel details.data-details app-source-attribution a[href="https://foreverdb.net"]',
      ),
    ).not.toBeNull();
    const minimumSkillRow = Array.from(
      fixture.nativeElement.querySelectorAll('tr') as NodeListOf<HTMLTableRowElement>,
    ).find((row) => row.textContent?.includes('Minimum skill'));
    const correctionButton = minimumSkillRow?.querySelector('button') as HTMLButtonElement | null;
    correctionButton?.click();
    fixture.detectChanges();
    expect(fixture.componentInstance.subjectKey).toBe('apprentice');
    expect(fixture.componentInstance.fieldName).toBe('minimumSkill');
    expect(fixture.componentInstance.correctionOpen()).toBe(true);
  });

  it('selects a recipe and loads its materials for contextual correction', async () => {
    const recipe = {
      id: 'MINING_RECIPE',
      profession: 'Mining',
      name: 'Copper Smelting',
      learnedSkill: 1,
      outputQuantity: 1,
      outputItemId: 2840,
      outputItemName: 'Copper Bar',
      outputItemSourceProvider: 'FOREVERDB',
      outputItemSourceObservedAt: null,
      outputItemRetrievedAt: null,
      verificationStatus: null,
      provenance: null,
      effectiveFields: {},
    };
    api.recipes.mockReturnValue(of([recipe]));
    api.recipeMaterials.mockReturnValue(
      of([
        {
          recipeId: 'MINING_RECIPE',
          profession: 'Mining',
          itemId: 2770,
          name: 'Copper Ore',
          quantity: 1,
          itemSourceProvider: 'FOREVERDB',
          itemSourceObservedAt: null,
          itemRetrievedAt: null,
          verificationStatus: null,
          provenance: null,
          effectiveFields: {},
        },
      ]),
    );
    fixture.componentInstance.load();
    await fixture.whenStable();
    fixture.componentInstance.view.set('browse');
    fixture.detectChanges();
    fixture.componentInstance.beginRecipeCorrection(recipe, 'name');
    expect(fixture.componentInstance.subjectType).toBe('recipe');
    expect(fixture.componentInstance.subjectKey).toBe('MINING_RECIPE');
    expect(fixture.componentInstance.fieldName).toBe('name');

    fixture.componentInstance.selectRecipe(recipe);
    await fixture.whenStable();
    fixture.detectChanges();
    expect(api.recipeMaterials).toHaveBeenCalledWith('MINING_RECIPE');
    expect(fixture.nativeElement.textContent).toContain('Copper Ore');
    const materialRow = Array.from(
      fixture.nativeElement.querySelectorAll(
        '.materials-section table tbody tr',
      ) as NodeListOf<HTMLTableRowElement>,
    ).find((row) => row.textContent?.includes('Copper Ore'));
    expect(materialRow?.textContent).toContain('Provider');
    expect(
      materialRow?.querySelector('app-source-attribution a[href="https://foreverdb.net"]'),
    ).toBeNull();
    const materialDetails = fixture.nativeElement.querySelector(
      'details.compact-details',
    ) as HTMLDetailsElement | null;
    expect(
      materialDetails?.querySelector('app-source-attribution a[href="https://foreverdb.net"]'),
    ).not.toBeNull();
  });

  it('filters issues before pagination and distinguishes missing, unresolved and conflicting values', () => {
    const missing = Array.from({ length: 13 }, (_, index) => ({
      ...reference('Mining', `training-${index + 1}`),
      displayName: `Record ${String(index + 1).padStart(2, '0')}`,
      minimumSkill: null,
    }));
    const unresolved = {
      ...reference('Mining', 'unresolved'),
      displayName: 'Unresolved Record',
      minimumSkill: null,
      fields: {
        minimumSkill: effectiveField(null, null, {
          precedence: 'NONE',
          sourceProvider: null,
          provenance: null,
          unresolved: true,
        }),
      },
    };
    const conflicting = {
      ...reference('Mining', 'conflicting'),
      displayName: 'Conflicting Record',
      minimumSkill: 12,
      fields: {
        minimumSkill: effectiveField(12, 12, {
          sources: [
            {
              value: 12,
              provider: 'FOREVERDB',
              provenance: 'Current observation',
              sourceObservedAt: null,
              retrievedAt: null,
              verificationStatus: 'UNVERIFIED',
              eligible: true,
            },
            {
              value: 14,
              provider: 'FOREVERDB',
              provenance: 'Conflicting observation',
              sourceObservedAt: null,
              retrievedAt: null,
              verificationStatus: 'UNVERIFIED',
              eligible: false,
            },
          ],
        }),
      },
    };
    fixture.componentInstance.referenceRows.set([...missing, unresolved, conflicting]);
    fixture.detectChanges();

    expect(fixture.componentInstance.filteredGaps()).toHaveLength(15);
    expect(fixture.componentInstance.visibleGaps()).toHaveLength(12);
    fixture.componentInstance.nextReviewPage();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Record 13');

    fixture.componentInstance.setReviewSearch('Record 01');
    fixture.detectChanges();
    expect(fixture.componentInstance.reviewPage()).toBe(0);
    expect(fixture.componentInstance.filteredGaps().map((gap) => gap.name)).toEqual(['Record 01']);

    fixture.componentInstance.setReviewSearch('');
    fixture.componentInstance.setIssueTypeFilter('UNRESOLVED');
    fixture.detectChanges();
    expect(fixture.componentInstance.filteredGaps().map((gap) => gap.status)).toEqual([
      'UNRESOLVED',
    ]);
    fixture.componentInstance.setIssueTypeFilter('CONFLICTING');
    fixture.detectChanges();
    expect(fixture.componentInstance.filteredGaps().map((gap) => gap.status)).toEqual([
      'CONFLICTING',
    ]);
    expect(fixture.componentInstance.selectedGapForDetails()?.reason).toBe(
      'Conflicting source observations',
    );
  });

  it('filters and selects Browse records, and retains manual precedence and unknown-versus-zero values', () => {
    const records = Array.from({ length: 16 }, (_, index) => ({
      ...reference('Mining', `browse-${index + 1}`),
      displayName: `Browse record ${String(index + 1).padStart(2, '0')}`,
    }));
    const overridden = {
      ...reference('Mining', 'override'),
      displayName: 'Copper Ore',
      minimumSkill: 0,
      fields: {
        minimumSkill: effectiveField(0, 40, {
          precedence: 'MANUAL',
          sourceProvider: null,
          sources: [
            {
              value: 40,
              provider: 'FOREVERDB',
              provenance: 'Provider value',
              sourceObservedAt: null,
              retrievedAt: null,
              verificationStatus: 'UNVERIFIED',
              eligible: true,
            },
          ],
        }),
      },
    };
    fixture.componentInstance.referenceRows.set([...records, overridden]);
    fixture.componentInstance.view.set('browse');
    fixture.detectChanges();

    expect(fixture.componentInstance.filteredBrowseRecords()).toHaveLength(17);
    expect(fixture.componentInstance.visibleBrowseRecords()).toHaveLength(15);
    fixture.componentInstance.nextBrowsePage();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Browse record 16');

    fixture.componentInstance.setBrowseSearch('Copper Ore');
    fixture.detectChanges();
    expect(fixture.componentInstance.filteredBrowseRecords()).toHaveLength(1);
    expect(fixture.componentInstance.selectedBrowseForDetails()?.name).toBe('Copper Ore');
    expect(fixture.nativeElement.textContent).toContain('Manual override');
    expect(fixture.nativeElement.textContent).toContain('Underlying value: 40');
    expect(fixture.componentInstance.fieldValue('minimumSkill', 0)).toBe('0');
    expect(fixture.componentInstance.fieldValue('minimumSkill', null)).toBe('--');
    expect(fixture.componentInstance.fieldValue('eligibilityStatus', 'UNKNOWN')).toBe('Unknown');
    expect(fixture.componentInstance.fieldLabel('eligibilityStatus')).toBe('Reference eligibility');
  });

  it('keeps provider links out of default tables while retaining detailed provenance', () => {
    const source = {
      value: 1,
      provider: 'FOREVERDB',
      provenance: 'ForeverDB',
      sourceObservedAt: '2025-01-01T00:00:00Z',
      retrievedAt: '2025-01-01T00:01:00Z',
      verificationStatus: 'UNVERIFIED',
      eligible: true,
    };
    const providerReference = {
      ...reference('Mining', 'copper-ore'),
      subjectType: 'gathering',
      displayName: 'Copper Ore',
      itemSourceProvider: 'FOREVERDB',
      fields: {
        minimumSkill: effectiveField(1, 1, { sources: [source] }),
      },
    } satisfies ProfessionReference;
    fixture.componentInstance.referenceRows.set([providerReference]);
    fixture.detectChanges();

    const tableAttributions = () =>
      fixture.nativeElement.querySelectorAll(
        'table app-source-attribution a[href="https://foreverdb.net"]',
      ).length;
    expect(tableAttributions()).toBe(0);

    fixture.componentInstance.view.set('browse');
    fixture.componentInstance.setBrowseSearch('Copper Ore');
    fixture.detectChanges();
    expect(tableAttributions()).toBe(0);
    expect(fixture.nativeElement.querySelector('.detail-panel table')?.textContent).toContain(
      'Provider',
    );
    expect(
      fixture.nativeElement.querySelector(
        '.detail-panel details.data-details app-source-attribution a[href="https://foreverdb.net"]',
      ),
    ).not.toBeNull();

    fixture.componentInstance.view.set('corrections');
    fixture.detectChanges();
    expect(tableAttributions()).toBe(0);

    fixture.componentInstance.view.set('gathering');
    fixture.detectChanges();
    expect(tableAttributions()).toBe(0);
    const referenceRow = Array.from(
      fixture.nativeElement.querySelectorAll('table tbody tr') as NodeListOf<HTMLTableRowElement>,
    ).find((row) => row.textContent?.includes('Copper Ore'));
    expect(referenceRow?.textContent).toContain('Provider');
  });

  it('uses bounded debounced keyboard catalog search for gathering references', async () => {
    const item = {
      id: 2771,
      name: 'Silverleaf',
      vendorSellCopper: null,
      retrievedAt: null,
      verificationStatus: 'UNVERIFIED',
    };
    api.items.mockReturnValue(of([item]));
    const gatheringTab = Array.from(
      fixture.nativeElement.querySelectorAll(
        '.workspace-tabs button',
      ) as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.trim() === 'Gathering');
    gatheringTab?.click();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('#gathering-catalog-search')).toBeNull();
    fixture.componentInstance.openAssertionForm();
    fixture.detectChanges();

    const input = fixture.nativeElement.querySelector(
      '#gathering-catalog-search',
    ) as HTMLInputElement;
    input.value = 'co';
    input.dispatchEvent(new Event('input', { bubbles: true }));
    await new Promise((resolve) => setTimeout(resolve, 270));
    expect(api.items).not.toHaveBeenCalled();

    input.value = 'sil';
    input.dispatchEvent(new Event('input', { bubbles: true }));
    await new Promise((resolve) => setTimeout(resolve, 270));
    fixture.detectChanges();
    expect(api.items).toHaveBeenCalledWith('sil', 20, 0);

    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    fixture.detectChanges();
    expect(fixture.componentInstance.assertionItem()?.id).toBe(2771);
    expect(fixture.nativeElement.textContent).toContain('Selected catalog item: Silverleaf');

    fixture.componentInstance.assertionMinimumSkill = '0';
    const save = Array.from(
      fixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.includes('Save reference'));
    save?.click();
    fixture.detectChanges();
    expect(api.saveGatheringAssertion).toHaveBeenCalledWith({
      profession: 'Mining',
      canonicalItemId: 2771,
      minimumSkill: 0,
      eligibilityStatus: 'UNKNOWN',
      evidenceKind: null,
      evidenceUrl: '',
      evidenceNote: '',
    });
    expect(fixture.componentInstance.assertionItem()).toBeNull();
  });

  it('preserves correction drafts when a save fails', () => {
    api.saveCorrection.mockReturnValue(throwError(() => new Error('rejected')));
    fixture.componentInstance.subjectKey = 'apprentice';
    fixture.componentInstance.correctedValue = '35';
    fixture.componentInstance.evidenceNote = 'Observed in game';

    fixture.componentInstance.saveCorrection();
    fixture.detectChanges();

    expect(fixture.componentInstance.subjectKey).toBe('apprentice');
    expect(fixture.componentInstance.correctedValue).toBe('35');
    expect(fixture.componentInstance.evidenceNote).toBe('Observed in game');
    expect(fixture.nativeElement.textContent).toContain('could not be saved');
  });
});

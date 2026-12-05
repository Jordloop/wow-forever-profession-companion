import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, Subject, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  ApiService,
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
    expect(sourceAttributionForSources([
      { provider: 'FOREVERDB' },
      { provider: 'TK' },
      { provenance: 'Auction House TK' },
    ])).toEqual(['foreverdb', 'tk']);
  });

  let fixture: ComponentFixture<ReferenceDataPage>;
  let api: {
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

  beforeEach(async () => {
    api = {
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
      'No provider or manual reference data is currently available.',
    );
    api.professionReference.mockReturnValue(throwError(() => new Error('unavailable')));
    fixture.componentInstance.load();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain(
      'Refresh failed. Showing the last successfully loaded reference data.',
    );
    expect(fixture.nativeElement.textContent).not.toContain(
      'No provider or manual reference data is currently available.',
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
      'No provider or manual reference data is currently available.',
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
    const browseRecipes = Array.from(
      fixture.nativeElement.querySelectorAll('summary') as NodeListOf<HTMLElement>,
    ).find((summary) => summary.textContent?.includes('Browse recipes and materials'));
    browseRecipes?.click();
    fixture.detectChanges();

    expect(
      fixture.nativeElement
        .querySelector('section.panel app-source-attribution a[href="https://foreverdb.net"]'),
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
    fixture.componentInstance.assertionItemId = '2771';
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

    const section = Array.from(
      fixture.nativeElement.querySelectorAll('details') as NodeListOf<HTMLDetailsElement>,
    ).find(
      (detail) => detail.querySelector('summary')?.textContent?.trim() === 'Gathering assertions',
    );
    expect(section?.textContent).toContain('Catalog name source:');
    expect(section?.querySelector('a[href="https://foreverdb.net"]')).not.toBeNull();
    const gap = Array.from(
      fixture.nativeElement.querySelectorAll('tbody tr') as NodeListOf<HTMLTableRowElement>,
    ).find((row) => row.textContent?.includes('Copper Ore'));
    expect(gap?.querySelector('a[href="https://foreverdb.net"]')).not.toBeNull();
  });

  it('renders the required linked ForeverDB attribution beside source values', async () => {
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
    fixture.detectChanges();

    const gapRow = Array.from(
      fixture.nativeElement.querySelectorAll('tbody tr') as NodeListOf<HTMLTableRowElement>,
    ).find((row) => row.textContent?.includes('Conflicting source observations'));
    expect(gapRow).toBeDefined();
    gapRow?.querySelector('button')?.click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Apprentice Mining · minimumSkill');
    const link = fixture.nativeElement.querySelector(
      'app-source-attribution a[href="https://foreverdb.net"]',
    ) as HTMLAnchorElement | null;
    expect(link?.textContent).toBe('ForeverDB.net');
    expect(fixture.nativeElement.textContent).toContain('Conflicting legacy observation');
    expect(fixture.nativeElement.textContent).toContain('Source observation: 2');
    expect(fixture.nativeElement.textContent).toContain('Open evidence');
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
    const manualSection = Array.from(
      fixture.nativeElement.querySelectorAll('details') as NodeListOf<HTMLDetailsElement>,
    ).find((section) =>
      section.querySelector('summary')?.textContent?.includes('Manual corrections'),
    );
    expect(
      manualSection?.querySelector('a[href="https://foreverdb.net/reference"]'),
    ).not.toBeNull();
    expect(manualSection?.querySelector('app-source-attribution a')).toBeNull();
    const rankCap = Array.from(
      fixture.nativeElement.querySelectorAll('.field-detail') as NodeListOf<HTMLElement>,
    ).find((field) => field.textContent?.includes('rankCap:'));
    expect(
      rankCap?.querySelector('app-source-attribution a[href="https://foreverdb.net"]'),
    ).not.toBeNull();
    const buttons = fixture.nativeElement.querySelectorAll(
      'button',
    ) as NodeListOf<HTMLButtonElement>;
    const correctionButton = Array.from(buttons).find((button) =>
      button.textContent?.includes('Correct this field'),
    );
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
    fixture.componentInstance.beginRecipeCorrection(recipe, 'name');
    expect(fixture.componentInstance.subjectType).toBe('recipe');
    expect(fixture.componentInstance.subjectKey).toBe('MINING_RECIPE');
    expect(fixture.componentInstance.fieldName).toBe('name');

    fixture.componentInstance.selectRecipe(recipe);
    await fixture.whenStable();
    fixture.detectChanges();
    expect(api.recipeMaterials).toHaveBeenCalledWith('MINING_RECIPE');
    expect(fixture.nativeElement.textContent).toContain('Copper Ore');
    expect(fixture.nativeElement.textContent).toContain('ForeverDB.net');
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

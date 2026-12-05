import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, Subject, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  ApiService,
  type EffectiveReferenceField,
  type ProfessionReference,
  type ProfessionRecipe,
  type RecipeMaterial,
} from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { formatDateTime } from '../../shared/formatting';
import { ProfessionsPage } from './professions';

describe('ProfessionsPage effective reference consumption', () => {
  let fixture: ComponentFixture<ProfessionsPage>;
  let api: {
    recipes: ReturnType<typeof vi.fn>;
    professionReference: ReturnType<typeof vi.fn>;
    recipeMaterials: ReturnType<typeof vi.fn>;
    character: ReturnType<typeof vi.fn>;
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

  beforeEach(async () => {
    api = {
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
      providers: [{ provide: ApiService, useValue: api }],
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
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Corrected recipe name');
    expect(fixture.nativeElement.textContent).toContain('Learned skill: 25');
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
    fixture.detectChanges();

    expect(
      fixture.nativeElement
        .querySelector('.reference app-source-attribution a[href="https://foreverdb.net"]'),
    ).not.toBeNull();
  });

  it('renders effective material quantities rather than their source values', async () => {
    const buttons = Array.from(
      fixture.nativeElement.querySelectorAll('button'),
    ) as HTMLButtonElement[];
    const button = buttons.find((element) => element.textContent?.includes('Show materials'));
    button?.click();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('8 × Copper Ore');
  });

  it('credits a source value even when observations are not separately listed', () => {
    fixture.componentInstance.recipes.update((recipes) =>
      recipes.map((item) => ({
        ...item,
        effectiveFields: { learnedSkill: { ...providerField(25), sources: [] } },
      })),
    );
    fixture.detectChanges();
    const field = fixture.nativeElement.querySelector('.field-detail') as HTMLElement;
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
    fixture.detectChanges();
    const reference = Array.from(
      fixture.nativeElement.querySelectorAll('.reference') as NodeListOf<HTMLElement>,
    ).find((element) => element.textContent?.includes('Copper Ore'));
    expect(reference?.querySelector('a[href="https://foreverdb.net"]')).not.toBeNull();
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

  it('hides profession data when no character is selected', async () => {
    TestBed.inject(ApplicationContext).selectCharacter(null);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain(
      'Select a character before opening profession features.',
    );
    expect(fixture.nativeElement.textContent).not.toContain('Corrected recipe name');
    expect(fixture.componentInstance.recipes()).toEqual([]);
    expect(fixture.componentInstance.referenceData()).toEqual([]);
  });

  it('ignores profession data responses from a previous character selection', () => {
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

    expect(fixture.componentInstance.recipes()).not.toContain(oldRecipe);
    expect(fixture.componentInstance.referenceData()).toEqual([]);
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
});

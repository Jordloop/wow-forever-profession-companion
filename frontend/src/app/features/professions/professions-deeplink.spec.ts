import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { NEVER, of } from 'rxjs';
import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  ApiService,
  type ProfessionRecipe,
  type ProfessionReference,
} from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { InventoryDrafts } from '../inventory/inventory-drafts';
import { SynchronizationCoordinator } from '../../core/synchronization-coordinator';
import { ProfessionsPage } from './professions';

const tailoringRecipe: ProfessionRecipe = {
  id: 'TAILOR-1',
  profession: 'Tailoring',
  name: 'Tailoring Shirt',
  learnedSkill: 25,
  outputQuantity: 1,
  outputItemId: 2840,
  outputItemName: 'Bronze Bar',
  outputItemSourceProvider: null,
  outputItemSourceObservedAt: null,
  outputItemRetrievedAt: null,
  verificationStatus: 'UNVERIFIED',
  provenance: null,
  effectiveFields: {},
};

const gatheringReference: ProfessionReference = {
  profession: 'Tailoring',
  subjectType: 'gathering',
  contextKey: 'DEFAULT',
  subjectKey: '2770',
  displayName: 'Copper Ore',
  sourceDisplayName: 'Copper Ore',
  minimumSkill: 1,
  rankCap: null,
  eligibilityStatus: 'ELIGIBLE',
  verificationStatus: 'VERIFIED',
  provenance: 'Reference data',
  fields: {},
};

describe('Professions contextual navigation', () => {
  afterEach(() => TestBed.resetTestingModule());

  const setup = async (target: 'recipe' | 'resource') => {
    const api = {
      recipes: vi.fn(() => of([tailoringRecipe])),
      professionReference: vi.fn(() => of([gatheringReference])),
      recipeMaterials: vi.fn(() =>
        of([
          {
            recipeId: 'TAILOR-1',
            profession: 'Tailoring',
            itemId: 2770,
            name: 'Copper Ore',
            itemSourceProvider: null,
            itemSourceObservedAt: null,
            itemRetrievedAt: null,
            quantity: 2,
            verificationStatus: null,
            provenance: null,
            effectiveFields: {},
          },
        ]),
      ),
      character: vi.fn(() =>
        of({ id: 'test-character', name: 'Test Character', professions: [], inventory: [] }),
      ),
      profitability: vi.fn(() => NEVER),
      acquisition: vi.fn(() => NEVER),
      market: vi.fn(() => of(null)),
      item: vi.fn(() => of({ id: 2770, name: 'Copper Ore', vendorSellCopper: null })),
      watchlist: vi.fn(() => of([])),
      addWatchlist: vi.fn(() => of({})),
      removeWatchlist: vi.fn(() => of(undefined)),
    };

    await TestBed.configureTestingModule({
      providers: [
        provideRouter([{ path: 'professions', component: ProfessionsPage }]),
        { provide: ApiService, useValue: api },
        { provide: InventoryDrafts, useValue: { savedVersionFor: () => 0 } },
        { provide: SynchronizationCoordinator, useValue: { workflows: signal([]) } },
      ],
    }).compileComponents();
    TestBed.inject(ApplicationContext).selectCharacter('test-character');
    const harness = await RouterTestingHarness.create();
    const query =
      target === 'recipe'
        ? '/professions?profession=Tailoring&recipeId=TAILOR-1'
        : '/professions?profession=Tailoring&resourceId=2770';
    const component = await harness.navigateByUrl(query, ProfessionsPage);
    await harness.fixture.whenStable();
    harness.fixture.detectChanges();
    return { component, harness, api };
  };

  it('opens the requested dynamic-profession recipe and its materials', async () => {
    const { component, harness, api } = await setup('recipe');
    expect(api.recipes).toHaveBeenCalledWith('Tailoring');
    expect(component.selectedRecipe()).toBe('TAILOR-1');
    expect(harness.routeNativeElement?.textContent).toContain('Tailoring Shirt');
    expect(harness.routeNativeElement?.textContent).toContain('Copper Ore');
  });

  it('opens the requested gathering resource from its contextual link', async () => {
    const { component, harness, api } = await setup('resource');
    expect(api.professionReference).toHaveBeenCalledWith('Tailoring');
    expect(component.selectedReference()?.subjectKey).toBe('2770');
    expect(harness.routeNativeElement?.textContent).toContain('Copper Ore');
    expect(harness.routeNativeElement?.textContent).toContain('View in Market');
  });
});

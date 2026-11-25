import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiService, type EffectiveReferenceField } from '../../core/api.service';
import { ProfessionsPage } from './professions';

describe('ProfessionsPage effective reference consumption', () => {
  let fixture: ComponentFixture<ProfessionsPage>;
  let api: {
    recipes: ReturnType<typeof vi.fn>;
    professionReference: ReturnType<typeof vi.fn>;
    recipeMaterials: ReturnType<typeof vi.fn>;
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
    fixture = TestBed.createComponent(ProfessionsPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  });

  it('renders effective recipe values and contextual ForeverDB attribution', () => {
    expect(fixture.nativeElement.textContent).toContain('Corrected recipe name');
    expect(fixture.nativeElement.textContent).toContain('Learned skill: 25');
    const link = fixture.nativeElement.querySelector(
      'app-source-attribution a[href="https://foreverdb.net"]',
    ) as HTMLAnchorElement | null;
    expect(link?.textContent).toBe('ForeverDB.net');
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
});

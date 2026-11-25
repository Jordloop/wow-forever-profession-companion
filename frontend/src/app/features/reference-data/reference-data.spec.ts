import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiService } from '../../core/api.service';
import { ReferenceDataPage } from './reference-data';

describe('ReferenceDataPage', () => {
  let fixture: ComponentFixture<ReferenceDataPage>;
  let api: {
    professionReference: ReturnType<typeof vi.fn>;
    corrections: ReturnType<typeof vi.fn>;
    gatheringAssertions: ReturnType<typeof vi.fn>;
    saveCorrection: ReturnType<typeof vi.fn>;
    updateCorrection: ReturnType<typeof vi.fn>;
    resolveCorrection: ReturnType<typeof vi.fn>;
    confirmCorrection: ReturnType<typeof vi.fn>;
    removeCorrection: ReturnType<typeof vi.fn>;
    saveGatheringAssertion: ReturnType<typeof vi.fn>;
    confirmGatheringAssertion: ReturnType<typeof vi.fn>;
    promoteGatheringAssertion: ReturnType<typeof vi.fn>;
    removeGatheringAssertion: ReturnType<typeof vi.fn>;
  };

  beforeEach(async () => {
    api = {
      professionReference: vi.fn(() => of([])),
      corrections: vi.fn(() => of([])),
      gatheringAssertions: vi.fn(() => of([])),
      saveCorrection: vi.fn(() => of({})),
      updateCorrection: vi.fn(() => of({})),
      resolveCorrection: vi.fn(() => of({})),
      confirmCorrection: vi.fn(() => of({})),
      removeCorrection: vi.fn(() => of({})),
      saveGatheringAssertion: vi.fn(() => of({})),
      confirmGatheringAssertion: vi.fn(() => of({})),
      promoteGatheringAssertion: vi.fn(() => of({})),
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

  it('distinguishes an empty reference workspace from a failed load', () => {
    expect(fixture.nativeElement.textContent).toContain(
      'No provider or manual reference data is currently available.',
    );
    api.professionReference.mockReturnValue(throwError(() => new Error('unavailable')));
    fixture.componentInstance.load();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain(
      'Reference data could not be loaded. Try again.',
    );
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
              sources: [
                {
                  value: 1,
                  provider: 'FOREVERDB',
                  provenance: 'ForeverDB',
                  sourceObservedAt: null,
                  retrievedAt: null,
                  verificationStatus: 'UNVERIFIED',
                  eligible: true,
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
          },
        },
      ]),
    );
    fixture.componentInstance.load();
    await fixture.whenStable();
    fixture.detectChanges();

    const link = fixture.nativeElement.querySelector(
      'app-source-attribution a[href="https://foreverdb.net"]',
    ) as HTMLAnchorElement | null;
    expect(link?.textContent).toBe('ForeverDB.net');
  });
});

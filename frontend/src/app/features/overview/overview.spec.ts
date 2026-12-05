import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { describe, expect, it } from 'vitest';
import { ApiService } from '../../core/api.service';
import { SynchronizationCoordinator } from '../../core/synchronization-coordinator';
import { OverviewPage } from './overview';

describe('OverviewPage market status', () => {
  it('does not claim cached market data is unavailable when synchronization is unconfigured', async () => {
    await TestBed.configureTestingModule({
      imports: [OverviewPage],
      providers: [
        {
          provide: ApiService,
          useValue: {
            syncStatus: () => of([]),
            syncExecutions: () => of([]),
            syncAttempts: () => of([]),
          },
        },
      ],
    }).compileComponents();
    const coordinator = TestBed.inject(SynchronizationCoordinator);
    coordinator.workflows.set([
      {
        workflow: 'current-market',
        datasetKey: 'US|Normal|Alliance',
        provider: 'TK',
        availability: 'NOT_CONFIGURED',
        status: 'SUCCEEDED',
        phase: null,
        progressCurrent: null,
        progressTotal: null,
        activeExecutionId: null,
        lastAttemptAt: '2026-12-05T05:38:19Z',
        lastSuccessAt: '2026-12-05T05:38:19Z',
        observedAt: '2026-12-05T05:05:00Z',
        retrievedAt: '2026-12-05T05:37:11Z',
        publishedAt: '2026-12-05T05:38:19Z',
        nextEligibleAt: '2099-12-05T05:53:19Z',
        contentFingerprint: null,
        cached: false,
        failureReason: null,
        coverage: null,
      },
    ]);
    const fixture = TestBed.createComponent(OverviewPage);
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Cached market data is available');
    expect(fixture.nativeElement.textContent).toContain('synchronization is unavailable');
    expect(fixture.nativeElement.textContent).not.toContain(
      'No provider data has been synchronized',
    );
  });
});

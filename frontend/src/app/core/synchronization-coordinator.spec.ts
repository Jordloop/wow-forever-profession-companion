import { TestBed } from '@angular/core/testing';
import { NEVER, Subject, of } from 'rxjs';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiService, SyncExecution, SyncProviderAttempt, SyncWorkflowStatus } from './api.service';
import { SynchronizationCoordinator } from './synchronization-coordinator';

describe('SynchronizationCoordinator polling', () => {
  afterEach(() => {
    TestBed.resetTestingModule();
    vi.useRealTimers();
  });

  it('keeps a slow status request alive across polling ticks and resumes after it completes', async () => {
    const statusResponse = new Subject<SyncWorkflowStatus[]>();
    const executionsResponse = new Subject<never[]>();
    const attemptsResponse = new Subject<SyncProviderAttempt[]>();
    const activeStatus: SyncWorkflowStatus = {
      workflow: 'current-market',
      datasetKey: 'US|Normal|Alliance',
      provider: 'test-provider',
      availability: 'READY',
      status: 'RUNNING',
      phase: 'FETCHING',
      progressCurrent: 1,
      progressTotal: 2,
      activeExecutionId: 'active-run',
      lastAttemptAt: null,
      lastSuccessAt: null,
      observedAt: null,
      retrievedAt: null,
      publishedAt: null,
      nextEligibleAt: null,
      contentFingerprint: null,
      cached: false,
      coverage: null,
      failureReason: null,
    };
    const api = {
      syncStatus: vi
        .fn()
        .mockReturnValueOnce(statusResponse)
        .mockReturnValue(of([activeStatus])),
      syncExecutions: vi.fn().mockReturnValueOnce(executionsResponse).mockReturnValue(of([])),
      syncAttempts: vi.fn().mockReturnValueOnce(attemptsResponse).mockReturnValue(of([])),
      triggerSync: vi.fn(),
      syncExecution: vi.fn(),
    };
    await TestBed.configureTestingModule({
      providers: [{ provide: ApiService, useValue: api }],
    }).compileComponents();
    vi.useFakeTimers();
    const coordinator = TestBed.inject(SynchronizationCoordinator);

    await vi.advanceTimersByTimeAsync(0);
    await vi.advanceTimersByTimeAsync(9000);
    expect(api.syncStatus).toHaveBeenCalledTimes(1);

    statusResponse.next([activeStatus]);
    executionsResponse.next([]);
    attemptsResponse.next([]);
    statusResponse.complete();
    executionsResponse.complete();
    attemptsResponse.complete();
    await Promise.resolve();
    expect(coordinator.workflows()).toEqual([activeStatus]);

    await vi.advanceTimersByTimeAsync(3000);
    expect(api.syncStatus).toHaveBeenCalledTimes(2);
  });

  it('releases a stalled refresh after its timeout so later polling can recover', async () => {
    const api = {
      syncStatus: vi.fn(() => NEVER),
      syncExecutions: vi.fn(() => NEVER),
      syncAttempts: vi.fn(() => NEVER),
      triggerSync: vi.fn(),
      syncExecution: vi.fn(),
    };
    await TestBed.configureTestingModule({
      providers: [{ provide: ApiService, useValue: api }],
    }).compileComponents();
    vi.useFakeTimers();
    const coordinator = TestBed.inject(SynchronizationCoordinator);

    await vi.advanceTimersByTimeAsync(15000);

    expect(api.syncStatus.mock.calls.length).toBeGreaterThan(1);
    expect(coordinator.error()).toContain('timed out');
  });

  it('does not let a pre-trigger status response overwrite the newer execution', () => {
    const staleStatus = new Subject<SyncWorkflowStatus[]>();
    const staleExecutions = new Subject<SyncExecution[]>();
    const staleAttempts = new Subject<SyncProviderAttempt[]>();
    const queuedRun: SyncExecution = {
      id: 'queued-run',
      workflow: 'current-market',
      datasetKey: 'US|Normal|Alliance',
      triggerType: 'MANUAL',
      provider: 'test-provider',
      correlationId: 'correlation',
      status: 'QUEUED',
      phase: 'QUEUED',
      progressCurrent: null,
      progressTotal: null,
      queuedAt: '2026-11-25T10:00:00Z',
      startedAt: null,
      completedAt: null,
      nextAttemptAt: null,
      sourceObservedAt: null,
      retrievedAt: null,
      publishedAt: null,
      cached: false,
      failureCode: null,
      failureReason: null,
      coverage: null,
    };
    const queuedStatus: SyncWorkflowStatus = {
      workflow: 'current-market',
      datasetKey: queuedRun.datasetKey,
      provider: 'test-provider',
      availability: 'READY',
      status: 'QUEUED',
      phase: 'QUEUED',
      progressCurrent: null,
      progressTotal: null,
      activeExecutionId: queuedRun.id,
      lastAttemptAt: null,
      lastSuccessAt: null,
      observedAt: null,
      retrievedAt: null,
      publishedAt: null,
      nextEligibleAt: null,
      contentFingerprint: null,
      cached: false,
      coverage: null,
      failureReason: null,
    };
    const api = {
      syncStatus: vi
        .fn()
        .mockReturnValueOnce(staleStatus)
        .mockReturnValue(of([queuedStatus])),
      syncExecutions: vi
        .fn()
        .mockReturnValueOnce(staleExecutions)
        .mockReturnValue(of([queuedRun])),
      syncAttempts: vi.fn().mockReturnValueOnce(staleAttempts).mockReturnValue(of([])),
      triggerSync: vi.fn(() => of(queuedRun)),
      syncExecution: vi.fn(),
    };
    TestBed.configureTestingModule({
      providers: [{ provide: ApiService, useValue: api }],
    });
    const coordinator = TestBed.inject(SynchronizationCoordinator);
    coordinator.refresh().subscribe();
    coordinator.trigger('current-market', queuedRun.datasetKey).subscribe();

    staleStatus.next([
      {
        ...queuedStatus,
        status: 'NOT_RUN',
        phase: null,
        activeExecutionId: null,
      },
    ]);
    staleExecutions.next([]);
    staleAttempts.next([]);
    staleStatus.complete();
    staleExecutions.complete();
    staleAttempts.complete();

    expect(api.triggerSync).toHaveBeenCalledTimes(1);
    expect(coordinator.workflows()).toEqual([queuedStatus]);
    expect(coordinator.executions()).toContain(queuedRun);
  });
});

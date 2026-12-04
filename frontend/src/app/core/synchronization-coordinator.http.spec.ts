import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { SyncExecution, SyncProviderAttempt, SyncWorkflowStatus } from './api.service';
import { SynchronizationCoordinator } from './synchronization-coordinator';

const DATASET_KEY = 'US|Normal|Alliance';

describe('SynchronizationCoordinator HTTP lifecycle', () => {
  let coordinator: SynchronizationCoordinator;
  let http: HttpTestingController;

  beforeEach(() => {
    vi.useFakeTimers();
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    coordinator = TestBed.inject(SynchronizationCoordinator);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    try {
      http.verify();
    } finally {
      TestBed.resetTestingModule();
      vi.useRealTimers();
    }
  });

  it('starts a new status/history request after the shared in-flight refresh completes', () => {
    const queued = execution('QUEUED', 'QUEUED');
    const refresh = coordinator.refresh().subscribe();
    const refreshSpy = vi.spyOn(coordinator, 'refresh');
    const oldStatus = http.expectOne('/api/v1/sync/status');
    const oldExecutions = http.expectOne('/api/v1/sync/executions?limit=20');
    const oldAttempts = http.expectOne('/api/v1/sync/attempts?limit=20');
    const trigger = coordinator
      .trigger('current-market', DATASET_KEY, {
        region: 'US',
        ruleset: 'Normal',
        faction: 'Alliance',
      })
      .subscribe();

    http
      .expectOne(
        (request) => request.method === 'POST' && request.url === '/api/v1/sync/current-market/run',
      )
      .flush(queued);

    http.expectNone('/api/v1/sync/status');
    http.expectNone('/api/v1/sync/executions?limit=20');
    http.expectNone('/api/v1/sync/attempts?limit=20');

    oldStatus.flush([workflowStatus(null)]);
    oldExecutions.flush([]);
    oldAttempts.flush([]);

    expect(refreshSpy).toHaveBeenCalledOnce();
    expect(coordinator.refreshing()).toBe(true);
    const freshStatus = http.expectOne('/api/v1/sync/status');
    const freshExecutions = http.expectOne('/api/v1/sync/executions?limit=20');
    const freshAttempts = http.expectOne('/api/v1/sync/attempts?limit=20');
    freshStatus.flush([workflowStatus(queued)]);
    freshExecutions.flush([queued]);
    freshAttempts.flush([]);

    expect(coordinator.workflows()[0].status).toBe('QUEUED');
    expect(coordinator.executions()).toEqual([queued]);
    refresh.unsubscribe();
    trigger.unsubscribe();
  });

  it('updates a duplicate execution acknowledgement and reconciles terminal blocked history', async () => {
    const queued = execution('QUEUED', 'QUEUED');
    const blocked = execution('BLOCKED', 'COMPLETE', {
      completedAt: '2026-11-25T12:00:10Z',
      failureCode: 'PROVIDER_UNAUTHORIZED',
      failureReason: 'Provider authorization is required.',
    });
    const attempt: SyncProviderAttempt = {
      id: 8,
      executionId: blocked.id,
      attemptNumber: null,
      workflow: blocked.workflow,
      provider: blocked.provider,
      startedAt: '2026-11-25T12:00:10Z',
      completedAt: '2026-11-25T12:00:10Z',
      status: 'BLOCKED',
      retryAfterAt: null,
      sourceObservedAt: null,
      retrievedAt: null,
      failureCode: blocked.failureCode,
      failureReason: blocked.failureReason,
    };

    const trigger = coordinator
      .trigger('current-market', DATASET_KEY, {
        region: 'US',
        ruleset: 'Normal',
        faction: 'Alliance',
      })
      .subscribe();
    const post = http.expectOne(
      (request) => request.method === 'POST' && request.url === '/api/v1/sync/current-market/run',
    );
    const earlierRefresh = coordinator.refresh().subscribe();
    http.expectOne('/api/v1/sync/status').flush([workflowStatus(queued)]);
    http.expectOne('/api/v1/sync/executions?limit=20').flush([queued]);
    http.expectOne('/api/v1/sync/attempts?limit=20').flush([]);

    post.flush(blocked);

    expect(coordinator.executions()).toEqual([blocked]);
    expect(coordinator.workflows()[0]).toMatchObject({
      status: 'BLOCKED',
      availability: 'UNAUTHORIZED',
      activeExecutionId: null,
      failureReason: blocked.failureReason,
    });

    http.expectOne('/api/v1/sync/status').flush([workflowStatus(blocked)]);
    http.expectOne('/api/v1/sync/executions?limit=20').flush([blocked]);
    http.expectOne('/api/v1/sync/attempts?limit=20').flush([attempt]);
    await vi.advanceTimersByTimeAsync(6000);

    expect(coordinator.executions()).toEqual([blocked]);
    expect(coordinator.attempts()).toEqual([attempt]);
    expect(coordinator.refreshing()).toBe(false);
    http.expectNone('/api/v1/sync/status');
    http.expectNone('/api/v1/sync/executions?limit=20');
    http.expectNone('/api/v1/sync/attempts?limit=20');

    earlierRefresh.unsubscribe();
    trigger.unsubscribe();
  });

  it('does not let a stale execution lookup regress a newer same-ID record', () => {
    const stale = execution('RUNNING', 'FETCHING', {
      progressCurrent: 1,
      progressTotal: 4,
    });
    const current = execution('RUNNING', 'PUBLISHING', {
      progressCurrent: 3,
      progressTotal: 4,
    });
    coordinator.workflows.set([workflowStatus(stale)]);
    const attachment = coordinator.trigger('current-market', DATASET_KEY).subscribe();
    const staleLookup = http.expectOne(`/api/v1/sync/runs/${stale.id}`);
    const refresh = coordinator.refresh().subscribe();

    http.expectOne('/api/v1/sync/status').flush([workflowStatus(current)]);
    http.expectOne('/api/v1/sync/executions?limit=20').flush([current]);
    http.expectOne('/api/v1/sync/attempts?limit=20').flush([]);
    staleLookup.flush(stale);

    expect(coordinator.executions()).toEqual([current]);
    expect(coordinator.workflows()[0].phase).toBe('PUBLISHING');

    attachment.unsubscribe();
    refresh.unsubscribe();
  });
});

function workflowStatus(execution: SyncExecution | null): SyncWorkflowStatus {
  const status = execution?.status ?? 'NOT_RUN';
  return {
    workflow: 'current-market',
    datasetKey: DATASET_KEY,
    provider: 'test-provider',
    availability: status === 'BLOCKED' ? 'UNAUTHORIZED' : 'READY',
    status,
    phase: execution?.phase ?? null,
    progressCurrent: execution?.progressCurrent ?? null,
    progressTotal: execution?.progressTotal ?? null,
    activeExecutionId:
      execution && ['QUEUED', 'RUNNING', 'RETRY_WAIT'].includes(status) ? execution.id : null,
    lastAttemptAt: execution?.startedAt ?? null,
    lastSuccessAt: null,
    observedAt: execution?.sourceObservedAt ?? null,
    retrievedAt: execution?.retrievedAt ?? null,
    publishedAt: execution?.publishedAt ?? null,
    nextEligibleAt: execution?.nextAttemptAt ?? null,
    contentFingerprint: null,
    cached: execution?.cached ?? false,
    coverage: execution?.coverage ?? null,
    failureReason: execution?.failureReason ?? null,
  };
}

function execution(
  status: string,
  phase: string | null,
  overrides: Partial<SyncExecution> = {},
): SyncExecution {
  return {
    id: 'sync-run-1',
    workflow: 'current-market',
    datasetKey: DATASET_KEY,
    triggerType: 'MANUAL',
    provider: 'test-provider',
    correlationId: 'sync-correlation-1',
    status,
    phase,
    progressCurrent: null,
    progressTotal: null,
    queuedAt: '2026-11-25T12:00:00Z',
    startedAt: status === 'QUEUED' ? null : '2026-11-25T12:00:01Z',
    completedAt: status === 'BLOCKED' ? '2026-11-25T12:00:02Z' : null,
    nextAttemptAt: null,
    sourceObservedAt: null,
    retrievedAt: null,
    publishedAt: null,
    cached: false,
    failureCode: null,
    failureReason: null,
    coverage: overrides.coverage ?? null,
    ...overrides,
  };
}

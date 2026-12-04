import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { EMPTY, Observable, forkJoin, of, throwError, timer } from 'rxjs';
import { catchError, exhaustMap, finalize, map, shareReplay, tap, timeout } from 'rxjs/operators';
import {
  ApiService,
  MarketScopeRequest,
  SyncExecution,
  SyncProviderAttempt,
  SyncWorkflowStatus,
} from './api.service';

const ACTIVE_STATUSES = new Set(['QUEUED', 'RUNNING', 'RETRY_WAIT']);
const GLOBAL_DATASET = 'GLOBAL';
const EXECUTION_PHASE_ORDER: Record<string, number> = {
  QUEUED: 0,
  FETCHING: 1,
  NORMALIZING: 2,
  VALIDATING: 3,
  STAGING: 4,
  PUBLISHING: 5,
  CLEANUP_PENDING: 6,
  RETRY_WAIT: 6,
  COMPLETE: 7,
};
const EXECUTION_STATUS_TRANSITIONS: Record<string, ReadonlySet<string>> = {
  QUEUED: new Set([
    'RUNNING',
    'BLOCKED',
    'REJECTED_CAPACITY',
    'QUEUE_EXPIRED',
    'FAILED_PERMANENT',
    'INTERRUPTED',
  ]),
  RUNNING: new Set([
    'RETRY_WAIT',
    'SUCCEEDED',
    'UNCHANGED',
    'SUPERSEDED',
    'BLOCKED',
    'FAILED_PERMANENT',
    'FAILED_RETRY_EXHAUSTED',
    'DEFERRED_RATE_LIMIT',
    'INTERRUPTED',
  ]),
  RETRY_WAIT: new Set([
    'QUEUED',
    'RUNNING',
    'DEFERRED_RATE_LIMIT',
    'FAILED_RETRY_EXHAUSTED',
    'INTERRUPTED',
  ]),
};

@Injectable({ providedIn: 'root' })
export class SynchronizationCoordinator {
  private readonly api = inject(ApiService);
  private readonly destroyRef = inject(DestroyRef);
  readonly workflows = signal<SyncWorkflowStatus[]>([]);
  readonly executions = signal<SyncExecution[]>([]);
  readonly attempts = signal<SyncProviderAttempt[]>([]);
  readonly error = signal<string | null>(null);
  readonly refreshing = signal(false);
  private readonly actionErrors = signal<Record<string, string>>({});
  private readonly pendingTriggers = signal<string[]>([]);
  private refreshRequest: { id: number; request: Observable<void> } | null = null;
  private readonly triggerRequests = new Map<string, Observable<SyncExecution>>();
  private initialLoadComplete = false;
  private stateGeneration = 0;
  private refreshSequence = 0;
  private refreshAfterCompletion = false;

  constructor() {
    timer(0, 3000)
      .pipe(
        exhaustMap(() => {
          if (!this.initialLoadComplete || this.hasActiveExecution()) {
            return this.refresh().pipe(catchError(() => EMPTY));
          }
          return EMPTY;
        }),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe();
  }

  refresh(): Observable<void> {
    if (this.refreshRequest) {
      return this.refreshRequest.request;
    }

    const requestId = ++this.refreshSequence;
    const generation = this.stateGeneration;
    this.refreshing.set(true);
    const request = forkJoin({
      workflows: this.api.syncStatus(),
      executions: this.api.syncExecutions(20),
      attempts: this.api.syncAttempts(20),
    }).pipe(
      timeout({ first: 12000 }),
      tap((snapshot) => {
        this.initialLoadComplete = true;
        if (generation === this.stateGeneration) {
          this.workflows.set(snapshot.workflows);
          this.executions.set(snapshot.executions);
          this.attempts.set(snapshot.attempts);
          this.error.set(null);
          this.stateGeneration++;
        }
      }),
      map(() => undefined),
      catchError((error: unknown) => {
        this.error.set(
          error instanceof Error && error.name === 'TimeoutError'
            ? 'Synchronization status refresh timed out. Try refreshing again.'
            : 'Synchronization status could not be refreshed. The last known status is shown.',
        );
        return throwError(() => error);
      }),
      finalize(() => this.finishRefresh(requestId)),
      shareReplay({ bufferSize: 1, refCount: false }),
    );
    this.refreshRequest = { id: requestId, request };
    return request;
  }

  trigger(
    workflow: string,
    datasetKey: string,
    market?: MarketScopeRequest,
  ): Observable<SyncExecution> {
    const key = this.executionKey(workflow, datasetKey);
    const existingRequest = this.triggerRequests.get(key);
    if (existingRequest) {
      return existingRequest;
    }

    this.actionErrors.update((errors) => {
      const { [key]: _previousError, ...remaining } = errors;
      return remaining;
    });
    const activeId = this.workflows().find(
      (status) =>
        status.workflow === workflow &&
        status.datasetKey === datasetKey &&
        status.activeExecutionId !== null,
    )?.activeExecutionId;
    const activeRun =
      this.executions().find(
        (execution) =>
          execution.workflow === workflow &&
          execution.datasetKey === datasetKey &&
          ACTIVE_STATUSES.has(execution.status),
      ) ??
      (activeId ? this.executions().find((execution) => execution.id === activeId) : undefined);
    if (activeRun) {
      return of(activeRun);
    }
    if (activeId) {
      const requestGeneration = this.stateGeneration;
      const attachRequest = this.api.syncExecution(activeId).pipe(
        timeout({ first: 12000 }),
        tap((execution) => this.recordExecution(execution, requestGeneration)),
        catchError((error: unknown) => {
          this.actionErrors.update((errors) => ({
            ...errors,
            [key]:
              'Active synchronization status could not be retrieved. Refresh status and try again.',
          }));
          return throwError(() => error);
        }),
        finalize(() => this.triggerRequests.delete(key)),
        shareReplay({ bufferSize: 1, refCount: false }),
      );
      this.triggerRequests.set(key, attachRequest);
      return attachRequest;
    }

    this.pendingTriggers.update((pending) => [...pending, key]);
    const requestGeneration = this.stateGeneration;
    const request = this.api.triggerSync(workflow, market).pipe(
      timeout({ first: 15000 }),
      tap((execution) => {
        this.recordExecution(execution, requestGeneration, true);
        this.refreshAfterCurrentRequest();
      }),
      catchError((error: unknown) => {
        this.actionErrors.update((errors) => ({
          ...errors,
          [key]:
            error instanceof Error && error.name === 'TimeoutError'
              ? 'The synchronization request timed out. Refresh status before trying again.'
              : 'The synchronization request failed. Check provider availability and server status.',
        }));
        return throwError(() => error);
      }),
      finalize(() => {
        this.pendingTriggers.update((pending) =>
          pending.filter((pendingKey) => pendingKey !== key),
        );
        this.triggerRequests.delete(key);
      }),
      shareReplay({ bufferSize: 1, refCount: false }),
    );
    this.triggerRequests.set(key, request);
    return request;
  }

  isTriggering(workflow: string, datasetKey: string): boolean {
    return this.pendingTriggers().includes(this.executionKey(workflow, datasetKey));
  }

  actionError(workflow: string, datasetKey: string): string | null {
    return this.actionErrors()[this.executionKey(workflow, datasetKey)] ?? null;
  }

  isActive(status: string): boolean {
    return ACTIVE_STATUSES.has(status);
  }

  private recordExecution(
    execution: SyncExecution,
    requestGeneration: number,
    allowInsertAfterStateChange = false,
  ): void {
    const currentExecution = this.executions().find((current) => current.id === execution.id);
    if (currentExecution) {
      if (
        !canApplyExecutionUpdate(
          currentExecution,
          execution,
          requestGeneration !== this.stateGeneration,
        )
      ) {
        return;
      }
    } else if (requestGeneration !== this.stateGeneration && !allowInsertAfterStateChange) {
      return;
    }

    this.stateGeneration++;
    this.executions.update((current) => {
      const index = current.findIndex((value) => value.id === execution.id);
      if (index >= 0) {
        return current.map((value, valueIndex) => (valueIndex === index ? execution : value));
      }
      return [execution, ...current].slice(0, 20);
    });
    this.workflows.update((current) => {
      const index = current.findIndex(
        (status) =>
          status.workflow === execution.workflow && status.datasetKey === execution.datasetKey,
      );
      if (index < 0) {
        return [this.workflowStatusFromExecution(execution), ...current];
      }
      return current.map((status, statusIndex) =>
        statusIndex === index
          ? {
              ...status,
              status: execution.status,
              phase: execution.phase,
              progressCurrent: execution.progressCurrent,
              progressTotal: execution.progressTotal,
              coverage: execution.coverage,
              activeExecutionId: ACTIVE_STATUSES.has(execution.status) ? execution.id : null,
              availability:
                execution.status === 'BLOCKED'
                  ? this.availabilityForBlockedRun(execution.failureCode)
                  : status.availability,
              failureReason: execution.failureReason,
            }
          : status,
      );
    });
  }

  private workflowStatusFromExecution(execution: SyncExecution): SyncWorkflowStatus {
    return {
      workflow: execution.workflow,
      datasetKey: execution.datasetKey,
      provider: execution.provider,
      availability:
        execution.status === 'BLOCKED'
          ? this.availabilityForBlockedRun(execution.failureCode)
          : 'READY',
      status: execution.status,
      phase: execution.phase,
      progressCurrent: execution.progressCurrent,
      progressTotal: execution.progressTotal,
      activeExecutionId: ACTIVE_STATUSES.has(execution.status) ? execution.id : null,
      lastAttemptAt: null,
      lastSuccessAt: null,
      observedAt: execution.sourceObservedAt,
      retrievedAt: execution.retrievedAt,
      publishedAt: execution.publishedAt,
      nextEligibleAt: execution.nextAttemptAt,
      contentFingerprint: null,
      cached: execution.cached,
      failureReason: execution.failureReason,
      coverage: execution.coverage,
    };
  }

  private refreshAfterCurrentRequest(): void {
    if (this.refreshRequest) {
      this.refreshAfterCompletion = true;
      return;
    }
    this.refresh()
      .pipe(catchError(() => EMPTY))
      .subscribe();
  }

  private finishRefresh(requestId: number): void {
    if (this.refreshRequest?.id === requestId) {
      this.refreshing.set(false);
      this.refreshRequest = null;
      if (this.refreshAfterCompletion) {
        this.refreshAfterCompletion = false;
        this.refresh()
          .pipe(catchError(() => EMPTY))
          .subscribe();
      }
    }
  }

  private hasActiveExecution(): boolean {
    return (
      this.workflows().some((status) => ACTIVE_STATUSES.has(status.status)) ||
      this.executions().some((execution) => ACTIVE_STATUSES.has(execution.status))
    );
  }

  private availabilityForBlockedRun(failureCode: string | null): string {
    return (
      (
        {
          PROVIDER_NOT_CONFIGURED: 'NOT_CONFIGURED',
          PROVIDER_UNAVAILABLE: 'UNAVAILABLE',
          PROVIDER_UNAUTHORIZED: 'UNAUTHORIZED',
        } as Record<string, string>
      )[failureCode ?? ''] ?? 'UNAVAILABLE'
    );
  }

  private executionKey(workflow: string, datasetKey: string): string {
    return `${workflow}|${datasetKey}`;
  }
}

function canApplyExecutionUpdate(
  current: SyncExecution,
  incoming: SyncExecution,
  requestIsStale: boolean,
): boolean {
  if (current.workflow !== incoming.workflow || current.datasetKey !== incoming.datasetKey) {
    return false;
  }
  if (
    current.status !== incoming.status &&
    !EXECUTION_STATUS_TRANSITIONS[current.status]?.has(incoming.status)
  ) {
    return false;
  }
  if (timestampIsOlder(incoming.startedAt, current.startedAt)) {
    return false;
  }
  if (timestampIsOlder(incoming.completedAt, current.completedAt)) {
    return false;
  }
  if (current.status === incoming.status) {
    if (timestampIsOlder(incoming.nextAttemptAt, current.nextAttemptAt)) {
      return false;
    }
    const currentPhase = current.phase ? EXECUTION_PHASE_ORDER[current.phase] : undefined;
    const incomingPhase = incoming.phase ? EXECUTION_PHASE_ORDER[incoming.phase] : undefined;
    if (
      currentPhase !== undefined &&
      (incomingPhase === undefined || incomingPhase < currentPhase)
    ) {
      return false;
    }
    if (
      current.phase === incoming.phase &&
      current.progressCurrent !== null &&
      incoming.progressCurrent !== null &&
      incoming.progressCurrent < current.progressCurrent
    ) {
      return false;
    }
  }
  if (requestIsStale && !hasExecutionAdvanced(current, incoming)) {
    return false;
  }
  return executionHasChanged(current, incoming);
}

function timestampIsOlder(incoming: string | null, current: string | null): boolean {
  if (current === null) {
    return false;
  }
  return incoming === null || Date.parse(incoming) < Date.parse(current);
}

function hasExecutionAdvanced(current: SyncExecution, incoming: SyncExecution): boolean {
  return (
    timestampHasAdvanced(current.startedAt, incoming.startedAt) ||
    timestampHasAdvanced(current.completedAt, incoming.completedAt) ||
    timestampHasAdvanced(current.nextAttemptAt, incoming.nextAttemptAt) ||
    (EXECUTION_PHASE_ORDER[incoming.phase ?? ''] ?? -1) >
      (EXECUTION_PHASE_ORDER[current.phase ?? ''] ?? -1) ||
    (current.phase === incoming.phase &&
      current.progressCurrent !== null &&
      incoming.progressCurrent !== null &&
      incoming.progressCurrent > current.progressCurrent)
  );
}

function timestampHasAdvanced(current: string | null, incoming: string | null): boolean {
  return incoming !== null && (current === null || Date.parse(incoming) > Date.parse(current));
}

function executionHasChanged(current: SyncExecution, incoming: SyncExecution): boolean {
  return (Object.keys(current) as Array<keyof SyncExecution>).some(
    (key) => current[key] !== incoming[key],
  );
}

export function marketScopeFromDatasetKey(datasetKey: string): MarketScopeRequest | undefined {
  if (datasetKey === GLOBAL_DATASET) {
    return undefined;
  }
  const [region, ruleset, faction, ...extra] = datasetKey.split('|');
  if (!region || !ruleset || !faction || extra.length > 0) {
    return undefined;
  }
  return { region, ruleset, faction };
}

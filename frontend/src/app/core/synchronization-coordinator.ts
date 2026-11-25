import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { EMPTY, Observable, forkJoin, of, throwError, timer } from 'rxjs';
import {
  catchError,
  concatMap,
  exhaustMap,
  finalize,
  map,
  shareReplay,
  tap,
  timeout,
} from 'rxjs/operators';
import {
  ApiService,
  MarketScopeRequest,
  SyncExecution,
  SyncProviderAttempt,
  SyncWorkflowStatus,
} from './api.service';

const ACTIVE_STATUSES = new Set(['QUEUED', 'RUNNING', 'RETRY_WAIT']);
const GLOBAL_DATASET = 'GLOBAL';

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
  private refreshRequest: Observable<void> | null = null;
  private readonly triggerRequests = new Map<string, Observable<SyncExecution>>();
  private initialLoadComplete = false;
  private stateGeneration = 0;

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
      return this.refreshRequest;
    }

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
      finalize(() => {
        this.refreshing.set(false);
        this.refreshRequest = null;
      }),
      shareReplay({ bufferSize: 1, refCount: false }),
    );
    this.refreshRequest = request;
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
      const attachRequest = this.api.syncExecution(activeId).pipe(
        timeout({ first: 12000 }),
        tap((execution) => this.recordExecution(execution)),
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
    const request = this.api.triggerSync(workflow, market).pipe(
      timeout({ first: 15000 }),
      tap((execution) => {
        this.recordExecution(execution);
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

  private recordExecution(execution: SyncExecution): void {
    this.stateGeneration++;
    this.executions.update((current) => {
      const index = current.findIndex((value) => value.id === execution.id);
      if (index >= 0) {
        return current;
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
    };
  }

  private refreshAfterCurrentRequest(): void {
    const currentRequest = this.refreshRequest;
    const refresh = currentRequest
      ? currentRequest.pipe(
          catchError(() => of(undefined)),
          concatMap(() => this.refresh()),
        )
      : this.refresh();
    refresh.pipe(catchError(() => EMPTY)).subscribe();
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

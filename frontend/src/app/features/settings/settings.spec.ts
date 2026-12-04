import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, Subject } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  ApiService,
  SyncExecution,
  SyncProviderAttempt,
  SyncWorkflowStatus,
} from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { SynchronizationCoordinator } from '../../core/synchronization-coordinator';
import { SettingsPage } from './settings';

const readyWorkflow: SyncWorkflowStatus = {
  workflow: 'current-market',
  datasetKey: 'US|Normal|Alliance',
  provider: 'test-provider',
  availability: 'READY',
  status: 'RUNNING',
  phase: 'STAGING',
  progressCurrent: 500,
  progressTotal: 1000,
  activeExecutionId: 'run-1',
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

const run: SyncExecution = {
  id: 'run-1',
  workflow: 'current-market',
  datasetKey: 'US|Normal|Alliance',
  triggerType: 'MANUAL',
  provider: 'test-provider',
  correlationId: 'correlation-1',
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

const providerAttempt: SyncProviderAttempt = {
  id: 1,
  executionId: 'run-1',
  attemptNumber: 1,
  workflow: 'current-market',
  provider: 'test-provider',
  startedAt: '2026-11-25T10:00:00Z',
  completedAt: '2026-11-25T10:00:05Z',
  status: 'RETRYABLE_FAILURE',
  retryAfterAt: '2026-11-25T10:01:00Z',
  sourceObservedAt: null,
  retrievedAt: '2026-11-25T10:00:05Z',
  failureCode: 'RATE_LIMITED',
  failureReason: 'Provider requested a later retry.',
};

describe('SettingsPage synchronization status', () => {
  let fixture: ComponentFixture<SettingsPage>;
  let api: {
    syncStatus: ReturnType<typeof vi.fn>;
    syncExecutions: ReturnType<typeof vi.fn>;
    syncAttempts: ReturnType<typeof vi.fn>;
    triggerSync: ReturnType<typeof vi.fn>;
    syncExecution: ReturnType<typeof vi.fn>;
  };

  beforeEach(async () => {
    api = {
      syncStatus: vi.fn(() => of([readyWorkflow])),
      syncExecutions: vi.fn(() => of([])),
      syncAttempts: vi.fn(() => of([providerAttempt])),
      triggerSync: vi.fn(() => of(run)),
      syncExecution: vi.fn(() => of(run)),
    };
    await TestBed.configureTestingModule({
      imports: [SettingsPage],
      providers: [{ provide: ApiService, useValue: api }],
    }).compileComponents();
    fixture = TestBed.createComponent(SettingsPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  });

  it('shows phase progress and an in-progress action state', () => {
    fixture.componentInstance.refresh();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('500 / 1000');
    const buttons = Array.from(
      fixture.nativeElement.querySelectorAll('button'),
    ) as HTMLButtonElement[];
    const inProgress = buttons.find((button) => button.textContent.includes('In progress'));
    expect(inProgress?.disabled).toBe(true);
  });

  it('starts a manual run when the provider is ready', () => {
    TestBed.inject(SynchronizationCoordinator).workflows.set([
      {
        ...readyWorkflow,
        status: 'NOT_RUN',
        phase: null,
        progressCurrent: null,
        progressTotal: null,
        activeExecutionId: null,
      },
    ]);
    fixture.detectChanges();
    const buttons = Array.from(
      fixture.nativeElement.querySelectorAll('button'),
    ) as HTMLButtonElement[];
    const runNow = buttons.find((button) => button.textContent.includes('Run now'));
    expect(runNow).toBeTruthy();
    runNow?.click();
    expect(api.triggerSync).toHaveBeenCalledWith('current-market', {
      region: 'US',
      ruleset: 'Normal',
      faction: 'Alliance',
    });
  });

  it('shows an actionable message for an unauthorized provider', () => {
    TestBed.inject(SynchronizationCoordinator).workflows.set([
      {
        ...readyWorkflow,
        availability: 'UNAUTHORIZED',
        status: 'BLOCKED',
        phase: null,
        progressCurrent: null,
        progressTotal: null,
        activeExecutionId: null,
        failureReason: 'The provider rejected the configured authorization.',
      },
    ]);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Authorization required');
    expect(fixture.nativeElement.textContent).toContain(
      'The provider rejected the configured authorization.',
    );
  });

  it('shows bounded provider attempt history and retry timing', () => {
    api.syncExecutions.mockReturnValue(of([run]));
    fixture.componentInstance.refresh();
    fixture.detectChanges();
    expect(api.syncAttempts).toHaveBeenCalledWith(20);
    expect(fixture.nativeElement.textContent).toContain('Diagnostic ID: correlation-1');
    expect(fixture.nativeElement.textContent).toContain('Provider attempt history');
    expect(fixture.nativeElement.textContent).toContain('attempt 1');
    expect(fixture.nativeElement.textContent).toContain('Provider requested a later retry.');
    expect(fixture.nativeElement.textContent).toContain('Provider retry-after:');
  });

  it('shares a slow status refresh instead of starting competing requests', () => {
    const statusResponse = new Subject<SyncWorkflowStatus[]>();
    const executionResponse = new Subject<SyncExecution[]>();
    const attemptResponse = new Subject<SyncProviderAttempt[]>();
    api.syncStatus.mockReturnValue(statusResponse);
    api.syncExecutions.mockReturnValue(executionResponse);
    api.syncAttempts.mockReturnValue(attemptResponse);
    const statusCallsBeforeRefresh = api.syncStatus.mock.calls.length;
    const coordinator = TestBed.inject(SynchronizationCoordinator);

    const first = coordinator.refresh().subscribe();
    const second = coordinator.refresh().subscribe();

    expect(api.syncStatus).toHaveBeenCalledTimes(statusCallsBeforeRefresh + 1);
    statusResponse.next([readyWorkflow]);
    executionResponse.next([run]);
    attemptResponse.next([providerAttempt]);
    statusResponse.complete();
    executionResponse.complete();
    attemptResponse.complete();
    first.unsubscribe();
    second.unsubscribe();
    expect(coordinator.executions()).toEqual([run]);
    expect(coordinator.attempts()).toEqual([providerAttempt]);
  });

  it('attaches to the shared active execution instead of submitting another run', () => {
    const coordinator = TestBed.inject(SynchronizationCoordinator);
    coordinator.workflows.set([readyWorkflow]);
    coordinator.executions.set([run]);

    coordinator.trigger('current-market', 'US|Normal|Alliance').subscribe();

    expect(api.triggerSync).not.toHaveBeenCalled();
    expect(coordinator.executions()).toContain(run);
  });

  it('does not expose another market scope after the selected market changes', () => {
    const coordinator = TestBed.inject(SynchronizationCoordinator);
    const context = TestBed.inject(ApplicationContext);
    coordinator.workflows.set([
      readyWorkflow,
      {
        ...readyWorkflow,
        datasetKey: 'EU|Normal|Alliance',
        status: 'NOT_RUN',
        activeExecutionId: null,
      },
    ]);

    context.setMarket({ region: 'EU', ruleset: 'Normal', faction: 'Alliance' });
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).not.toContain('US|Normal|Alliance');
    expect(fixture.nativeElement.textContent).toContain('EU|Normal|Alliance');
  });
});

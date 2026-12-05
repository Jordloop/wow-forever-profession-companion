import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of, Subject } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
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

  afterEach(() => localStorage.clear());

  it('defaults to Synchronization and refreshes status without starting a run', () => {
    expect(fixture.componentInstance.view()).toBe('synchronization');
    const refresh = Array.from(
      fixture.nativeElement.querySelectorAll('button') as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.includes('Refresh status'));
    expect(refresh).toBeTruthy();
    const statusCalls = api.syncStatus.mock.calls.length;
    refresh?.click();
    expect(api.syncStatus).toHaveBeenCalledTimes(statusCalls + 1);
    expect(api.triggerSync).not.toHaveBeenCalled();
  });

  it('distinguishes per-item history cache from its NOT_RUN workflow status', () => {
    const coordinator = TestBed.inject(SynchronizationCoordinator);
    coordinator.workflows.set([
      {
        ...readyWorkflow,
        status: 'SUCCEEDED',
        availability: 'NOT_CONFIGURED',
        lastSuccessAt: '2026-12-05T05:38:19Z',
        observedAt: '2026-12-05T05:05:00Z',
        publishedAt: '2026-12-05T05:38:19Z',
        nextEligibleAt: '2099-12-05T05:53:19Z',
      },
      {
        ...readyWorkflow,
        workflow: 'market-history',
        status: 'NOT_RUN',
        availability: 'NOT_CONFIGURED',
        publishedAt: null,
        lastSuccessAt: null,
        observedAt: null,
        nextEligibleAt: null,
        activeExecutionId: null,
      },
    ]);
    fixture.detectChanges();

    const rows = fixture.nativeElement.querySelectorAll('tbody tr');
    expect(rows[0].textContent).toContain('Available');
    expect(rows[1].textContent).toContain('Per-item cache');

    const historyButton = Array.from(
      fixture.nativeElement.querySelectorAll('.row-select') as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.includes('Historical market'));
    historyButton?.click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain(
      '“Not run” describes this synchronization workflow',
    );
    expect(fixture.nativeElement.textContent).toContain('Latest resultNot run');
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
    fixture.componentInstance.view.set('diagnostics');
    fixture.detectChanges();
    expect(api.syncAttempts).toHaveBeenCalledWith(20);
    expect(fixture.nativeElement.textContent).toContain('Diagnostic IDcorrelation-1');
    expect(fixture.nativeElement.textContent).toContain('Provider attempts');
    expect(fixture.nativeElement.textContent).toContain('Attempt 1');
    expect(fixture.nativeElement.textContent).toContain('Provider requested a later retry.');
    expect(fixture.nativeElement.textContent).toContain('Provider retry-after:');
  });

  it('filters diagnostic runs and identifies stale provider attempt status without changing it', () => {
    const coordinator = TestBed.inject(SynchronizationCoordinator);
    const stoppedRun: SyncExecution = {
      ...run,
      id: 'stopped-run',
      workflow: 'catalog',
      datasetKey: 'GLOBAL',
      status: 'INTERRUPTED',
      phase: 'COMPLETE',
      completedAt: '2026-12-04T23:34:10Z',
      failureCode: 'WORKER_ABANDONED',
      failureReason: 'The worker stopped unexpectedly.',
    };
    const otherRun: SyncExecution = {
      ...run,
      id: 'other-run',
      workflow: 'current-market',
      status: 'SUCCEEDED',
      phase: 'COMPLETE',
      completedAt: '2026-12-05T05:38:19Z',
      failureCode: null,
      failureReason: null,
    };
    const staleAttempt: SyncProviderAttempt = {
      ...providerAttempt,
      id: 4,
      executionId: stoppedRun.id,
      workflow: 'catalog',
      attemptNumber: 2,
      status: 'RUNNING',
      completedAt: null,
      failureCode: null,
      failureReason: null,
    };
    coordinator.executions.set([stoppedRun, otherRun]);
    coordinator.attempts.set([staleAttempt]);
    fixture.detectChanges();

    const diagnostics = Array.from(
      fixture.nativeElement.querySelectorAll(
        '.workspace-tabs button',
      ) as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.includes('Diagnostics'));
    diagnostics?.click();
    fixture.detectChanges();

    expect(
      fixture.nativeElement.querySelectorAll(
        'table[aria-label="Recent synchronization runs"] tbody tr',
      ),
    ).toHaveLength(2);
    const workflowFilter = fixture.nativeElement.querySelector(
      '[aria-label="Filter runs by workflow"]',
    ) as HTMLSelectElement;
    workflowFilter.value = 'catalog';
    workflowFilter.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(
      fixture.nativeElement.querySelectorAll(
        'table[aria-label="Recent synchronization runs"] tbody tr',
      ),
    ).toHaveLength(1);
    const resultFilter = fixture.nativeElement.querySelector(
      '[aria-label="Filter runs by result"]',
    ) as HTMLSelectElement;
    resultFilter.value = 'Interrupted';
    resultFilter.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    const runRow = fixture.nativeElement.querySelector(
      'table[aria-label="Recent synchronization runs"] tbody tr',
    ) as HTMLTableRowElement;
    (runRow.querySelector('button') as HTMLButtonElement).click();
    fixture.detectChanges();

    const attemptWorkflowFilter = fixture.nativeElement.querySelector(
      '[aria-label="Filter provider attempts by workflow"]',
    ) as HTMLSelectElement;
    attemptWorkflowFilter.value = 'catalog';
    attemptWorkflowFilter.dispatchEvent(new Event('change'));
    const attemptResultFilter = fixture.nativeElement.querySelector(
      '[aria-label="Filter provider attempts by result"]',
    ) as HTMLSelectElement;
    attemptResultFilter.value = 'Stale attempt status';
    attemptResultFilter.dispatchEvent(new Event('change'));
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Technical status: INTERRUPTED');
    expect(fixture.nativeElement.textContent).toContain('The worker stopped unexpectedly.');

    expect(fixture.nativeElement.textContent).toContain('Stale attempt status');
    expect(fixture.nativeElement.textContent).toContain('its synchronization run has ended');
    expect(fixture.nativeElement.textContent).toContain('Technical status: RUNNING');
    expect(staleAttempt.status).toBe('RUNNING');
  });

  it('saves the existing default-character preference from Preferences', () => {
    const context = TestBed.inject(ApplicationContext);
    context.characters.set([{ id: 'character-1', name: 'Carth' }]);
    const preferences = Array.from(
      fixture.nativeElement.querySelectorAll(
        '.workspace-tabs button',
      ) as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.includes('Preferences'));
    preferences?.click();
    fixture.detectChanges();

    const select = fixture.nativeElement.querySelector(
      'select[aria-label="Default character"]',
    ) as HTMLSelectElement;
    select.selectedIndex = 1;
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();

    expect(context.defaultCharacterId()).toBe('character-1');
    expect(localStorage.getItem('profession-companion.default-character-id')).toBe('character-1');
    expect(fixture.nativeElement.textContent).toContain('Default character preference saved.');
  });

  it('persists the selected inventory freshness interval and offers supported choices', async () => {
    const selectPreferences = Array.from(
      fixture.nativeElement.querySelectorAll(
        '.workspace-tabs button',
      ) as NodeListOf<HTMLButtonElement>,
    ).find((button) => button.textContent?.includes('Preferences'));
    selectPreferences?.click();
    fixture.detectChanges();
    await fixture.whenStable();

    const select = fixture.nativeElement.querySelector(
      'select[aria-label="Inventory freshness warning interval"]',
    ) as HTMLSelectElement;
    expect(Array.from(select.options).map((option) => option.textContent?.trim())).toEqual([
      '1 day',
      '3 days',
      '7 days',
      '14 days',
      '30 days',
      'Disabled',
    ]);
    expect(select.selectedIndex).toBe(2);

    select.selectedIndex = 3;
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    await fixture.whenStable();
    expect(TestBed.inject(ApplicationContext).inventoryFreshnessInterval()).toBe(14);
    expect(localStorage.getItem('profession-companion.inventory-freshness-interval-days')).toBe(
      '14',
    );
    expect(new ApplicationContext().inventoryFreshnessInterval()).toBe(14);
    expect(fixture.nativeElement.textContent).toContain('Inventory freshness preference saved.');

    select.selectedIndex = 5;
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    await fixture.whenStable();
    expect(TestBed.inject(ApplicationContext).inventoryFreshnessInterval()).toBe('disabled');
    expect(localStorage.getItem('profession-companion.inventory-freshness-interval-days')).toBe(
      'disabled',
    );
    expect(new ApplicationContext().inventoryFreshnessInterval()).toBe('disabled');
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
    expect(fixture.nativeElement.textContent).toContain('EU · Normal · Alliance');
  });
});

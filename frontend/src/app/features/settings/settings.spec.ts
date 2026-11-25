import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  ApiService,
  SyncExecution,
  SyncProviderAttempt,
  SyncWorkflowStatus,
} from '../../core/api.service';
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
  };

  beforeEach(async () => {
    api = {
      syncStatus: vi.fn(() => of([readyWorkflow])),
      syncExecutions: vi.fn(() => of([])),
      syncAttempts: vi.fn(() => of([providerAttempt])),
      triggerSync: vi.fn(() => of(run)),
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
    fixture.componentInstance.workflows.set([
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
    expect(api.triggerSync).toHaveBeenCalledWith('current-market');
  });

  it('shows an actionable message for an unauthorized provider', () => {
    fixture.componentInstance.workflows.set([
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
});

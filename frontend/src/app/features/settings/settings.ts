import { CommonModule } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { EMPTY, forkJoin, timer } from 'rxjs';
import { catchError, switchMap } from 'rxjs/operators';
import {
  ApiService,
  SyncExecution,
  SyncProviderAttempt,
  SyncWorkflowStatus,
} from '../../core/api.service';
import { workspaces } from '../../core/workspaces';

@Component({
  selector: 'app-settings-page',
  imports: [CommonModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    <section class="panel">
      <div class="section-heading">
        <div>
          <h2>Synchronization</h2>
          <p>Workflow status refreshes automatically while this page is open.</p>
        </div>
        <button type="button" (click)="refresh()">Refresh</button>
      </div>
      @if (error()) {
        <p class="error" role="alert">{{ error() }}</p>
      }
      @for (workflow of workflows(); track workflow.workflow + workflow.datasetKey) {
        <div class="row">
          <div class="details">
            <strong>{{ workflowLabel(workflow.workflow) }}</strong>
            <small>{{ workflow.datasetKey }} · {{ workflow.status }}</small>
            <small>Provider: {{ availabilityLabel(workflow.availability) }}</small>
            @if (workflow.phase) {
              <small>
                Phase: {{ workflow.phase }}
                @if (workflow.progressCurrent !== null && workflow.progressTotal !== null) {
                  · {{ workflow.progressCurrent }} / {{ workflow.progressTotal }}
                }
              </small>
            }
            @if (workflow.publishedAt) {
              <small>Last publication: {{ workflow.publishedAt | date: 'medium' }}</small>
            }
            @if (workflow.observedAt) {
              <small>Source observed: {{ workflow.observedAt | date: 'medium' }}</small>
            }
            @if (workflow.retrievedAt) {
              <small>Last retrieval: {{ workflow.retrievedAt | date: 'medium' }}</small>
            }
            @if (workflow.cached) {
              <small>Latest retrieval was served from a provider cache.</small>
            }
            @if (workflow.failureReason) {
              <small class="error">{{ workflow.failureReason }}</small>
            }
          </div>
          <div class="actions">
            @if (workflow.availability === 'READY') {
              <button
                type="button"
                (click)="run(workflow.workflow)"
                [disabled]="isActive(workflow.status) || triggering() === workflow.workflow"
              >
                {{ isActive(workflow.status) ? 'In progress' : 'Run now' }}
              </button>
            } @else {
              <small class="unavailable">{{ availabilityHelp(workflow.availability) }}</small>
            }
          </div>
        </div>
      }
      @if (workflows().length === 0) {
        <p>Synchronization status is temporarily unavailable.</p>
      }
    </section>
    <section class="panel">
      <h2>Recent synchronization runs</h2>
      @for (run of executions(); track run.id) {
        <div class="row">
          <div class="details">
            <strong>{{ workflowLabel(run.workflow) }} · {{ run.status }}</strong>
            <small>{{ run.triggerType }} · queued {{ run.queuedAt | date: 'medium' }}</small>
            <small>Diagnostic ID: {{ run.correlationId }}</small>
            @if (run.phase) {
              <small>
                Phase: {{ run.phase }}
                @if (run.progressCurrent !== null && run.progressTotal !== null) {
                  · {{ run.progressCurrent }} / {{ run.progressTotal }}
                }
              </small>
            }
            @if (run.nextAttemptAt) {
              <small>Next retry: {{ run.nextAttemptAt | date: 'medium' }}</small>
            }
            @if (run.failureReason) {
              <small class="error">{{ run.failureReason }}</small>
            }
          </div>
          <small>{{ run.completedAt ? (run.completedAt | date: 'short') : 'Active' }}</small>
        </div>
      }
      @if (executions().length === 0) {
        <p>No synchronization runs recorded.</p>
      }
    </section>
    <section class="panel">
      <h2>Provider attempt history</h2>
      @for (attempt of attempts(); track attempt.id) {
        <div class="row">
          <div class="details">
            <strong>
              {{ workflowLabel(attempt.workflow) }} · {{ attempt.status }}
              @if (attempt.attemptNumber !== null) {
                · attempt {{ attempt.attemptNumber }}
              }
            </strong>
            <small>{{ attempt.provider ?? 'Provider unavailable' }} · started {{ attempt.startedAt | date: 'medium' }}</small>
            @if (attempt.retryAfterAt) {
              <small>Provider retry-after: {{ attempt.retryAfterAt | date: 'medium' }}</small>
            }
            @if (attempt.failureReason) {
              <small class="error">{{ attempt.failureReason }}</small>
            }
          </div>
          <small>{{ attempt.completedAt ? (attempt.completedAt | date: 'short') : 'In progress' }}</small>
        </div>
      }
      @if (attempts().length === 0) {
        <p>No provider attempts recorded.</p>
      }
    </section>
  `,
  styles: [
    `
      .panel {
        background: var(--surface);
        border: 1px solid var(--border);
        border-radius: 6px;
        padding: 12px;
        margin: 10px 0;
      }
      .section-heading,
      .row {
        display: flex;
        justify-content: space-between;
        align-items: flex-start;
        gap: 16px;
      }
      .section-heading {
        align-items: center;
        border-bottom: 1px solid var(--border);
        padding-bottom: 8px;
      }
      .row {
        border-bottom: 1px solid var(--border);
        padding: 10px 0;
      }
      .details,
      .actions {
        display: flex;
        flex-direction: column;
        gap: 4px;
      }
      .actions {
        align-items: flex-end;
        min-width: 180px;
        text-align: right;
      }
      .error {
        color: var(--danger, #b42318);
      }
      .unavailable {
        max-width: 260px;
        color: var(--muted, #667085);
      }
      button {
        min-height: 36px;
      }
      @media (max-width: 640px) {
        .row {
          flex-direction: column;
        }
        .actions {
          align-items: flex-start;
          text-align: left;
        }
      }
    `,
  ],
})
export class SettingsPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'settings')!;
  private readonly api = inject(ApiService);
  readonly workflows = signal<SyncWorkflowStatus[]>([]);
  readonly executions = signal<SyncExecution[]>([]);
  readonly attempts = signal<SyncProviderAttempt[]>([]);
  readonly error = signal<string | null>(null);
  readonly triggering = signal<string | null>(null);

  constructor() {
    timer(0, 3000)
      .pipe(
        switchMap(() =>
          forkJoin({
            workflows: this.api.syncStatus(),
            executions: this.api.syncExecutions(20),
            attempts: this.api.syncAttempts(20),
          }).pipe(
            catchError(() => {
              this.error.set('Synchronization status could not be refreshed.');
              return EMPTY;
            }),
          ),
        ),
        takeUntilDestroyed(),
      )
      .subscribe((result) => {
        this.workflows.set(result.workflows);
        this.executions.set(result.executions);
        this.attempts.set(result.attempts);
        this.error.set(null);
      });
  }

  refresh() {
    forkJoin({
      workflows: this.api.syncStatus(),
      executions: this.api.syncExecutions(20),
      attempts: this.api.syncAttempts(20),
    }).subscribe({
      next: (result) => {
        this.workflows.set(result.workflows);
        this.executions.set(result.executions);
        this.attempts.set(result.attempts);
        this.error.set(null);
      },
      error: () => this.error.set('Synchronization status could not be refreshed.'),
    });
  }

  run(workflow: string) {
    this.triggering.set(workflow);
    this.error.set(null);
    this.api.triggerSync(workflow).subscribe({
      next: (run) => {
        this.executions.update((runs) => [
          run,
          ...runs.filter((current) => current.id !== run.id),
        ].slice(0, 20));
        if (run.failureReason) {
          this.error.set(run.failureReason);
        }
        this.triggering.set(null);
        this.refresh();
      },
      error: () => {
        this.error.set('The synchronization request could not be queued. Check server status and try again.');
        this.triggering.set(null);
      },
    });
  }

  isActive(status: string) {
    return status === 'QUEUED' || status === 'RUNNING' || status === 'RETRY_WAIT';
  }

  workflowLabel(workflow: string) {
    return ({
      catalog: 'Catalog',
      'profession-reference': 'Profession reference',
      'current-market': 'Current market',
      'market-history': 'Historical market',
    } as Record<string, string>)[workflow] ?? workflow;
  }

  availabilityLabel(availability: string) {
    return ({
      READY: 'Ready',
      NOT_CONFIGURED: 'Not configured',
      UNAVAILABLE: 'Unavailable',
      UNAUTHORIZED: 'Authorization required',
    } as Record<string, string>)[availability] ?? availability;
  }

  availabilityHelp(availability: string) {
    return ({
      NOT_CONFIGURED: 'No provider is configured for this workflow.',
      UNAVAILABLE: 'The provider is unavailable. Check provider status before retrying.',
      UNAUTHORIZED: 'Provider authorization is unavailable. Check configuration; no credentials are shown here.',
    } as Record<string, string>)[availability] ?? 'The provider is not ready.';
  }
}

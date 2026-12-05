import { CommonModule } from '@angular/common';
import { Component, DestroyRef, computed, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { EMPTY } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { ApplicationContext } from '../../core/application-context';
import {
  SynchronizationCoordinator,
  marketScopeFromDatasetKey,
} from '../../core/synchronization-coordinator';
import { workspaces } from '../../core/workspaces';
import { formatDateTime, formatRelativeTime } from '../../shared/formatting';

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
              <small>
                Last publication:
                <time [attr.datetime]="workflow.publishedAt" [title]="workflow.publishedAt">
                  {{ dateTime(workflow.publishedAt) }}
                </time>
              </small>
            }
            @if (workflow.observedAt) {
              <small>
                Source observed:
                <time [attr.datetime]="workflow.observedAt" [title]="workflow.observedAt">
                  {{ dateTime(workflow.observedAt) }}
                </time>
                ({{ relativeTime(workflow.observedAt) }})
              </small>
            }
            @if (workflow.retrievedAt) {
              <small>
                Last retrieval:
                <time [attr.datetime]="workflow.retrievedAt" [title]="workflow.retrievedAt">
                  {{ dateTime(workflow.retrievedAt) }}
                </time>
              </small>
            }
            @if (workflow.cached) {
              <small>Latest retrieval was served from a provider cache.</small>
            }
            @if (workflow.coverage; as coverage) {
              <small>
                Records: {{ coverage.transportRecords }} transported ·
                {{ coverage.rightsClearedRecords }} policy-accepted ·
                {{ coverage.usableRecords }} usable ·
                {{ coverage.excludedRightsRecords }} policy-excluded ·
                {{ coverage.excludedContractRecords }} contract/mapping-excluded
              </small>
            }
            @if (workflow.failureReason) {
              <small class="error">{{ workflow.failureReason }}</small>
            }
          </div>
          <div class="actions">
            @if (workflow.availability === 'READY') {
              <button
                type="button"
                (click)="run(workflow.workflow, workflow.datasetKey)"
                [disabled]="
                  isActive(workflow.status) ||
                  coordinator.isTriggering(workflow.workflow, workflow.datasetKey)
                "
              >
                {{
                  isActive(workflow.status) ||
                  coordinator.isTriggering(workflow.workflow, workflow.datasetKey)
                    ? 'In progress'
                    : 'Run now'
                }}
              </button>
            } @else {
              <small class="unavailable">{{ availabilityHelp(workflow.availability) }}</small>
            }
            @if (coordinator.actionError(workflow.workflow, workflow.datasetKey); as actionError) {
              <small class="error">{{ actionError }}</small>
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
            <small>
              {{ run.triggerType }} · queued
              <time [attr.datetime]="run.queuedAt" [title]="run.queuedAt">
                {{ dateTime(run.queuedAt) }}
              </time>
            </small>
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
              <small>
                Next retry:
                <time [attr.datetime]="run.nextAttemptAt" [title]="run.nextAttemptAt">
                  {{ dateTime(run.nextAttemptAt) }}
                </time>
              </small>
            }
            @if (run.coverage; as coverage) {
              <small>
                Records: {{ coverage.transportRecords }} transported ·
                {{ coverage.rightsClearedRecords }} policy-accepted ·
                {{ coverage.usableRecords }} usable ·
                {{ coverage.excludedRightsRecords }} policy-excluded ·
                {{ coverage.excludedContractRecords }} contract/mapping-excluded
              </small>
            }
            @if (run.failureReason) {
              <small class="error">{{ run.failureReason }}</small>
            }
          </div>
          <small>
            @if (run.completedAt) {
              <time [attr.datetime]="run.completedAt" [title]="run.completedAt">
                {{ dateTime(run.completedAt) }}
              </time>
            } @else {
              Active
            }
          </small>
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
            <small
              >{{ attempt.provider ?? 'Provider unavailable' }} · started
              <time [attr.datetime]="attempt.startedAt" [title]="attempt.startedAt">
                {{ dateTime(attempt.startedAt) }}
              </time></small
            >
            @if (attempt.retryAfterAt) {
              <small>
                Provider retry-after:
                <time [attr.datetime]="attempt.retryAfterAt" [title]="attempt.retryAfterAt">
                  {{ dateTime(attempt.retryAfterAt) }}
                </time>
              </small>
            }
            @if (attempt.failureReason) {
              <small class="error">{{ attempt.failureReason }}</small>
            }
          </div>
          <small>
            @if (attempt.completedAt) {
              <time [attr.datetime]="attempt.completedAt" [title]="attempt.completedAt">
                {{ dateTime(attempt.completedAt) }}
              </time>
            } @else {
              In progress
            }
          </small>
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
  readonly coordinator = inject(SynchronizationCoordinator);
  readonly dateTime = formatDateTime;
  readonly relativeTime = formatRelativeTime;
  private readonly context = inject(ApplicationContext);
  private readonly destroyRef = inject(DestroyRef);
  readonly workflows = computed(() =>
    this.coordinator
      .workflows()
      .filter((workflow) => this.inCurrentMarket(workflow.workflow, workflow.datasetKey)),
  );
  readonly executions = computed(() =>
    this.coordinator
      .executions()
      .filter((execution) => this.inCurrentMarket(execution.workflow, execution.datasetKey)),
  );
  readonly attempts = computed(() => {
    const currentExecutions = this.executions();
    return this.coordinator.attempts().filter((attempt) => {
      if (!this.isMarketWorkflow(attempt.workflow)) {
        return true;
      }
      return currentExecutions.some((execution) => execution.id === attempt.executionId);
    });
  });
  readonly error = this.coordinator.error;

  constructor() {
    this.refresh();
  }

  refresh() {
    this.coordinator
      .refresh()
      .pipe(
        catchError(() => EMPTY),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe();
  }

  run(workflow: string, datasetKey?: string) {
    const key = datasetKey ?? (workflow.includes('market') ? this.marketDatasetKey() : 'GLOBAL');
    this.coordinator
      .trigger(workflow, key, marketScopeFromDatasetKey(key))
      .pipe(
        catchError(() => EMPTY),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe();
  }

  private marketDatasetKey(): string {
    const market = this.context.market();
    return `${market.region}|${market.ruleset}|${market.faction}`;
  }

  private inCurrentMarket(workflow: string, datasetKey: string): boolean {
    return (
      !this.isMarketWorkflow(workflow) ||
      datasetKey === this.marketDatasetKey() ||
      datasetKey === 'UNCONFIGURED'
    );
  }

  private isMarketWorkflow(workflow: string): boolean {
    return workflow === 'current-market' || workflow === 'market-history';
  }

  isActive(status: string) {
    return this.coordinator.isActive(status);
  }

  workflowLabel(workflow: string) {
    return (
      (
        {
          catalog: 'Catalog',
          'profession-reference': 'Profession reference',
          'current-market': 'Current market',
          'market-history': 'Historical market',
        } as Record<string, string>
      )[workflow] ?? workflow
    );
  }

  availabilityLabel(availability: string) {
    return (
      (
        {
          READY: 'Ready',
          NOT_CONFIGURED: 'Not configured',
          UNAVAILABLE: 'Unavailable',
          UNAUTHORIZED: 'Authorization required',
        } as Record<string, string>
      )[availability] ?? availability
    );
  }

  availabilityHelp(availability: string) {
    return (
      (
        {
          NOT_CONFIGURED: 'No provider is configured for this workflow.',
          UNAVAILABLE: 'The provider is unavailable. Check provider status before retrying.',
          UNAUTHORIZED:
            'Provider authorization is unavailable. Check configuration; no credentials are shown here.',
        } as Record<string, string>
      )[availability] ?? 'The provider is not ready.'
    );
  }
}

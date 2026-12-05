import { CommonModule } from '@angular/common';
import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { EMPTY } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { SyncExecution, SyncProviderAttempt, SyncWorkflowStatus } from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import {
  SynchronizationCoordinator,
  marketScopeFromDatasetKey,
} from '../../core/synchronization-coordinator';
import { workspaces } from '../../core/workspaces';
import { formatDateTime, formatRelativeTime } from '../../shared/formatting';

type SettingsView = 'synchronization' | 'diagnostics' | 'preferences';

@Component({
  selector: 'app-settings-page',
  imports: [CommonModule, FormsModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    <nav class="workspace-tabs" aria-label="Settings views">
      <button
        type="button"
        [attr.aria-pressed]="view() === 'synchronization'"
        (click)="view.set('synchronization')"
      >
        Synchronization
      </button>
      <button
        type="button"
        [attr.aria-pressed]="view() === 'diagnostics'"
        (click)="view.set('diagnostics')"
      >
        Diagnostics
      </button>
      <button
        type="button"
        [attr.aria-pressed]="view() === 'preferences'"
        (click)="view.set('preferences')"
      >
        Preferences
      </button>
    </nav>

    @if (view() === 'synchronization') {
      <section class="panel">
        <div class="section-heading">
          <div>
            <h2>Synchronization</h2>
            <p>Status refreshes automatically while Settings is open.</p>
          </div>
          <button type="button" (click)="refresh()" [disabled]="coordinator.refreshing()">
            {{ coordinator.refreshing() ? 'Refreshing…' : 'Refresh status' }}
          </button>
        </div>
        @if (error()) {
          <p class="error" role="alert">{{ error() }}</p>
        }
        <div class="workspace-grid synchronization-grid">
          <section aria-label="Synchronization workflows">
            <div class="table-scroll">
              <table aria-label="Synchronization workflows">
                <thead>
                  <tr>
                    <th>Dataset</th>
                    <th>Cached data</th>
                    <th>Last updated</th>
                    <th>Sync availability</th>
                  </tr>
                </thead>
                <tbody>
                  @for (workflow of workflows(); track workflowKey(workflow)) {
                    <tr [class.selected-row]="selectedWorkflowKey() === workflowKey(workflow)">
                      <td>
                        <button
                          class="row-select"
                          type="button"
                          [attr.aria-pressed]="selectedWorkflowKey() === workflowKey(workflow)"
                          (click)="selectWorkflow(workflow)"
                        >
                          {{ workflowLabel(workflow.workflow) }}
                        </button>
                      </td>
                      <td>{{ cachedDataLabel(workflow) }}</td>
                      <td>
                        @if (lastUpdatedValue(workflow); as timestamp) {
                          <time [attr.datetime]="timestamp" [title]="timestamp">{{
                            relativeTime(timestamp)
                          }}</time>
                        } @else {
                          {{ lastUpdatedLabel(workflow) }}
                        }
                      </td>
                      <td>{{ availabilityLabel(workflow.availability) }}</td>
                    </tr>
                  } @empty {
                    <tr>
                      <td colspan="4">
                        {{ error() ?? 'Synchronization status is temporarily unavailable.' }}
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          </section>

          @if (selectedWorkflow(); as workflow) {
            <section class="details-panel" aria-label="Selected workflow details">
              <div class="section-heading">
                <div>
                  <h3>{{ workflowLabel(workflow.workflow) }}</h3>
                  <p>{{ datasetLabel(workflow.datasetKey) }}</p>
                </div>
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
                }
              </div>
              @if (workflow.availability !== 'READY') {
                <p class="muted">{{ availabilityHelp(workflow.availability) }}</p>
              }
              <dl class="detail-list">
                <div>
                  <dt>Latest result</dt>
                  <dd>{{ statusLabel(workflow.status) }}</dd>
                </div>
                @if (workflow.provider) {
                  <div>
                    <dt>Provider</dt>
                    <dd>{{ workflow.provider }}</dd>
                  </div>
                }
                @if (workflow.phase) {
                  <div>
                    <dt>Phase</dt>
                    <dd>
                      {{ phaseLabel(workflow.phase) }}
                      @if (workflow.progressCurrent !== null && workflow.progressTotal !== null) {
                        · {{ workflow.progressCurrent }} / {{ workflow.progressTotal }}
                      }
                    </dd>
                  </div>
                }
                <div>
                  <dt>Source observed</dt>
                  <dd>{{ exactTime(workflow.observedAt) }}</dd>
                </div>
                <div>
                  <dt>Last retrieved</dt>
                  <dd>{{ exactTime(workflow.retrievedAt) }}</dd>
                </div>
                <div>
                  <dt>Last published</dt>
                  <dd>{{ exactTime(workflow.publishedAt) }}</dd>
                </div>
                <div>
                  <dt>Last successful run</dt>
                  <dd>{{ exactTime(workflow.lastSuccessAt) }}</dd>
                </div>
                <div>
                  <dt>Last attempt</dt>
                  <dd>{{ exactTime(workflow.lastAttemptAt) }}</dd>
                </div>
                @if (workflow.nextEligibleAt) {
                  <div>
                    <dt>Next eligible</dt>
                    <dd>{{ exactTime(workflow.nextEligibleAt) }}</dd>
                  </div>
                }
                @if (workflow.cached) {
                  <div>
                    <dt>Provider cache</dt>
                    <dd>Latest retrieval used a provider cache</dd>
                  </div>
                }
              </dl>
              @if (workflow.coverage; as coverage) {
                <div class="coverage">
                  <h4>Record coverage</h4>
                  <p>
                    {{ coverage.transportRecords }} transported ·
                    {{ coverage.rightsClearedRecords }} policy-accepted ·
                    {{ coverage.usableRecords }} usable
                  </p>
                  <p>
                    {{ coverage.excludedRightsRecords }} policy-excluded ·
                    {{ coverage.excludedContractRecords }} contract/mapping-excluded
                  </p>
                </div>
              }
              @if (workflow.workflow === 'market-history') {
                <p class="notice">
                  History is cached per item. “Not run” describes this synchronization workflow, not
                  the availability of an item's existing history.
                </p>
              }
              @if (workflow.failureReason) {
                <p class="error" role="alert">{{ workflow.failureReason }}</p>
              }
              @if (
                coordinator.actionError(workflow.workflow, workflow.datasetKey);
                as actionError
              ) {
                <p class="error" role="alert">{{ actionError }}</p>
              }
            </section>
          }
        </div>
      </section>
    } @else if (view() === 'diagnostics') {
      <section class="panel">
        <div class="section-heading">
          <div>
            <h2>Synchronization history</h2>
            <p>Recent runs and provider attempts; select a row for diagnostic details.</p>
          </div>
          <button type="button" (click)="refresh()" [disabled]="coordinator.refreshing()">
            {{ coordinator.refreshing() ? 'Refreshing…' : 'Refresh status' }}
          </button>
        </div>
        @if (error()) {
          <p class="error" role="alert">{{ error() }}</p>
        }

        <section class="diagnostic-section" aria-label="Synchronization runs">
          <h3>Recent synchronization runs</h3>
          <div class="filters">
            <label>
              Workflow
              <select
                aria-label="Filter runs by workflow"
                [ngModel]="executionWorkflowFilter()"
                (ngModelChange)="executionWorkflowFilter.set($event)"
              >
                <option value="">All workflows</option>
                @for (workflow of executionWorkflowOptions(); track workflow) {
                  <option [value]="workflow">{{ workflowLabel(workflow) }}</option>
                }
              </select>
            </label>
            <label>
              Result
              <select
                aria-label="Filter runs by result"
                [ngModel]="executionResultFilter()"
                (ngModelChange)="executionResultFilter.set($event)"
              >
                <option value="">All results</option>
                @for (result of executionResultOptions(); track result) {
                  <option [value]="result">{{ result }}</option>
                }
              </select>
            </label>
          </div>
          <div class="workspace-grid diagnostics-grid">
            <div class="table-scroll">
              <table aria-label="Recent synchronization runs">
                <thead>
                  <tr>
                    <th>Workflow</th>
                    <th>Result</th>
                    <th>Started</th>
                    <th>Completed</th>
                  </tr>
                </thead>
                <tbody>
                  @for (run of filteredExecutions(); track run.id) {
                    <tr [class.selected-row]="selectedExecution()?.id === run.id">
                      <td>
                        <button
                          class="row-select"
                          type="button"
                          [attr.aria-pressed]="selectedExecution()?.id === run.id"
                          (click)="selectExecution(run)"
                        >
                          {{ workflowLabel(run.workflow) }}
                        </button>
                      </td>
                      <td>{{ statusLabel(run.status) }}</td>
                      <td>{{ exactTime(run.startedAt) }}</td>
                      <td>{{ exactTime(run.completedAt) }}</td>
                    </tr>
                  } @empty {
                    <tr>
                      <td colspan="4">No matching synchronization runs.</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            @if (selectedExecution(); as run) {
              <section class="details-panel" aria-label="Selected synchronization run details">
                <h4>{{ workflowLabel(run.workflow) }} · {{ statusLabel(run.status) }}</h4>
                <dl class="detail-list">
                  <div>
                    <dt>Dataset</dt>
                    <dd>{{ datasetLabel(run.datasetKey) }}</dd>
                  </div>
                  <div>
                    <dt>Trigger</dt>
                    <dd>{{ triggerLabel(run.triggerType) }}</dd>
                  </div>
                  <div>
                    <dt>Provider</dt>
                    <dd>{{ run.provider ?? '--' }}</dd>
                  </div>
                  <div>
                    <dt>Phase</dt>
                    <dd>{{ run.phase ? phaseLabel(run.phase) : '--' }}</dd>
                  </div>
                  <div>
                    <dt>Diagnostic ID</dt>
                    <dd>{{ run.correlationId }}</dd>
                  </div>
                  <div>
                    <dt>Queued</dt>
                    <dd>{{ exactTime(run.queuedAt) }}</dd>
                  </div>
                  <div>
                    <dt>Started</dt>
                    <dd>{{ exactTime(run.startedAt) }}</dd>
                  </div>
                  <div>
                    <dt>Completed</dt>
                    <dd>{{ exactTime(run.completedAt) }}</dd>
                  </div>
                  <div>
                    <dt>Source observed</dt>
                    <dd>{{ exactTime(run.sourceObservedAt) }}</dd>
                  </div>
                  <div>
                    <dt>Retrieved</dt>
                    <dd>{{ exactTime(run.retrievedAt) }}</dd>
                  </div>
                  <div>
                    <dt>Published</dt>
                    <dd>{{ exactTime(run.publishedAt) }}</dd>
                  </div>
                  @if (run.nextAttemptAt) {
                    <div>
                      <dt>Next attempt</dt>
                      <dd>{{ exactTime(run.nextAttemptAt) }}</dd>
                    </div>
                  }
                </dl>
                @if (run.coverage; as coverage) {
                  <div class="coverage">
                    <h4>Record counts and exclusions</h4>
                    <p>
                      {{ coverage.transportRecords }} transported ·
                      {{ coverage.rightsClearedRecords }} policy-accepted ·
                      {{ coverage.usableRecords }} usable
                    </p>
                    <p>
                      {{ coverage.excludedRightsRecords }} policy-excluded ·
                      {{ coverage.excludedContractRecords }} contract/mapping-excluded
                    </p>
                  </div>
                }
                @if (run.failureCode) {
                  <p><strong>Diagnostic code:</strong> {{ run.failureCode }}</p>
                }
                @if (run.failureReason) {
                  <p class="error">{{ run.failureReason }}</p>
                }
                <p class="technical-value">
                  Technical status: {{ run.status }}
                  @if (run.phase) {
                    · {{ run.phase }}
                  }
                </p>
              </section>
            }
          </div>
        </section>

        <section class="diagnostic-section" aria-label="Provider attempts">
          <h3>Provider attempts</h3>
          <div class="filters">
            <label>
              Workflow
              <select
                aria-label="Filter provider attempts by workflow"
                [ngModel]="attemptWorkflowFilter()"
                (ngModelChange)="attemptWorkflowFilter.set($event)"
              >
                <option value="">All workflows</option>
                @for (workflow of attemptWorkflowOptions(); track workflow) {
                  <option [value]="workflow">{{ workflowLabel(workflow) }}</option>
                }
              </select>
            </label>
            <label>
              Result
              <select
                aria-label="Filter provider attempts by result"
                [ngModel]="attemptResultFilter()"
                (ngModelChange)="attemptResultFilter.set($event)"
              >
                <option value="">All results</option>
                @for (result of attemptResultOptions(); track result) {
                  <option [value]="result">{{ result }}</option>
                }
              </select>
            </label>
          </div>
          <div class="workspace-grid diagnostics-grid">
            <div class="table-scroll">
              <table aria-label="Provider attempts">
                <thead>
                  <tr>
                    <th>Workflow</th>
                    <th>Provider</th>
                    <th>Attempt</th>
                    <th>Result</th>
                    <th>Started</th>
                    <th>Completed</th>
                  </tr>
                </thead>
                <tbody>
                  @for (attempt of filteredAttempts(); track attempt.id) {
                    <tr [class.selected-row]="selectedAttempt()?.id === attempt.id">
                      <td>
                        <button
                          class="row-select"
                          type="button"
                          [attr.aria-pressed]="selectedAttempt()?.id === attempt.id"
                          (click)="selectAttempt(attempt)"
                        >
                          {{ workflowLabel(attempt.workflow) }}
                        </button>
                      </td>
                      <td>{{ attempt.provider ?? '--' }}</td>
                      <td>{{ attempt.attemptNumber ?? '--' }}</td>
                      <td>{{ attemptResultLabel(attempt) }}</td>
                      <td>{{ exactTime(attempt.startedAt) }}</td>
                      <td>{{ attemptCompletedLabel(attempt) }}</td>
                    </tr>
                  } @empty {
                    <tr>
                      <td colspan="6">No matching provider attempts.</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            @if (selectedAttempt(); as attempt) {
              <section class="details-panel" aria-label="Selected provider attempt details">
                <h4>
                  {{ workflowLabel(attempt.workflow) }} · Attempt
                  {{ attempt.attemptNumber ?? '--' }}
                </h4>
                @if (attemptHasStaleStatus(attempt)) {
                  <p class="notice">
                    This attempt is still recorded as running, but its synchronization run has
                    ended. The persisted attempt status is shown unchanged in technical details.
                  </p>
                }
                <dl class="detail-list">
                  <div>
                    <dt>Provider</dt>
                    <dd>{{ attempt.provider ?? '--' }}</dd>
                  </div>
                  <div>
                    <dt>Result</dt>
                    <dd>{{ attemptResultLabel(attempt) }}</dd>
                  </div>
                  <div>
                    <dt>Started</dt>
                    <dd>{{ exactTime(attempt.startedAt) }}</dd>
                  </div>
                  <div>
                    <dt>Completed</dt>
                    <dd>{{ exactTime(attempt.completedAt) }}</dd>
                  </div>
                  <div>
                    <dt>Source observed</dt>
                    <dd>{{ exactTime(attempt.sourceObservedAt) }}</dd>
                  </div>
                  <div>
                    <dt>Retrieved</dt>
                    <dd>{{ exactTime(attempt.retrievedAt) }}</dd>
                  </div>
                  @if (attempt.retryAfterAt) {
                    <div>
                      <dt>Provider retry-after:</dt>
                      <dd>{{ exactTime(attempt.retryAfterAt) }}</dd>
                    </div>
                  }
                  @if (linkedExecution(attempt); as run) {
                    <div>
                      <dt>Synchronization run</dt>
                      <dd>{{ statusLabel(run.status) }} · {{ run.id }}</dd>
                    </div>
                    <div>
                      <dt>Execution phase</dt>
                      <dd>{{ run.phase ? phaseLabel(run.phase) : '--' }}</dd>
                    </div>
                    <div>
                      <dt>Diagnostic ID</dt>
                      <dd>{{ run.correlationId }}</dd>
                    </div>
                  }
                </dl>
                @if (attempt.failureCode) {
                  <p><strong>Diagnostic code:</strong> {{ attempt.failureCode }}</p>
                }
                @if (attempt.failureReason) {
                  <p class="error">{{ attempt.failureReason }}</p>
                }
                <p class="technical-value">Technical status: {{ attempt.status }}</p>
              </section>
            }
          </div>
        </section>
      </section>
    } @else {
      <section class="panel preferences">
        <h2>Preferences</h2>
        <div class="preference-control">
          <div>
            <h3>Default character</h3>
            <p>Used as the active character when the application starts.</p>
          </div>
          <select
            aria-label="Default character"
            [ngModel]="context.defaultCharacterId()"
            (ngModelChange)="setDefaultCharacter($event)"
          >
            <option [ngValue]="null">No default character</option>
            @for (character of context.characters(); track character.id) {
              <option [ngValue]="character.id">{{ character.name }}</option>
            }
          </select>
        </div>
        <div class="preference-control">
          <div>
            <h3>Inventory</h3>
            <p>
              Warn when an inventory record has not been updated within this interval. Warnings do
              not prevent its quantity from being used.
            </p>
          </div>
          <label for="inventory-freshness-interval">Warning interval</label>
          <select
            id="inventory-freshness-interval"
            aria-label="Inventory freshness warning interval"
            [ngModel]="context.inventoryFreshnessInterval()"
            (ngModelChange)="setInventoryFreshnessInterval($event)"
          >
            <option [ngValue]="1">1 day</option>
            <option [ngValue]="3">3 days</option>
            <option [ngValue]="7">7 days</option>
            <option [ngValue]="14">14 days</option>
            <option [ngValue]="30">30 days</option>
            <option [ngValue]="'disabled'">Disabled</option>
          </select>
        </div>
        @if (context.defaultCharacterError()) {
          <p class="error" role="alert">{{ context.defaultCharacterError() }}</p>
        }
        @if (preferenceSaved()) {
          <p class="save-status" role="status">Default character preference saved.</p>
        }
        @if (context.inventoryFreshnessError()) {
          <p class="error" role="alert">{{ context.inventoryFreshnessError() }}</p>
        }
        @if (inventoryPreferenceSaved()) {
          <p class="save-status" role="status">Inventory freshness preference saved.</p>
        }
        @if (context.characters().length === 0 && !context.characterListError()) {
          <p class="muted">No characters are available to choose as the default.</p>
        }
        @if (context.characterListError()) {
          <p class="error" role="alert">{{ context.characterListError() }}</p>
        }
      </section>
    }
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
      .workspace-tabs {
        display: flex;
        flex-wrap: wrap;
        gap: 5px;
        margin: 8px 0;
      }
      .workspace-tabs button[aria-pressed='true'] {
        border-color: var(--accent);
        background: color-mix(in srgb, var(--accent) 12%, var(--surface));
      }
      .section-heading,
      .preference-control {
        display: flex;
        justify-content: space-between;
        align-items: center;
        gap: 12px;
      }
      .section-heading {
        border-bottom: 1px solid var(--border);
        padding-bottom: 8px;
        margin-bottom: 8px;
      }
      .section-heading h2,
      .section-heading h3,
      .details-panel h4,
      .diagnostic-section h3,
      .coverage h4,
      .preference-control h3 {
        margin: 0;
      }
      .section-heading p,
      .preference-control p {
        margin: 3px 0 0;
        color: var(--muted);
      }
      .workspace-grid {
        display: grid;
        grid-template-columns: minmax(0, 3fr) minmax(0, 2fr);
        gap: 10px;
        align-items: start;
      }
      .diagnostics-grid {
        grid-template-columns: minmax(0, 3fr) minmax(0, 2fr);
      }
      .diagnostic-section + .diagnostic-section {
        border-top: 1px solid var(--border);
        margin-top: 14px;
        padding-top: 10px;
      }
      .diagnostic-section h3 {
        margin-bottom: 8px;
      }
      .filters {
        display: flex;
        flex-wrap: wrap;
        gap: 8px;
        margin-bottom: 8px;
      }
      .filters label {
        display: grid;
        gap: 3px;
        font-size: 12px;
      }
      .filters select {
        min-width: 150px;
      }
      .table-scroll {
        max-height: min(36vh, 330px);
        min-height: 0;
        overflow: auto;
        overscroll-behavior: contain;
      }
      table {
        width: 100%;
        border-collapse: collapse;
        table-layout: fixed;
        font-size: 12px;
      }
      th,
      td {
        padding: 3px 5px;
        border-bottom: 1px solid var(--border);
        text-align: left;
        vertical-align: middle;
        overflow-wrap: anywhere;
      }
      thead th {
        position: sticky;
        top: 0;
        z-index: 1;
        background: var(--surface);
      }
      tbody tr:hover,
      tbody tr:focus-within {
        background: var(--control);
      }
      tbody tr.selected-row {
        background: color-mix(in srgb, var(--accent) 12%, var(--surface));
      }
      .row-select {
        width: 100%;
        min-height: 25px;
        padding: 2px 3px;
        border: 0;
        background: transparent;
        color: inherit;
        text-align: left;
        cursor: pointer;
      }
      .row-select:focus-visible {
        outline: 2px solid var(--accent);
        outline-offset: -2px;
      }
      .details-panel {
        min-width: 0;
        padding: 9px;
        border: 1px solid var(--border);
        border-radius: 5px;
        background: color-mix(in srgb, var(--surface) 88%, var(--control));
        overflow-wrap: anywhere;
      }
      .details-panel h4 {
        margin: 0 0 8px;
      }
      .detail-list {
        display: grid;
        grid-template-columns: repeat(2, minmax(0, 1fr));
        gap: 6px 10px;
        margin: 8px 0;
        font-size: 12px;
      }
      .detail-list div {
        min-width: 0;
      }
      .detail-list dt {
        color: var(--muted);
      }
      .detail-list dd {
        margin: 1px 0 0;
        overflow-wrap: anywhere;
      }
      .coverage,
      .notice {
        border-top: 1px solid var(--border);
        margin-top: 8px;
        padding-top: 7px;
        font-size: 12px;
      }
      .coverage p {
        margin: 4px 0;
      }
      .notice {
        color: var(--muted);
      }
      .technical-value {
        color: var(--muted);
        font-size: 11px;
      }
      .preferences {
        max-width: 760px;
      }
      .preference-control {
        padding: 10px 0;
        border-bottom: 1px solid var(--border);
      }
      .preference-control select {
        min-width: min(240px, 45%);
      }
      .error {
        color: var(--danger, #b42318);
      }
      .muted,
      .save-status {
        color: var(--muted);
      }
      button {
        min-height: 30px;
      }
      @media (max-width: 850px) {
        .workspace-grid,
        .diagnostics-grid {
          grid-template-columns: minmax(0, 1fr);
        }
      }
      @media (max-width: 560px) {
        .section-heading,
        .preference-control {
          align-items: flex-start;
          flex-direction: column;
        }
        .detail-list {
          grid-template-columns: minmax(0, 1fr);
        }
        .preference-control select {
          width: 100%;
          min-width: 0;
        }
      }
    `,
  ],
})
export class SettingsPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'settings')!;
  readonly coordinator = inject(SynchronizationCoordinator);
  readonly context = inject(ApplicationContext);
  readonly dateTime = formatDateTime;
  readonly relativeTime = formatRelativeTime;
  readonly view = signal<SettingsView>('synchronization');
  readonly preferenceSaved = signal(false);
  readonly inventoryPreferenceSaved = signal(false);
  readonly selectedWorkflowKey = signal('');
  readonly selectedExecutionId = signal('');
  readonly selectedAttemptId = signal<number | null>(null);
  readonly executionWorkflowFilter = signal('');
  readonly executionResultFilter = signal('');
  readonly attemptWorkflowFilter = signal('');
  readonly attemptResultFilter = signal('');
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
      if (!this.isMarketWorkflow(attempt.workflow)) return true;
      return currentExecutions.some((execution) => execution.id === attempt.executionId);
    });
  });
  readonly filteredExecutions = computed(() =>
    this.executions().filter(
      (execution) =>
        (!this.executionWorkflowFilter() ||
          execution.workflow === this.executionWorkflowFilter()) &&
        (!this.executionResultFilter() ||
          this.statusLabel(execution.status) === this.executionResultFilter()),
    ),
  );
  readonly filteredAttempts = computed(() =>
    this.attempts().filter(
      (attempt) =>
        (!this.attemptWorkflowFilter() || attempt.workflow === this.attemptWorkflowFilter()) &&
        (!this.attemptResultFilter() ||
          this.attemptResultLabel(attempt) === this.attemptResultFilter()),
    ),
  );
  readonly executionWorkflowOptions = computed(() =>
    this.unique(this.executions().map((execution) => execution.workflow)),
  );
  readonly attemptWorkflowOptions = computed(() =>
    this.unique(this.attempts().map((attempt) => attempt.workflow)),
  );
  readonly executionResultOptions = computed(() =>
    this.unique(this.executions().map((execution) => this.statusLabel(execution.status))),
  );
  readonly attemptResultOptions = computed(() =>
    this.unique(this.attempts().map((attempt) => this.attemptResultLabel(attempt))),
  );
  readonly selectedWorkflow = computed(
    () =>
      this.workflows().find(
        (workflow) => this.workflowKey(workflow) === this.selectedWorkflowKey(),
      ) ??
      this.workflows()[0] ??
      null,
  );
  readonly selectedExecution = computed(
    () =>
      this.filteredExecutions().find((execution) => execution.id === this.selectedExecutionId()) ??
      this.filteredExecutions()[0] ??
      null,
  );
  readonly selectedAttempt = computed(
    () =>
      this.filteredAttempts().find((attempt) => attempt.id === this.selectedAttemptId()) ??
      this.filteredAttempts()[0] ??
      null,
  );
  readonly error = this.coordinator.error;

  constructor() {
    this.refresh();
  }

  refresh(): void {
    this.coordinator
      .refresh()
      .pipe(
        catchError(() => EMPTY),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe();
  }

  run(workflow: string, datasetKey?: string): void {
    const key = datasetKey ?? (workflow.includes('market') ? this.marketDatasetKey() : 'GLOBAL');
    this.coordinator
      .trigger(workflow, key, marketScopeFromDatasetKey(key))
      .pipe(
        catchError(() => EMPTY),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe();
  }

  selectWorkflow(workflow: SyncWorkflowStatus): void {
    this.selectedWorkflowKey.set(this.workflowKey(workflow));
  }

  selectExecution(execution: SyncExecution): void {
    this.selectedExecutionId.set(execution.id);
  }

  selectAttempt(attempt: SyncProviderAttempt): void {
    this.selectedAttemptId.set(attempt.id);
  }

  setDefaultCharacter(id: string | null): void {
    this.preferenceSaved.set(this.context.setDefaultCharacter(id));
  }

  setInventoryFreshnessInterval(value: unknown): void {
    this.inventoryPreferenceSaved.set(this.context.setInventoryFreshnessInterval(value));
  }

  workflowKey(workflow: SyncWorkflowStatus): string {
    return `${workflow.workflow}|${workflow.datasetKey}`;
  }

  workflowLabel(workflow: string): string {
    return (
      {
        catalog: 'Catalog',
        'profession-reference': 'Profession reference',
        'current-market': 'Current market',
        'market-history': 'Historical market',
      }[workflow] ?? this.humanize(workflow)
    );
  }

  datasetLabel(datasetKey: string): string {
    return datasetKey === 'GLOBAL' ? 'Global dataset' : datasetKey.split('|').join(' · ');
  }

  cachedDataLabel(workflow: SyncWorkflowStatus): string {
    if (workflow.workflow === 'market-history') return 'Per-item cache';
    if (!(workflow.publishedAt || workflow.lastSuccessAt)) return 'Not available';
    return this.isRefreshDue(workflow) ? 'Available · may be stale' : 'Available';
  }

  lastUpdatedLabel(workflow: SyncWorkflowStatus): string {
    if (workflow.workflow === 'market-history') return 'Per-item';
    const timestamp = this.lastUpdatedValue(workflow);
    return timestamp ? this.relativeTime(timestamp) : '--';
  }

  lastUpdatedValue(workflow: SyncWorkflowStatus): string | null {
    if (workflow.workflow === 'market-history') return null;
    return workflow.observedAt ?? workflow.publishedAt ?? workflow.lastSuccessAt;
  }

  availabilityLabel(availability: string): string {
    return (
      {
        READY: 'Ready',
        NOT_CONFIGURED: 'Not configured',
        UNAVAILABLE: 'Unavailable',
        UNAUTHORIZED: 'Authorization required',
      }[availability] ?? this.humanize(availability)
    );
  }

  availabilityHelp(availability: string): string {
    return (
      {
        NOT_CONFIGURED: 'No provider is configured for this workflow.',
        UNAVAILABLE: 'The provider is unavailable. Cached data remains available where shown.',
        UNAUTHORIZED:
          'Provider authorization is unavailable. Check configuration; no credentials are shown here.',
      }[availability] ?? 'The provider is not ready.'
    );
  }

  statusLabel(status: string): string {
    return (
      {
        NOT_RUN: 'Not run',
        LEGACY_UNVERIFIED: 'Legacy data not verified',
        QUEUED: 'Queued',
        RUNNING: 'Running',
        RETRY_WAIT: 'Waiting to retry',
        SUCCEEDED: 'Succeeded',
        UNCHANGED: 'No changes',
        INTERRUPTED: 'Interrupted',
        BLOCKED: 'Blocked',
        FAILED_PERMANENT: 'Failed',
        FAILED_RETRY_EXHAUSTED: 'Failed after retries',
        DEFERRED_RATE_LIMIT: 'Deferred by provider',
        REJECTED_CAPACITY: 'Not accepted',
        QUEUE_EXPIRED: 'Queue expired',
        SUPERSEDED: 'Superseded',
        RETRYABLE_FAILURE: 'Retryable failure',
        RATE_LIMITED: 'Rate limited',
        UNAUTHORIZED: 'Authorization failed',
        INVALID_DATA: 'Invalid data',
        FAILED: 'Failed',
      }[status] ?? this.humanize(status)
    );
  }

  phaseLabel(phase: string): string {
    return (
      {
        QUEUED: 'Queued',
        FETCHING: 'Retrieving data',
        NORMALIZING: 'Normalizing data',
        VALIDATING: 'Validating data',
        STAGING: 'Preparing publication',
        PUBLISHING: 'Publishing data',
        CLEANUP_PENDING: 'Cleanup pending',
        RETRY_WAIT: 'Waiting to retry',
        COMPLETE: 'Complete',
      }[phase] ?? this.humanize(phase)
    );
  }

  triggerLabel(trigger: string): string {
    return (
      {
        MANUAL: 'Manual request',
        SCHEDULED: 'Scheduled',
        RECOVERY: 'Recovery',
      }[trigger] ?? this.humanize(trigger)
    );
  }

  attemptResultLabel(attempt: SyncProviderAttempt): string {
    return this.attemptHasStaleStatus(attempt)
      ? 'Stale attempt status'
      : this.statusLabel(attempt.status);
  }

  attemptHasStaleStatus(attempt: SyncProviderAttempt): boolean {
    const execution = this.linkedExecution(attempt);
    return (
      attempt.status === 'RUNNING' &&
      execution !== null &&
      !this.coordinator.isActive(execution.status)
    );
  }

  attemptCompletedLabel(attempt: SyncProviderAttempt): string {
    if (attempt.completedAt) return this.dateTime(attempt.completedAt);
    return this.attemptHasStaleStatus(attempt) ? 'Not recorded' : 'In progress';
  }

  linkedExecution(attempt: SyncProviderAttempt): SyncExecution | null {
    return this.executions().find((execution) => execution.id === attempt.executionId) ?? null;
  }

  exactTime(value: string | null): string {
    return value ? this.dateTime(value) : '--';
  }

  isActive(status: string): boolean {
    return this.coordinator.isActive(status);
  }

  private isRefreshDue(workflow: SyncWorkflowStatus): boolean {
    return (
      workflow.nextEligibleAt !== null &&
      Number.isFinite(Date.parse(workflow.nextEligibleAt)) &&
      Date.parse(workflow.nextEligibleAt) <= Date.now()
    );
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

  private unique(values: string[]): string[] {
    return [...new Set(values)].sort((left, right) => left.localeCompare(right));
  }

  private humanize(value: string): string {
    return value
      .toLowerCase()
      .split('_')
      .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
      .join(' ');
  }
}

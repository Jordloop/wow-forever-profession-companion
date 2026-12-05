import { Component, computed, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ApplicationContext } from '../../core/application-context';
import { SynchronizationCoordinator } from '../../core/synchronization-coordinator';
import { currentMarketMessage } from '../../core/current-market-message';
import { workspaces } from '../../core/workspaces';

@Component({
  selector: 'app-overview-page',
  imports: [CommonModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    @if (!context.characterId()) {
      <section class="panel">
        No character selected. General market browsing remains available.
      </section>
    } @else {
      <section class="panel">Character selected: {{ context.characterId() }}</section>
    }
    <section class="panel">
      <h2>Market intelligence</h2>
      <p>{{ marketMessage() }}</p>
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
    `,
  ],
})
export class OverviewPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'overview')!;
  readonly context = inject(ApplicationContext);
  private readonly synchronization = inject(SynchronizationCoordinator);
  readonly marketMessage = computed(() => {
    const market = this.context.market();
    const datasetKey = `${market.region}|${market.ruleset}|${market.faction}`;
    const status =
      this.synchronization
        .workflows()
        .find(
          (workflow) =>
            workflow.workflow === 'current-market' && workflow.datasetKey === datasetKey,
        ) ??
      this.synchronization
        .workflows()
        .find(
          (workflow) =>
            workflow.workflow === 'current-market' && workflow.datasetKey === 'UNCONFIGURED',
        ) ??
      null;
    const latestRun =
      this.synchronization
        .executions()
        .find(
          (execution) =>
            execution.workflow === 'current-market' && execution.datasetKey === datasetKey,
        ) ?? null;
    return currentMarketMessage(status, latestRun, null);
  });
}

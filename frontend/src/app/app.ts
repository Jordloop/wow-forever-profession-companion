import { Component, HostListener, computed, inject } from '@angular/core';
import { EMPTY } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { FormsModule } from '@angular/forms';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { ApplicationContext } from './core/application-context';
import { SynchronizationCoordinator } from './core/synchronization-coordinator';
import { workspaces } from './core/workspaces';
import { ErrorNoticeComponent } from './shared/error-notice';
import { ApiService } from './core/api.service';
import { formatDateTime, formatMissing, formatRelativeTime } from './shared/formatting';

@Component({
  selector: 'app-root',
  imports: [FormsModule, RouterLink, RouterLinkActive, RouterOutlet, ErrorNoticeComponent],
  templateUrl: './app.html',
  styleUrl: './app.scss',
})
export class App {
  readonly context = inject(ApplicationContext);
  readonly groups = ['Gameplay', 'Management'] as const;
  readonly workspaces = workspaces;
  private readonly api = inject(ApiService);
  readonly synchronization = inject(SynchronizationCoordinator);
  readonly marketDatasetKey = computed(() => {
    const market = this.context.market();
    return `${market.region}|${market.ruleset}|${market.faction}`;
  });
  readonly marketStatus = computed(
    () =>
      this.synchronization
        .workflows()
        .find(
          (workflow) =>
            workflow.workflow === 'current-market' &&
            workflow.datasetKey === this.marketDatasetKey(),
        ) ??
      this.synchronization
        .workflows()
        .find(
          (workflow) =>
            workflow.workflow === 'current-market' && workflow.datasetKey === 'UNCONFIGURED',
        ) ??
      null,
  );
  readonly marketActionError = computed(() =>
    this.synchronization.actionError('current-market', this.marketDatasetKey()),
  );
  readonly marketBusy = computed(() => {
    const status = this.marketStatus();
    return (
      this.synchronization.isTriggering('current-market', this.marketDatasetKey()) ||
      (status !== null && this.synchronization.isActive(status.status))
    );
  });
  readonly refreshMessage = computed(() => this.currentMarketMessage());

  constructor() {
    const request = this.context.beginCharacterListRequest();
    this.api.characters().subscribe({
      next: (value) => this.context.setCharacters(value, request),
      error: () => this.context.failCharacterListRequest(request),
    });
  }

  selectCharacter(id: string | null) {
    this.context.selectCharacter(id);
  }

  retryCharacterList(): void {
    const request = this.context.beginCharacterListRequest();
    this.api.characters().subscribe({
      next: (value) => this.context.setCharacters(value, request),
      error: () => this.context.failCharacterListRequest(request),
    });
  }

  refreshCurrentMarket() {
    this.synchronization
      .trigger('current-market', this.marketDatasetKey(), this.context.market())
      .pipe(catchError(() => EMPTY))
      .subscribe();
  }

  private currentMarketMessage(): string {
    const status = this.marketStatus();
    const latestRun = this.synchronization
      .executions()
      .find(
        (execution) =>
          execution.workflow === 'current-market' &&
          execution.datasetKey === this.marketDatasetKey(),
      );
    if (this.marketActionError()) {
      return this.marketActionError()!;
    }
    if (status && this.synchronization.isActive(status.status)) {
      return `Current-market synchronization ${status.status.toLowerCase()}.`;
    }
    if (latestRun?.failureReason) {
      return latestRun.failureReason;
    }
    if (status?.failureReason) {
      return status.failureReason;
    }
    if (status && status.availability !== 'READY') {
      return (
        (
          {
            NOT_CONFIGURED: 'No current-market provider is configured.',
            UNAVAILABLE: 'Current-market refresh is unavailable.',
            UNAUTHORIZED: 'Current-market provider authorization is required.',
          } as Record<string, string>
        )[status.availability] ?? 'Current-market provider is not ready.'
      );
    }
    if (status?.status === 'UNCHANGED' && status.observedAt) {
      return `Verified unchanged; source observed ${formatDateTime(status.observedAt)} (${formatRelativeTime(status.observedAt)}).`;
    }
    if (status?.publishedAt) {
      return `Last publication ${formatDateTime(status.publishedAt)}; source observed ${
        status.observedAt
          ? `${formatDateTime(status.observedAt)} (${formatRelativeTime(status.observedAt)})`
          : formatMissing(null)
      }.`;
    }
    return status
      ? 'No verified current-market snapshot available.'
      : 'Market status is unavailable for this context. Check provider configuration.';
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    if (!this.context.hasUnsavedEdits()) return;
    event.preventDefault();
    event.returnValue = '';
  }
}

import { Component, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ApiService, CatalogItem, MarketItem } from '../../core/api.service';
import { workspaces } from '../../core/workspaces';

@Component({
  selector: 'app-market-page',
  imports: [CommonModule, FormsModule],
  template: `
    <h1>{{ workspace.title }}</h1>
    <p class="muted">{{ workspace.description }}</p>
    <section class="panel">
      <label
        >Search item catalog
        <input [(ngModel)]="query" (ngModelChange)="search()" placeholder="Copper" />
      </label>
      <div class="list">
        @if (items().length === 0) {
          <p class="muted">No catalog items are currently available.</p>
        }
        @for (item of items(); track item.id) {
          <button
            type="button"
            (click)="select(item)"
            [class.selected]="selected()?.id === item.id"
          >
            {{ item.name }}
          </button>
        }
      </div>
    </section>
    <section class="panel">
      <h2>Watchlist</h2>
      @for (item of watched(); track item.itemId) {
        <div class="watch-row">
          <button type="button" (click)="selectById(item.itemId)">{{ item.name }}</button>
          <span
            >{{ money(item.minimumCopper) }} minimum ·
            {{ item.observedAt ?? 'Unknown observation' }}</span
          >
          <button type="button" (click)="removeWatch(item.itemId)">Remove</button>
        </div>
      }
      @if (watched().length === 0) {
        <p class="muted">No watched items.</p>
      }
    </section>
    @if (selectedMarket(); as market) {
      <section class="panel">
        <h2>{{ market.name }}</h2>
        <p>Minimum: {{ money(market.minimumCopper) }} · Median: {{ money(market.medianCopper) }}</p>
        <p class="muted">Observed {{ market.observedAt }} · Source {{ market.provenance }}</p>
        <button type="button" (click)="toggleWatch(market.id)">Toggle watchlist</button>
      </section>
    }
    @if (selected() && !selectedMarket()) {
      <section class="panel">
        <h2>{{ selected()?.name }}</h2>
        @if (marketLoading()) {
          <p>Loading market snapshot…</p>
        } @else {
          <p>No market snapshot is available for this item.</p>
        }
      </section>
    }
    @if (history().length > 0) {
      <section class="panel">
        <h2>Seven-day minimum/median history</h2>
        <svg
          viewBox="0 0 720 220"
          role="img"
          aria-label="Seven-day market history chart"
          class="history-chart"
        >
          @for (point of history(); track point.observedAt; let i = $index) {
            @if (i % 24 === 0) {
              <circle
                [attr.cx]="chartX(i)"
                [attr.cy]="chartY(point.medianCopper)"
                r="3"
                fill="#d5b47b"
              >
                <title>{{ point.observedAt }} · {{ money(point.medianCopper) }}</title>
              </circle>
            }
          }
        </svg>
        <p class="muted">
          Maximum is unavailable unless a source provides it. Gaps are not observations.
        </p>
      </section>
    }
    @if (selected() && history().length === 0) {
      <section class="panel">
        <h2>Seven-day history</h2>
        <p>No market history is available for this item.</p>
      </section>
    }
  `,
  styles: [
    `
      .list {
        display: flex;
        flex-wrap: wrap;
        gap: 8px;
        margin-top: 10px;
      }
      .list button {
        border: 1px solid var(--border);
      }
      .selected {
        border-color: var(--accent) !important;
      }
      .notice {
        border-left: 3px solid var(--accent);
        padding: 8px;
        background: var(--control);
      }
      label {
        display: block;
      }
      .muted {
        color: var(--muted);
      }
      .panel {
        background: var(--surface);
        border: 1px solid var(--border);
        border-radius: 6px;
        padding: 12px;
        margin: 10px 0;
      }
      .watch-row {
        display: flex;
        align-items: center;
        gap: 10px;
        border-bottom: 1px solid var(--border);
        padding: 6px 0;
      }
      .history-chart {
        width: 100%;
        min-height: 220px;
        background: var(--control);
      }
    `,
  ],
})
export class MarketPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'market')!;
  private readonly api = inject(ApiService);
  readonly items = signal<CatalogItem[]>([]);
  readonly selected = signal<CatalogItem | null>(null);
  readonly selectedMarket = signal<MarketItem | null>(null);
  readonly marketLoading = signal(false);
  readonly history = signal<
    Array<{
      observedAt: string;
      minimumCopper: number | null;
      medianCopper: number | null;
      maximumCopper: number | null;
    }>
  >([]);
  readonly watched = signal<
    Array<{
      itemId: number;
      name: string;
      minimumCopper: number | null;
      medianCopper: number | null;
      observedAt: string | null;
      provenance: string | null;
    }>
  >([]);
  query = '';

  constructor() {
    this.search();
    this.loadWatchlist();
  }

  search() {
    this.api.items(this.query).subscribe({
      next: (value) => this.items.set(value),
      error: () => this.items.set([]),
    });
  }

  select(item: CatalogItem) {
    this.selected.set(item);
    this.selectedMarket.set(null);
    this.history.set([]);
    this.marketLoading.set(true);
    this.api.market(item.id).subscribe({
      next: (value) => {
        this.selectedMarket.set(value);
        this.marketLoading.set(false);
      },
      error: () => this.marketLoading.set(false),
    });
    this.api.history(item.id).subscribe((value) => this.history.set(value));
  }

  selectById(itemId: number) {
    const item = this.items().find((candidate) => candidate.id === itemId);
    if (item) {
      this.select(item);
      return;
    }
    this.api.items().subscribe((values) => {
      const match = values.find((candidate) => candidate.id === itemId);
      if (match) this.select(match);
    });
  }

  loadWatchlist() {
    this.api.watchlist().subscribe({
      next: (value) => this.watched.set(value),
      error: () => this.watched.set([]),
    });
  }

  toggleWatch(itemId: number) {
    const watched = this.watched().some((item) => item.itemId === itemId);
    const operation = watched ? this.api.removeWatchlist(itemId) : this.api.addWatchlist(itemId);
    operation.subscribe(() => this.loadWatchlist());
  }

  removeWatch(itemId: number) {
    this.api.removeWatchlist(itemId).subscribe(() => this.loadWatchlist());
  }

  chartX(index: number) {
    return 20 + (index / Math.max(1, this.history().length - 1)) * 680;
  }

  chartY(copper: number | null) {
    if (copper == null) return 110;
    return 200 - ((copper - 100) / 100) * 180;
  }

  money(copper: number | null) {
    if (copper == null) return 'Unknown';
    return `${Math.floor(copper / 10000)}g ${Math.floor((copper % 10000) / 100)}s ${copper % 100}c`;
  }
}

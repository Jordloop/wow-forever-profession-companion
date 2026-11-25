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
    @if (selectedMarket(); as market) {
      <section class="panel">
        <h2>{{ market.name }}</h2>
        <p>Minimum: {{ money(market.minimumCopper) }} · Median: {{ money(market.medianCopper) }}</p>
        <p class="muted">Observed {{ market.observedAt }} · Source {{ market.provenance }}</p>
        @if (market.provenance === 'SYNTHETIC_FIXTURE') {
          <p class="notice">Synthetic fixture for local verification; no live market data.</p>
        }
        <p>Data source: Blizzard canonical/market data with a synthetic local snapshot.</p>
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
    `,
  ],
})
export class MarketPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'market')!;
  private readonly api = inject(ApiService);
  readonly items = signal<CatalogItem[]>([]);
  readonly selected = signal<CatalogItem | null>(null);
  readonly selectedMarket = signal<MarketItem | null>(null);
  query = '';

  constructor() {
    this.search();
  }

  search() {
    this.api.items(this.query).subscribe({
      next: (value) => this.items.set(value),
      error: () => this.items.set([]),
    });
  }

  select(item: CatalogItem) {
    this.selected.set(item);
    this.api.market(item.id).subscribe((value) => this.selectedMarket.set(value));
  }

  money(copper: number | null) {
    if (copper == null) return 'Unknown';
    return `${Math.floor(copper / 10000)}g ${Math.floor((copper % 10000) / 100)}s ${copper % 100}c`;
  }
}

import { Component, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ApiService, CatalogItem, MarketItem, MarketListing } from '../../core/api.service';
import { workspaces } from '../../core/workspaces';
import { SourceAttribution, type DataSource } from '../../shared/source-attribution';

@Component({
  selector: 'app-market-page',
  imports: [CommonModule, FormsModule, SourceAttribution],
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
          <span>
            {{ money(item.minimumCopper) }} minimum · Supply
            {{ item.supplyComplete && item.supply != null ? item.supply : 'Unknown' }} ·
            {{ item.listingCount ?? 'Unknown' }} listing records · Observed
            {{ item.observedAt ?? 'unknown' }} · Retrieved {{ item.retrievedAt ?? 'unknown' }}
          </span>
          <app-source-attribution [sources]="sourceNames(item.provenance)" />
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
        <p>
          Minimum unit price: {{ money(market.minimumCopper) }} · Listing-weighted median:
          {{ money(market.medianCopper) }}
        </p>
        <p>
          Available supply:
          {{ market.supplyComplete && market.supply != null ? market.supply : 'Unknown' }} · Auction
          listing records:
          {{ market.listingCount ?? 'Unknown' }}
        </p>
        @if (market.quantityWeightedMedianCopper != null) {
          <p>Quantity-weighted lower median: {{ money(market.quantityWeightedMedianCopper) }}</p>
        }
        @if (market.maximumVerified && market.maximumCopper != null) {
          <p>Verified maximum unit price: {{ money(market.maximumCopper) }}</p>
        }
        <p class="muted">
          Observed {{ market.observedAt }} · Retrieved {{ market.retrievedAt }} · Source
          {{ market.provenance }}
        </p>
        @if (market.publishedAt) {
          <p class="muted">Published {{ market.publishedAt }}</p>
        }
        <app-source-attribution [sources]="sourceNames(market.provenance)" />
        <button type="button" (click)="toggleWatch(market.id)">Toggle watchlist</button>
      </section>
      @if (market.listingRecordsSupported) {
        <section class="panel">
          <h2>Current auction listings</h2>
          @for (listing of listings(); track listing.providerListingId ?? $index) {
            <div class="listing-row">
              <span>{{ money(listing.unitPriceCopper) }} per unit</span>
              <span>
                {{
                  listing.availableQuantity == null
                    ? 'Quantity unavailable'
                    : 'Quantity ' + listing.availableQuantity
                }}
              </span>
              <span>{{ listing.timeLeft ?? 'Duration unavailable' }}</span>
              <app-source-attribution
                [sources]="sourceNames(listing.provenance + ' ' + listing.provider)"
              />
            </div>
          }
          @if (listingLoading()) {
            <p class="muted">Loading current listings…</p>
          } @else if (listingError()) {
            <p class="muted">{{ listingError() }}</p>
            <button type="button" (click)="loadMoreListings()">Retry listing load</button>
          } @else if (listings().length === 0) {
            <p class="muted">The published snapshot contains no current listings.</p>
          }
          @if (hasMoreListings()) {
            <button type="button" (click)="loadMoreListings()">Load more listings</button>
          }
        </section>
      }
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
      .listing-row {
        display: grid;
        grid-template-columns: repeat(3, minmax(0, 1fr));
        gap: 8px;
        border-bottom: 1px solid var(--border);
        padding: 8px 0;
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
  readonly listings = signal<MarketListing[]>([]);
  readonly listingLoading = signal(false);
  readonly listingError = signal<string | null>(null);
  readonly hasMoreListings = signal(false);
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
      quantityWeightedMedianCopper: number | null;
      supply: number | null;
      supplyComplete: boolean | null;
      listingCount: number | null;
      maximumCopper: number | null;
      maximumVerified: boolean | null;
      listingRecordsSupported: boolean | null;
      observedAt: string | null;
      retrievedAt: string | null;
      publishedAt: string | null;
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
    this.listings.set([]);
    this.listingError.set(null);
    this.hasMoreListings.set(false);
    this.history.set([]);
    this.marketLoading.set(true);
    this.api.market(item.id).subscribe({
      next: (value) => {
        if (this.selected()?.id !== item.id) return;
        this.selectedMarket.set(value);
        this.marketLoading.set(false);
        if (value.listingRecordsSupported) {
          this.loadListings(item.id, 0, false);
        }
      },
      error: () => {
        if (this.selected()?.id === item.id) this.marketLoading.set(false);
      },
    });
    this.api.history(item.id).subscribe((value) => {
      if (this.selected()?.id === item.id) this.history.set(value);
    });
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

  loadMoreListings() {
    const itemId = this.selected()?.id;
    if (itemId != null && !this.listingLoading()) {
      this.loadListings(itemId, this.listings().length, true);
    }
  }

  sourceNames(provenance: string | null): DataSource[] {
    const normalized = (provenance ?? '').toLowerCase();
    return (['foreverdb', 'blizzard', 'tk'] as DataSource[]).filter((source) =>
      normalized.includes(source),
    );
  }

  private loadListings(itemId: number, offset: number, append: boolean) {
    this.listingLoading.set(true);
    this.listingError.set(null);
    this.api.marketListings(itemId, 100, offset).subscribe({
      next: (value) => {
        if (this.selected()?.id !== itemId) return;
        this.listings.update((existing) => (append ? [...existing, ...value] : value));
        this.hasMoreListings.set(value.length === 100);
        this.listingLoading.set(false);
      },
      error: () => {
        if (this.selected()?.id === itemId) {
          this.listingLoading.set(false);
          this.listingError.set('Could not load current auction listings.');
        }
      },
    });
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

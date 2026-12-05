import { Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import {
  ApiService,
  CatalogItem,
  MarketHistoryObservation,
  MarketItem,
  MarketMappingCoverage,
  MarketListing,
  MarketScopeRequest,
} from '../../core/api.service';
import { HttpErrorResponse } from '@angular/common/http';
import { ApplicationContext } from '../../core/application-context';
import { SynchronizationCoordinator } from '../../core/synchronization-coordinator';
import { workspaces } from '../../core/workspaces';
import {
  SourceAttribution,
  sourceAttribution,
  type DataSource,
} from '../../shared/source-attribution';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subject, catchError, map, of, switchMap, timer } from 'rxjs';

type HistorySeries = 'both' | 'minimum' | 'median';

interface ChartObservation extends MarketHistoryObservation {
  timestamp: number;
}

interface ChartPoint {
  key: string;
  observedAt: string;
  timestamp: number;
  series: 'minimum' | 'median';
  label: string;
  value: number;
}

const HISTORY_WINDOW_MS = 7 * 24 * 60 * 60 * 1000;
const SEARCH_DEBOUNCE_MS = 100;
const CATALOG_PAGE_SIZE = 50;
const LISTING_PAGE_SIZE = 100;
const CHART_LEFT = 70;
const CHART_RIGHT = 700;
const CHART_TOP = 20;
const CHART_BOTTOM = 190;

@Component({
  selector: 'app-market-page',
  imports: [CommonModule, FormsModule, SourceAttribution],
  template: `
    <h1>{{ workspace.title }}</h1>
    <p class="muted">{{ workspace.description }}</p>
    @if (coverage(); as currentCoverage) {
      <p class="notice" role="status">
        Source retrieval {{ currentCoverage.sourceComplete ? 'complete' : 'incomplete' }} ·
        {{ currentCoverage.mappedItems }} / {{ currentCoverage.totalItems }}
        items mapped · {{ currentCoverage.unresolvedItems }} unresolved
        @if (!currentCoverage.mappingComplete) { · Catalog mapping incomplete }
      </p>
    } @else if (coverageError()) {
      <p class="error" role="alert">Market mapping coverage could not be loaded.</p>
    }
    <section class="panel">
      <label
        >Search item catalog
        <input [(ngModel)]="query" (ngModelChange)="search()" placeholder="Copper" />
      </label>
      <div class="list">
        @if (searchLoading()) {
          <p class="muted" role="status">Searching item catalog…</p>
        } @else if (searchError()) {
          <p class="error" role="alert">{{ searchError() }}</p>
          <button type="button" (click)="retrySearch()">Retry search</button>
        } @else if (items().length === 0) {
          <p class="muted">No catalog items are currently available.</p>
        }
        @for (item of items(); track item.id) {
          <div>
            <button
              type="button"
              (click)="select(item)"
              [class.selected]="selected()?.id === item.id"
            >
              {{ item.name }}
            </button>
            <app-source-attribution
              label="Catalog name source:"
              [sources]="attributionForProvider(item.sourceProvider)"
              [providerSources]="item.sources ?? []"
            />
            <span>Vendor sell: {{ money(item.vendorSellCopper) }}</span>
            <app-source-attribution
              label="Vendor-sell source:"
              [sources]="attributionForProvider(item.vendorSellSourceProvider)"
              [providerSources]="item.vendorSellSources ?? []"
            />
          </div>
        }
      </div>
      @if (items().length > 0 || catalogOffset() > 0) {
        <div class="catalog-pages">
          <button
            type="button"
            (click)="previousCatalogPage()"
            [disabled]="searchLoading() || catalogOffset() === 0"
          >
            Previous items
          </button>
          <span>Page {{ catalogOffset() / CATALOG_PAGE_SIZE + 1 }}</span>
          <button
            type="button"
            (click)="nextCatalogPage()"
            [disabled]="searchLoading() || !hasMoreItems()"
          >
            Next items
          </button>
        </div>
      }
    </section>
    <section class="panel">
      <h2>Watchlist</h2>
      @if (catalogLookupError()) {
        <p class="error" role="alert">{{ catalogLookupError() }}</p>
      }
      @for (item of watched(); track item.itemId) {
        <div class="watch-row">
          <button type="button" (click)="selectById(item.itemId)">{{ item.name }}</button>
          <app-source-attribution
            label="Catalog name source:"
            [sources]="attributionForProvider(item.itemSourceProvider)"
          />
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
        <app-source-attribution
          label="Catalog name source:"
          [sources]="attributionForProvider(market.sourceProvider)"
          [providerSources]="market.sources ?? []"
        />
        @if (market.vendorSellCopper !== null) {
          <p>Vendor sell: {{ money(market.vendorSellCopper) }}</p>
          <app-source-attribution
            label="Vendor-sell source:"
            [sources]="attributionForProvider(market.vendorSellSourceProvider)"
            [providerSources]="market.vendorSellSources ?? []"
          />
        }
        <p>
          Minimum unit price: {{ money(market.minimumCopper) }} · Listing-record median:
          {{ money(market.medianCopper) }}
        </p>
        <p>
          Available supply:
          {{ market.supplyComplete && market.supply != null ? market.supply : 'Unknown' }} ·
          {{ market.listingRecordsSupported ? 'Auction listing records' : 'Auction listings' }}:
          {{ market.listingCount ?? 'Unknown' }}
        </p>
        @if (market.quantityWeightedMedianCopper != null) {
          <p>
            {{
              market.medianMethod === 'TK_UNIT_WEIGHTED_MEDIAN'
                ? 'Provider quantity-weighted median'
                : 'Quantity-weighted lower median'
            }}:
            {{ money(market.quantityWeightedMedianCopper) }}
          </p>
        }
        @if (market.maximumVerified && market.maximumCopper != null) {
          <p>Verified maximum unit price: {{ money(market.maximumCopper) }}</p>
        } @else if (market.medianMethod === 'TK_UNIT_WEIGHTED_MEDIAN') {
          <p>Maximum asking price: Unknown</p>
        }
        <p class="muted">
          Observed {{ market.observedAt }} · Retrieved {{ market.retrievedAt }} · Source
          {{ market.provenance }}
        </p>
        @if (market.publishedAt) {
          <p class="muted">Published {{ market.publishedAt }}</p>
        }
        <app-source-attribution [sources]="sourceNames(market.provenance)" />
        @if (market.medianMethod === 'TK_UNIT_WEIGHTED_MEDIAN') {
          <p class="muted">
            TK data is derived from Blizzard data; TK is not affiliated with or endorsed by Blizzard.
          </p>
        }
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
            <button type="button" (click)="retryListingLoad()">Retry listing load</button>
          } @else if (listings().length === 0) {
            <p class="muted">The published snapshot contains no current listings.</p>
          }
          @if (hasMoreListings() && !listingError()) {
            <button type="button" (click)="loadMoreListings()">Load more listings</button>
          }
        </section>
      }
    }
    @if (selected() && !selectedMarket()) {
      <section class="panel">
        <h2>{{ selected()?.name }}</h2>
        <app-source-attribution
          label="Catalog name source:"
          [sources]="attributionForProvider(selected()?.sourceProvider)"
          [providerSources]="selected()?.sources ?? []"
        />
        @if (selected()?.vendorSellCopper !== null) {
          <p>Vendor sell: {{ money(selected()?.vendorSellCopper ?? null) }}</p>
          <app-source-attribution
            label="Vendor-sell source:"
            [sources]="attributionForProvider(selected()?.vendorSellSourceProvider)"
            [providerSources]="selected()?.vendorSellSources ?? []"
          />
        }
        @if (marketLoading()) {
          <p>Loading market snapshot…</p>
        } @else if (marketError()) {
          <p class="error" role="alert">{{ marketError() }}</p>
          <button type="button" (click)="retrySelected()">Retry market snapshot</button>
        } @else {
          <p>No market snapshot is available for this item.</p>
        }
      </section>
    }
    @if (selected()) {
      <section class="panel">
        <h2>Seven-day minimum and median history</h2>
        <p class="muted">
          The listing-record median is distinct from the quantity-weighted median. Times are UTC;
          points show observations only, with no interpolation. Median methods are identified per point.
        </p>
        <div class="series-controls" role="group" aria-label="History series">
          <button
            type="button"
            [attr.aria-pressed]="historySeries() === 'both'"
            (click)="setHistorySeries('both')"
          >
            Minimum and median
          </button>
          <button
            type="button"
            [attr.aria-pressed]="historySeries() === 'minimum'"
            (click)="setHistorySeries('minimum')"
          >
            Minimum
          </button>
          <button
            type="button"
            [attr.aria-pressed]="historySeries() === 'median'"
            (click)="setHistorySeries('median')"
          >
            Median
          </button>
        </div>
        <app-source-attribution [sources]="historySourceNames()" />
        @if (historyLoading()) {
          <p class="muted" role="status">Loading seven-day market history…</p>
        } @else if (historyError()) {
          <p class="error" role="alert">{{ historyError() }}</p>
          <button type="button" (click)="retryHistory()">Retry history</button>
        } @else if (history().length === 0) {
          <p class="muted">No market history is available in the last seven days.</p>
        } @else {
          <div class="history-chart-container">
            <svg
              viewBox="0 0 720 240"
              role="img"
              aria-label="Seven-day market history with a UTC time axis"
              class="history-chart"
            >
              @for (tick of chartModel().priceTicks; track tick.value) {
                <line
                  [attr.x1]="CHART_LEFT"
                  [attr.x2]="CHART_RIGHT"
                  [attr.y1]="chartY(tick.value)"
                  [attr.y2]="chartY(tick.value)"
                  stroke="var(--border)"
                />
                <text
                  [attr.x]="CHART_LEFT - 8"
                  [attr.y]="chartY(tick.value) + 4"
                  text-anchor="end"
                  class="axis-label"
                >
                  {{ money(tick.value) }}
                </text>
              }
              @for (tick of chartModel().timeTicks; track tick.timestamp) {
                <line
                  [attr.x1]="chartX(tick.timestamp)"
                  [attr.x2]="chartX(tick.timestamp)"
                  [attr.y1]="CHART_TOP"
                  [attr.y2]="CHART_BOTTOM"
                  stroke="var(--border)"
                />
                <text
                  [attr.x]="chartX(tick.timestamp)"
                  y="218"
                  text-anchor="middle"
                  class="axis-label"
                >
                  {{ utcDate(tick.timestamp) }}
                </text>
              }
              @for (point of chartModel().points; track point.key) {
                <circle
                  [attr.cx]="chartX(point.timestamp)"
                  [attr.cy]="chartY(point.value)"
                  [attr.data-series]="point.series"
                  [attr.aria-label]="point.label + ' ' + money(point.value)"
                  r="3"
                  [attr.fill]="point.series === 'minimum' ? '#d5b47b' : '#8ab7df'"
                >
                  <title>
                    {{ utcTimestamp(point.observedAt) }} · {{ point.label }} ·
                    {{ money(point.value) }}
                  </title>
                </circle>
              }
            </svg>
          </div>
          @if (chartModel().points.length === 0) {
            <p class="muted" role="status">
              No non-null values are available for the selected history series.
            </p>
          }
          <p class="muted">
            Blank time spans are unobserved, not zero. Historical maximum is unavailable unless a
            source provides a verified value.
          </p>
        }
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
      .catalog-pages {
        display: flex;
        align-items: center;
        gap: 8px;
        margin-top: 10px;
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
      .error {
        color: var(--danger, #e69a9a);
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
        display: block;
        height: auto;
        min-width: 640px;
      }
      .history-chart-container {
        max-width: 100%;
        overflow-x: auto;
      }
      .axis-label {
        fill: var(--muted);
        font-size: 10px;
      }
      .series-controls {
        display: flex;
        flex-wrap: wrap;
        gap: 8px;
        margin: 10px 0;
      }
      .series-controls button[aria-pressed='true'] {
        border-color: var(--accent);
      }
    `,
  ],
})
export class MarketPage {
  readonly workspace = workspaces.find((workspace) => workspace.path === 'market')!;
  private readonly api = inject(ApiService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly context = inject(ApplicationContext);
  private readonly synchronization = inject(SynchronizationCoordinator);
  readonly coverage = signal<MarketMappingCoverage | null>(null);
  readonly coverageError = signal(false);
  readonly CHART_LEFT = CHART_LEFT;
  readonly CHART_RIGHT = CHART_RIGHT;
  readonly CHART_TOP = CHART_TOP;
  readonly CHART_BOTTOM = CHART_BOTTOM;
  readonly CATALOG_PAGE_SIZE = CATALOG_PAGE_SIZE;
  readonly items = signal<CatalogItem[]>([]);
  readonly catalogOffset = signal(0);
  readonly hasMoreItems = signal(false);
  readonly catalogLookupError = signal<string | null>(null);
  readonly searchLoading = signal(false);
  readonly searchError = signal<string | null>(null);
  readonly selected = signal<CatalogItem | null>(null);
  readonly selectedMarket = signal<MarketItem | null>(null);
  readonly marketLoading = signal(false);
  readonly marketError = signal<string | null>(null);
  readonly listings = signal<MarketListing[]>([]);
  readonly listingLoading = signal(false);
  readonly listingError = signal<string | null>(null);
  readonly hasMoreListings = signal(false);
  readonly history = signal<MarketHistoryObservation[]>([]);
  readonly historyLoading = signal(false);
  readonly historyError = signal<string | null>(null);
  readonly historySeries = signal<HistorySeries>('both');
  readonly historyWindowEnd = signal(Date.now());
  readonly chartModel = computed(() => {
    const end = this.historyWindowEnd();
    const start = end - HISTORY_WINDOW_MS;
    const observations: ChartObservation[] = this.history()
      .map((point) => ({ ...point, timestamp: Date.parse(point.observedAt) }))
      .filter(
        (point) =>
          Number.isFinite(point.timestamp) && point.timestamp >= start && point.timestamp <= end,
      )
      .sort((left, right) => left.timestamp - right.timestamp);
    const series = this.historySeries();
    const points = observations.flatMap((point): ChartPoint[] => {
      const selected: ChartPoint[] = [];
      if (series !== 'median' && point.minimumCopper != null) {
        selected.push({
          key: `${point.observedAt}:minimum`,
          observedAt: point.observedAt,
          timestamp: point.timestamp,
          series: 'minimum',
          label: 'Minimum',
          value: point.minimumCopper,
        });
      }
      const tkMedian = point.medianMethod === 'TK_UNIT_WEIGHTED_MEDIAN';
      const median = tkMedian ? point.quantityWeightedMedianCopper : point.medianCopper;
      if (series !== 'minimum' && median != null) {
        selected.push({
          key: `${point.observedAt}:median`,
          observedAt: point.observedAt,
          timestamp: point.timestamp,
          series: 'median',
          label: tkMedian ? 'Provider quantity-weighted median' : 'Listing-record median',
          value: median,
        });
      }
      return selected;
    });
    const values = points.map((point) => point.value);
    const rawMinimum = values.length ? Math.min(...values) : 0;
    const rawMaximum = values.length ? Math.max(...values) : 0;
    const padding = values.length ? Math.max(1, (rawMaximum - rawMinimum) * 0.1) : 1;
    const minimum = Math.max(0, rawMinimum - padding);
    const maximum = Math.max(rawMaximum + padding, minimum + 1);
    const priceTicks = Array.from({ length: 5 }, (_, index) => ({
      value: Math.round(minimum + ((maximum - minimum) * index) / 4),
    })).filter(
      (tick, index, ticks) =>
        ticks.findIndex((candidate) => candidate.value === tick.value) === index,
    );
    const timeTicks = Array.from({ length: 8 }, (_, index) => ({
      timestamp: start + (HISTORY_WINDOW_MS * index) / 7,
    }));
    return { start, end, observations, points, minimum, maximum, priceTicks, timeTicks };
  });
  readonly historySourceNames = computed(() => [
    ...new Set(this.history().flatMap((point) => this.sourceNames(point.provenance))),
  ]);
  readonly watched = signal<
    Array<{
      itemId: number;
      name: string;
      itemSourceProvider?: string | null;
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

  private readonly searchRequests = new Subject<{
    requestId: number;
    query: string;
    offset: number;
  }>();
  private readonly coverageRequests = new Subject<void>();
  private searchRequestId = 0;
  private previousSearchQuery: string | null = null;
  private catalogLookupId = 0;
  private selectionGeneration = 0;
  private historyRequestSequence = 0;
  private activeSelection: {
    itemId: number;
    generation: number;
    marketKey: string;
  } | null = null;
  private currentMarketKey = '';
  private listingRequestSequence = 0;
  private readonly listingRequestIds = new Map<number, number>();
  private readonly pendingListingOffsets = new Set<number>();
  private readonly failedListingOffsets = new Set<number>();
  private readonly listingPages = new Map<number, MarketListing[]>();
  private nextListingRequestOffset = 0;
  private nextListingAppendOffset = 0;
  private listingEndOffset: number | null = null;

  constructor() {
    this.currentMarketKey = this.marketKey(this.context.market());
    this.searchRequests
      .pipe(
        switchMap(({ requestId, query, offset }) =>
          timer(SEARCH_DEBOUNCE_MS).pipe(
            switchMap(() => this.api.items(query, CATALOG_PAGE_SIZE + 1, offset)),
            map((items) => ({ requestId, items })),
            catchError(() => of({ requestId, error: true as const })),
          ),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((result) => {
        if (result.requestId !== this.searchRequestId) return;
        this.searchLoading.set(false);
        if ('error' in result) {
          this.searchError.set('Could not search the item catalog. Retry the search.');
          return;
        }
        this.items.set(result.items.slice(0, CATALOG_PAGE_SIZE));
        this.hasMoreItems.set(result.items.length > CATALOG_PAGE_SIZE);
        this.searchError.set(null);
      });
    this.coverageRequests
      .pipe(
        switchMap(() =>
          this.api.marketCoverage().pipe(
            map((coverage) => ({ coverage })),
            catchError(() => of({ error: true as const })),
          ),
        ),
        takeUntilDestroyed(this.destroyRef),
      )
      .subscribe((result) => {
        if ('error' in result) {
          this.coverage.set(null);
          this.coverageError.set(true);
          return;
        }
        this.coverage.set(result.coverage?.marketKey === this.marketKey(this.context.market())
          ? result.coverage : null);
        this.coverageError.set(false);
      });
    effect(() => {
      const nextMarketKey = this.marketKey(this.context.market());
      if (nextMarketKey === this.currentMarketKey) return;
      this.currentMarketKey = nextMarketKey;
      const selected = untracked(() => this.selected());
      if (selected) this.select(selected);
    });
    effect(() => {
      const marketKey = this.marketKey(this.context.market());
      this.synchronization.workflows().find(
        (workflow) => workflow.workflow === 'current-market' && workflow.datasetKey === marketKey,
      );
      untracked(() => this.coverageRequests.next());
    });
    this.search();
    this.loadWatchlist();
  }

  search() {
    const query = this.query.trim();
    if (query === this.previousSearchQuery) return;
    this.previousSearchQuery = query;
    this.catalogOffset.set(0);
    this.enqueueSearch(query);
  }

  nextCatalogPage() {
    if (this.searchLoading() || !this.hasMoreItems()) return;
    this.catalogOffset.update((offset) => offset + CATALOG_PAGE_SIZE);
    this.enqueueSearch(this.query.trim());
  }

  previousCatalogPage() {
    if (this.searchLoading() || this.catalogOffset() === 0) return;
    this.catalogOffset.update((offset) => Math.max(0, offset - CATALOG_PAGE_SIZE));
    this.enqueueSearch(this.query.trim());
  }

  retrySearch() {
    this.enqueueSearch(this.query.trim());
  }

  private enqueueSearch(query: string) {
    const requestId = ++this.searchRequestId;
    this.searchLoading.set(true);
    this.searchError.set(null);
    this.searchRequests.next({ requestId, query, offset: this.catalogOffset() });
  }

  select(item: CatalogItem) {
    this.catalogLookupId++;
    this.catalogLookupError.set(null);
    const generation = ++this.selectionGeneration;
    const marketKey = this.marketKey(this.context.market());
    this.activeSelection = { itemId: item.id, generation, marketKey };
    this.selected.set(item);
    this.selectedMarket.set(null);
    this.marketError.set(null);
    this.resetListings();
    this.nextListingRequestOffset = LISTING_PAGE_SIZE;
    this.history.set([]);
    this.historyError.set(null);
    this.marketLoading.set(true);
    this.api.market(item.id).subscribe({
      next: (value) => {
        if (!this.isActiveSelection(item.id, generation, marketKey)) return;
        this.selectedMarket.set(value);
        this.marketLoading.set(false);
        if (value.listingRecordsSupported) {
          this.loadListings(item.id, 0, generation, marketKey);
        }
      },
      error: (error: unknown) => {
        if (!this.isActiveSelection(item.id, generation, marketKey)) return;
        this.marketLoading.set(false);
        if (!this.isMarketUnavailable(error)) {
          this.marketError.set('Could not load the market snapshot. Retry the request.');
        }
      },
    });
    this.requestHistory(item.id, generation, marketKey);
  }

  retrySelected() {
    const selected = this.selected();
    if (selected) this.select(selected);
  }

  retryHistory() {
    const selected = this.selected();
    const active = this.activeSelection;
    if (!selected || !active || selected.id !== active.itemId) return;
    this.requestHistory(selected.id, active.generation, active.marketKey);
  }

  private requestHistory(itemId: number, generation: number, marketKey: string) {
    const requestId = ++this.historyRequestSequence;
    this.historyLoading.set(true);
    this.historyError.set(null);
    this.historyWindowEnd.set(Date.now());
    this.api.history(itemId).subscribe({
      next: (value) => {
        if (!this.isCurrentHistoryRequest(itemId, generation, marketKey, requestId)) return;
        this.history.set(value);
        this.historyLoading.set(false);
        this.historyError.set(null);
      },
      error: (error: unknown) => {
        if (!this.isCurrentHistoryRequest(itemId, generation, marketKey, requestId)) return;
        this.historyLoading.set(false);
        this.historyError.set(
          error instanceof HttpErrorResponse && error.error?.title === 'TK_HISTORY_CACHE_FULL'
            ? 'The TK history cache is full; this item’s history could not be cached.'
            : 'Could not load seven-day market history. Retry the request.',
        );
      },
    });
  }

  selectById(itemId: number) {
    const item = this.items().find((candidate) => candidate.id === itemId);
    if (item) {
      this.select(item);
      return;
    }
    const requestId = ++this.catalogLookupId;
    const marketKey = this.marketKey(this.context.market());
    this.catalogLookupError.set(null);
    this.api
      .item(itemId)
      .pipe(
        catchError((error: unknown) => {
          const watchedItem = this.watched().find((candidate) => candidate.itemId === itemId);
          if (!(error instanceof HttpErrorResponse) || error.status !== 404 || !watchedItem?.name) {
            throw error;
          }
          return this.api.items(watchedItem.name).pipe(
            map((items) => {
              const match = items.find((candidate) => candidate.id === itemId);
              if (!match) throw error;
              return match;
            }),
          );
        }),
      )
      .subscribe({
        next: (match) => {
          if (
            requestId !== this.catalogLookupId ||
            marketKey !== this.marketKey(this.context.market())
          ) {
            return;
          }
          this.select(match);
        },
        error: () => {
          if (
            requestId === this.catalogLookupId &&
            marketKey === this.marketKey(this.context.market())
          ) {
            this.catalogLookupError.set(
              'Could not load the watched catalog item. Select it again to retry.',
            );
          }
        },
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
    const active = this.activeSelection;
    if (!active || !this.hasMoreListings() || this.failedListingOffsets.size > 0) return;
    const offset = this.nextListingRequestOffset;
    if (this.listingEndOffset != null && offset >= this.listingEndOffset) return;
    this.nextListingRequestOffset += LISTING_PAGE_SIZE;
    this.loadListings(active.itemId, offset, active.generation, active.marketKey);
  }

  retryListingLoad() {
    const active = this.activeSelection;
    const offset = [...this.failedListingOffsets].sort((left, right) => left - right)[0];
    if (!active || offset == null) return;
    this.loadListings(active.itemId, offset, active.generation, active.marketKey);
  }

  setHistorySeries(series: HistorySeries) {
    this.historySeries.set(series);
  }

  readonly attributionForProvider = sourceAttribution;

  sourceNames(provenance: string | null): DataSource[] {
    const normalized = (provenance ?? '').toLowerCase();
    if (normalized.includes('synthetic') || normalized.includes('ux review fixture')) return [];
    return (['foreverdb', 'blizzard', 'tk'] as DataSource[]).filter((source) =>
      normalized.includes(source),
    );
  }

  private loadListings(itemId: number, offset: number, generation: number, marketKey: string) {
    if (!this.isActiveSelection(itemId, generation, marketKey)) return;
    if (this.pendingListingOffsets.has(offset)) return;
    const requestId = ++this.listingRequestSequence;
    this.listingRequestIds.set(offset, requestId);
    this.pendingListingOffsets.add(offset);
    this.updateListingRequestState();
    this.api.marketListings(itemId, 100, offset).subscribe({
      next: (value) => {
        if (!this.isCurrentListingRequest(itemId, generation, marketKey, offset, requestId)) return;
        this.pendingListingOffsets.delete(offset);
        this.failedListingOffsets.delete(offset);
        if (this.listingEndOffset == null || offset < this.listingEndOffset) {
          this.listingPages.set(offset, value);
          if (value.length < LISTING_PAGE_SIZE) {
            this.listingEndOffset = Math.min(
              this.listingEndOffset ?? Number.POSITIVE_INFINITY,
              offset + value.length,
            );
            this.hasMoreListings.set(false);
          } else if (this.listingEndOffset == null) {
            this.hasMoreListings.set(true);
          }
          this.appendContiguousListingPages();
        }
        this.updateListingRequestState();
      },
      error: () => {
        if (!this.isCurrentListingRequest(itemId, generation, marketKey, offset, requestId)) return;
        this.pendingListingOffsets.delete(offset);
        this.failedListingOffsets.add(offset);
        this.updateListingRequestState();
      },
    });
  }

  private resetListings() {
    this.listings.set([]);
    this.listingLoading.set(false);
    this.listingError.set(null);
    this.hasMoreListings.set(false);
    this.listingRequestSequence++;
    this.listingRequestIds.clear();
    this.pendingListingOffsets.clear();
    this.failedListingOffsets.clear();
    this.listingPages.clear();
    this.nextListingAppendOffset = 0;
    this.listingEndOffset = null;
  }

  private appendContiguousListingPages() {
    while (this.listingPages.has(this.nextListingAppendOffset)) {
      const page = this.listingPages.get(this.nextListingAppendOffset)!;
      this.listingPages.delete(this.nextListingAppendOffset);
      this.listings.update((existing) => [...existing, ...page]);
      if (page.length < LISTING_PAGE_SIZE) {
        this.listingEndOffset = this.nextListingAppendOffset + page.length;
        this.nextListingAppendOffset = this.listingEndOffset;
        break;
      }
      this.nextListingAppendOffset += LISTING_PAGE_SIZE;
    }
  }

  private updateListingRequestState() {
    this.listingLoading.set(this.pendingListingOffsets.size > 0);
    const failedOffset = [...this.failedListingOffsets].sort((left, right) => left - right)[0];
    this.listingError.set(
      failedOffset == null
        ? null
        : `Could not load current auction listings at offset ${failedOffset}.`,
    );
    if (failedOffset != null || this.listingEndOffset != null) {
      this.hasMoreListings.set(false);
    }
  }

  private isActiveSelection(itemId: number, generation: number, marketKey: string) {
    return (
      this.activeSelection?.itemId === itemId &&
      this.activeSelection.generation === generation &&
      this.activeSelection.marketKey === marketKey &&
      this.marketKey(this.context.market()) === marketKey
    );
  }

  private isCurrentHistoryRequest(
    itemId: number,
    generation: number,
    marketKey: string,
    requestId: number,
  ) {
    return (
      requestId === this.historyRequestSequence &&
      this.isActiveSelection(itemId, generation, marketKey)
    );
  }

  private isMarketUnavailable(error: unknown) {
    return (
      error instanceof HttpErrorResponse &&
      error.status === 404 &&
      typeof error.error === 'object' &&
      error.error !== null &&
      'title' in error.error &&
      error.error.title === 'MARKET_UNAVAILABLE'
    );
  }

  private isCurrentListingRequest(
    itemId: number,
    generation: number,
    marketKey: string,
    offset: number,
    requestId: number,
  ) {
    return (
      this.isActiveSelection(itemId, generation, marketKey) &&
      this.listingRequestIds.get(offset) === requestId
    );
  }

  private marketKey(market: MarketScopeRequest) {
    return `${market.region}|${market.ruleset}|${market.faction}`;
  }

  chartX(timestamp: number) {
    const { start } = this.chartModel();
    return CHART_LEFT + ((timestamp - start) / HISTORY_WINDOW_MS) * (CHART_RIGHT - CHART_LEFT);
  }

  chartY(copper: number) {
    const { minimum, maximum } = this.chartModel();
    return CHART_BOTTOM - ((copper - minimum) / (maximum - minimum)) * (CHART_BOTTOM - CHART_TOP);
  }

  utcDate(timestamp: number) {
    return new Date(timestamp).toLocaleDateString('en-US', {
      month: 'short',
      day: 'numeric',
      timeZone: 'UTC',
    });
  }

  utcTimestamp(timestamp: string) {
    return new Date(timestamp).toISOString().replace('T', ' ').replace('Z', ' UTC');
  }

  money(copper: number | null) {
    if (copper == null) return 'Unknown';
    const amount = Math.round(Math.abs(copper));
    const sign = copper < 0 ? '−' : '';
    return `${sign}${Math.floor(amount / 10000)}g ${Math.floor((amount % 10000) / 100)}s ${amount % 100}c`;
  }
}

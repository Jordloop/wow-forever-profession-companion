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
import { formatCurrency, formatMissing } from '../../shared/formatting';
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
  supply: number | null;
  supplyComplete: boolean;
}

interface ChartSegment {
  series: 'minimum' | 'median';
  points: ChartPoint[];
}

interface WatchlistEntry {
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
}

const HISTORY_WINDOW_MS = 7 * 24 * 60 * 60 * 1000;
const SEARCH_DEBOUNCE_MS = 100;
const CATALOG_PAGE_SIZE = 50;
const LISTING_PAGE_SIZE = 100;
const HISTORY_GAP_MS = 90 * 60 * 1000;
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
        {{ currentCoverage.mappedItems }} / {{ currentCoverage.totalItems }} items mapped ·
        {{ currentCoverage.unresolvedItems }} unresolved
        @if (!currentCoverage.mappingComplete) {
          · Catalog mapping incomplete
        }
      </p>
    } @else if (coverageError()) {
      <p class="error" role="alert">Market mapping coverage could not be loaded.</p>
    }
    <div class="market-browser">
      <section class="panel catalog-panel">
        <h2>Item catalog</h2>
        <label class="catalog-search"
          >Search items…
          <input
            aria-label="Search item catalog"
            [(ngModel)]="query"
            (ngModelChange)="search()"
            placeholder="Copper"
          />
        </label>
        <div class="catalog-scroll">
          @if (searchLoading()) {
            <p class="muted" role="status">Searching item catalog…</p>
          } @else if (searchError()) {
            <p class="error" role="alert">{{ searchError() }}</p>
            <button type="button" (click)="retrySearch()">Retry search</button>
          } @else if (items().length === 0) {
            <p class="muted">No catalog items are currently available.</p>
          } @else {
            <table class="market-table catalog-table" aria-label="Item catalog">
              <thead>
                <tr>
                  <th scope="col">Item name</th>
                  <th scope="col">Vendor price</th>
                  <th scope="col"><span class="sr-only">Watchlist</span></th>
                </tr>
              </thead>
              <tbody>
                @for (item of items(); track item.id) {
                  <tr [class.selected-row]="selected()?.id === item.id">
                    <th scope="row">
                      <button class="row-select" type="button" (click)="select(item)">
                        {{ item.name }}
                      </button>
                    </th>
                    <td>{{ money(item.vendorSellCopper) }}</td>
                    <td>
                      <button
                        class="star-control"
                        type="button"
                        [disabled]="isWatchlistActionPending(item.id)"
                        [attr.aria-label]="watchlistLabel(item.id, item.name)"
                        [attr.aria-pressed]="isWatched(item.id)"
                        (click)="toggleWatch(item.id)"
                      >
                        {{ isWatched(item.id) ? '★' : '☆' }}
                      </button>
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          }
        </div>
        @if (items().length > 0 || catalogOffset() > 0) {
          <div class="catalog-pages" aria-label="Catalog pagination">
            <button
              type="button"
              aria-label="Previous catalog page"
              (click)="previousCatalogPage()"
              [disabled]="searchLoading() || catalogOffset() === 0"
            >
              ‹
            </button>
            <span aria-live="polite">Page {{ catalogOffset() / CATALOG_PAGE_SIZE + 1 }}</span>
            <button
              type="button"
              aria-label="Next catalog page"
              (click)="nextCatalogPage()"
              [disabled]="searchLoading() || !hasMoreItems()"
            >
              ›
            </button>
          </div>
        }
      </section>
      <section class="panel watchlist-panel">
        <h2>Watchlist</h2>
        @if (catalogLookupError()) {
          <p class="error" role="alert">{{ catalogLookupError() }}</p>
        }
        @if (watchlistActionError()) {
          <p class="error" role="alert">{{ watchlistActionError() }}</p>
        }
        <div class="watchlist-scroll">
          @if (watchlistLoading() && watched().length === 0) {
            <p class="muted" role="status">Loading watchlist…</p>
          } @else if (watchlistError()) {
            <p class="error" role="alert">{{ watchlistError() }}</p>
            <button type="button" aria-label="Retry watchlist" (click)="loadWatchlist()">
              Retry watchlist
            </button>
          } @else if (watched().length === 0) {
            <p class="muted">No watched items.</p>
          } @else {
            <table class="market-table watchlist-table" aria-label="Watchlist">
              <thead>
                <tr>
                  <th scope="col">Item</th>
                  <th scope="col">Lowest</th>
                  <th scope="col">Median</th>
                  <th scope="col"><span class="sr-only">Watchlist</span></th>
                </tr>
              </thead>
              <tbody>
                @for (item of watched(); track item.itemId) {
                  <tr [class.selected-row]="selected()?.id === item.itemId">
                    <th scope="row">
                      <button class="row-select" type="button" (click)="selectById(item.itemId)">
                        {{ item.name }}
                      </button>
                    </th>
                    <td>{{ money(item.minimumCopper) }}</td>
                    <td>{{ money(watchlistMedian(item)) }}</td>
                    <td>
                      <button
                        class="star-control"
                        type="button"
                        [disabled]="isWatchlistActionPending(item.itemId)"
                        [attr.aria-label]="watchlistLabel(item.itemId, item.name)"
                        aria-pressed="true"
                        (click)="toggleWatch(item.itemId)"
                      >
                        ★
                      </button>
                    </td>
                  </tr>
                }
              </tbody>
            </table>
          }
        </div>
      </section>
    </div>
    @if (selectedMarket(); as market) {
      <section class="panel">
        <h2>{{ market.name }}</h2>
        <app-source-attribution
          label="Catalog name source:"
          [sources]="attributionForProvider(market.sourceProvider)"
          [providerSources]="market.sources ?? []"
        />
        <p>Vendor sell: {{ money(market.vendorSellCopper) }}</p>
        @if (market.vendorSellCopper != null) {
          <app-source-attribution
            label="Vendor-sell source:"
            [sources]="attributionForProvider(market.vendorSellSourceProvider)"
            [providerSources]="market.vendorSellSources ?? []"
          />
        }
        <p>
          Lowest auction price: {{ money(market.minimumCopper) }} · Listing-record median:
          {{ money(market.medianCopper) }}
        </p>
        @if (market.quantityWeightedMedianCopper != null) {
          <p>Quantity-weighted median: {{ money(market.quantityWeightedMedianCopper) }}</p>
        }
        <p>
          Available supply:
          {{ market.supplyComplete && market.supply != null ? market.supply : '--' }} ·
          {{ market.listingRecordsSupported ? 'Auction listing records' : 'Auction listings' }}:
          {{ formatMissing(market.listingCount) }}
        </p>
        @if (market.maximumVerified && market.maximumCopper != null) {
          <p>Verified maximum unit price: {{ money(market.maximumCopper) }}</p>
        } @else if (market.medianMethod === 'TK_UNIT_WEIGHTED_MEDIAN') {
          <p>Maximum asking price: --</p>
        }
        <p class="muted">
          Observed {{ formatMissing(market.observedAt) }} · Retrieved
          {{ formatMissing(market.retrievedAt) }} · Source {{ formatMissing(market.provenance) }}
        </p>
        <p class="muted">Published {{ formatMissing(market.publishedAt) }}</p>
        <app-source-attribution [sources]="sourceNames(market.provenance)" />
        @if (market.medianMethod === 'TK_UNIT_WEIGHTED_MEDIAN') {
          <p class="muted">
            TK data is derived from Blizzard data; TK is not affiliated with or endorsed by
            Blizzard.
          </p>
        }
        <button
          type="button"
          [disabled]="isWatchlistActionPending(market.id)"
          [attr.aria-label]="watchlistLabel(market.id, market.name)"
          [attr.aria-pressed]="isWatched(market.id)"
          (click)="toggleWatch(market.id)"
        >
          {{ isWatched(market.id) ? 'Remove from watchlist' : 'Add to watchlist' }}
        </button>
      </section>
      @if (market.listingRecordsSupported) {
        <section class="panel">
          <h2>Current auction listings</h2>
          @for (listing of listings(); track listing.providerListingId ?? $index) {
            <div class="listing-row">
              <span>{{ money(listing.unitPriceCopper) }} per unit</span>
              <span>Quantity {{ formatMissing(listing.availableQuantity) }}</span>
              <span>{{ formatMissing(listing.timeLeft) }}</span>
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
        <p>Vendor sell: {{ money(selected()?.vendorSellCopper ?? null) }}</p>
        @if (selected()?.vendorSellCopper != null) {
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
          Times are UTC; lines connect observed prices only. Missing observations remain gaps.
        </p>
        <div class="series-controls" role="group" aria-label="History series">
          <button
            type="button"
            [attr.aria-pressed]="historySeries() === 'both'"
            (click)="setHistorySeries('both')"
          >
            Both
          </button>
          <button
            type="button"
            [attr.aria-pressed]="historySeries() === 'minimum'"
            (click)="setHistorySeries('minimum')"
          >
            Lowest price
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
              @for (segment of chartModel().segments; track segment.series + '-' + $index) {
                <path
                  [attr.data-series]="segment.series"
                  [attr.d]="chartPath(segment)"
                  fill="none"
                  [attr.stroke]="segment.series === 'minimum' ? '#6aa6d8' : '#26a884'"
                  stroke-width="2"
                />
              }
              @for (point of chartModel().points; track point.key) {
                <circle
                  [attr.cx]="chartX(point.timestamp)"
                  [attr.cy]="chartY(point.value)"
                  [attr.data-series]="point.series"
                  [attr.aria-label]="chartPointLabel(point)"
                  role="img"
                  tabindex="0"
                  class="chart-hit-target"
                  r="7"
                  fill="transparent"
                >
                  <title>{{ chartPointLabel(point) }}</title>
                </circle>
              }
            </svg>
          </div>
          <div class="chart-legend" aria-label="Chart series">
            @if (historySeries() !== 'median') {
              <span class="minimum-legend">● Lowest price</span>
            }
            @if (historySeries() !== 'minimum') {
              <span class="median-legend">● Median price</span>
            }
          </div>
          @if (chartModel().points.length === 0) {
            <p class="muted" role="status">
              No non-null values are available for the selected history series.
            </p>
          }
          <p class="muted">
            Blank time spans are unobserved, not zero. Historical maximum is -- unless a source
            provides a verified value.
          </p>
        }
      </section>
    }
  `,
  styles: [
    `
      .market-browser {
        display: grid;
        grid-template-columns: minmax(0, 2fr) minmax(250px, 1fr);
        gap: 8px;
      }
      .catalog-panel,
      .watchlist-panel {
        display: flex;
        flex-direction: column;
        height: min(54vh, 500px);
        min-height: 260px;
        min-width: 0;
        margin: 0;
        padding: 8px;
      }
      .catalog-search {
        margin: 0 0 6px;
        font-size: 12px;
      }
      .catalog-search input {
        display: block;
        width: 100%;
        margin-top: 3px;
      }
      .catalog-scroll,
      .watchlist-scroll {
        flex: 1;
        min-height: 0;
        overflow: auto;
        overscroll-behavior: contain;
      }
      .market-table {
        width: 100%;
        border-collapse: collapse;
        table-layout: fixed;
        font-size: 12px;
      }
      .market-table thead {
        background: var(--surface);
      }
      .market-table thead th {
        position: sticky;
        top: 0;
        z-index: 1;
        background: var(--surface);
      }
      .market-table th,
      .market-table td {
        padding: 3px 5px;
        border-bottom: 1px solid var(--border);
        text-align: left;
        vertical-align: middle;
      }
      .market-table tbody tr:hover,
      .market-table tbody tr:focus-within {
        background: var(--control);
      }
      .market-table tbody tr.selected-row {
        background: color-mix(in srgb, var(--accent) 12%, var(--surface));
      }
      .catalog-table th:nth-child(1) {
        width: 64%;
      }
      .catalog-table th:nth-child(2) {
        width: 27%;
      }
      .catalog-table th:nth-child(3) {
        width: 9%;
      }
      .watchlist-table th:nth-child(1) {
        width: 46%;
      }
      .watchlist-table th:nth-child(2),
      .watchlist-table th:nth-child(3) {
        width: 23%;
      }
      .watchlist-table th:nth-child(4) {
        width: 8%;
      }
      .row-select {
        width: 100%;
        min-height: 25px;
        padding: 2px 3px;
        border: 0;
        background: transparent;
        text-align: left;
        cursor: pointer;
      }
      .star-control {
        width: 26px;
        min-height: 25px;
        padding: 1px;
        border: 0;
        background: transparent;
        color: var(--muted);
        font-size: 16px;
        line-height: 1;
        cursor: pointer;
      }
      .star-control[aria-pressed='true'] {
        color: var(--accent);
      }
      .star-control:disabled {
        cursor: wait;
      }
      .sr-only {
        position: absolute;
        width: 1px;
        height: 1px;
        padding: 0;
        margin: -1px;
        overflow: hidden;
        clip: rect(0, 0, 0, 0);
        white-space: nowrap;
        border: 0;
      }
      .catalog-pages {
        display: flex;
        align-items: center;
        justify-content: space-between;
        gap: 6px;
        margin-top: 6px;
        font-size: 12px;
      }
      .catalog-pages button {
        min-width: 28px;
        padding: 2px 6px;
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
      .chart-legend {
        display: flex;
        justify-content: center;
        gap: 18px;
        font-size: 11px;
      }
      .minimum-legend {
        color: #6aa6d8;
      }
      .median-legend {
        color: #26a884;
      }
      .chart-hit-target {
        cursor: crosshair;
        outline: none;
      }
      @media (max-width: 800px) {
        .market-browser {
          grid-template-columns: minmax(0, 1fr);
        }
        .catalog-panel,
        .watchlist-panel {
          height: min(42vh, 360px);
        }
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
    const makePoint = (
      observation: ChartObservation,
      chartSeries: ChartPoint['series'],
      value: number,
      label: string,
    ): ChartPoint => ({
      key: `${observation.observedAt}:${chartSeries}`,
      observedAt: observation.observedAt,
      timestamp: observation.timestamp,
      series: chartSeries,
      label,
      value,
      supply: observation.supply,
      supplyComplete: observation.supplyComplete,
    });
    const points = observations.flatMap((point): ChartPoint[] => {
      const selected: ChartPoint[] = [];
      if (series !== 'median' && point.minimumCopper != null) {
        selected.push(makePoint(point, 'minimum', point.minimumCopper, 'Lowest price'));
      }
      const tkMedian = point.medianMethod === 'TK_UNIT_WEIGHTED_MEDIAN';
      const median = tkMedian ? point.quantityWeightedMedianCopper : point.medianCopper;
      if (series !== 'minimum' && median != null) {
        selected.push(
          makePoint(
            point,
            'median',
            median,
            tkMedian ? 'Provider quantity-weighted median' : 'Listing-record median',
          ),
        );
      }
      return selected;
    });
    const segments: ChartSegment[] = [];
    for (const chartSeries of ['minimum', 'median'] as const) {
      if (
        (chartSeries === 'minimum' && series === 'median') ||
        (chartSeries === 'median' && series === 'minimum')
      ) {
        continue;
      }
      let segment: ChartPoint[] = [];
      let previousTimestamp: number | null = null;
      const addSegment = () => {
        if (segment.length > 1) segments.push({ series: chartSeries, points: segment });
        segment = [];
      };
      for (const observation of observations) {
        const tkMedian = observation.medianMethod === 'TK_UNIT_WEIGHTED_MEDIAN';
        const value =
          chartSeries === 'minimum'
            ? observation.minimumCopper
            : tkMedian
              ? observation.quantityWeightedMedianCopper
              : observation.medianCopper;
        if (value == null) {
          addSegment();
          previousTimestamp = observation.timestamp;
          continue;
        }
        if (
          previousTimestamp !== null &&
          observation.timestamp - previousTimestamp > HISTORY_GAP_MS
        ) {
          addSegment();
        }
        const label =
          chartSeries === 'minimum'
            ? 'Lowest price'
            : tkMedian
              ? 'Provider quantity-weighted median'
              : 'Listing-record median';
        segment.push(makePoint(observation, chartSeries, value, label));
        previousTimestamp = observation.timestamp;
      }
      addSegment();
    }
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
    return { start, end, observations, points, segments, minimum, maximum, priceTicks, timeTicks };
  });
  readonly historySourceNames = computed(() => [
    ...new Set(this.history().flatMap((point) => this.sourceNames(point.provenance))),
  ]);
  readonly watched = signal<WatchlistEntry[]>([]);
  readonly watchlistLoading = signal(true);
  readonly watchlistError = signal<string | null>(null);
  readonly watchlistActionError = signal<string | null>(null);
  readonly pendingWatchlistItems = signal<ReadonlySet<number>>(new Set());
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
  private watchlistRequestId = 0;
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
        this.coverage.set(
          result.coverage?.marketKey === this.marketKey(this.context.market())
            ? result.coverage
            : null,
        );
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
      this.synchronization
        .workflows()
        .find(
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

  loadWatchlist(releaseItemId?: number) {
    const requestId = ++this.watchlistRequestId;
    this.watchlistLoading.set(true);
    this.watchlistError.set(null);
    this.api.watchlist().subscribe({
      next: (value) => {
        if (requestId === this.watchlistRequestId) {
          this.watched.set(value);
          this.watchlistLoading.set(false);
          this.watchlistError.set(null);
        }
        this.releaseWatchlistAction(releaseItemId);
      },
      error: () => {
        if (requestId === this.watchlistRequestId) {
          this.watchlistLoading.set(false);
          this.watchlistError.set('Could not load the watchlist. Retry to try again.');
        }
        this.releaseWatchlistAction(releaseItemId);
      },
    });
  }

  toggleWatch(itemId: number) {
    if (this.isWatchlistActionPending(itemId)) return;
    const pending = new Set(this.pendingWatchlistItems());
    pending.add(itemId);
    this.pendingWatchlistItems.set(pending);
    this.watchlistActionError.set(null);
    const operation = this.isWatched(itemId)
      ? this.api.removeWatchlist(itemId)
      : this.api.addWatchlist(itemId);
    operation.subscribe({
      next: () => this.loadWatchlist(itemId),
      error: () => {
        this.releaseWatchlistAction(itemId);
        this.watchlistActionError.set('The watchlist could not be updated. Try again.');
      },
    });
  }

  isWatched(itemId: number): boolean {
    return this.watched().some((item) => item.itemId === itemId);
  }

  isWatchlistActionPending(itemId: number): boolean {
    return this.pendingWatchlistItems().has(itemId);
  }

  watchlistLabel(itemId: number, name: string): string {
    return `${this.isWatched(itemId) ? 'Remove' : 'Add'} ${name} ${
      this.isWatched(itemId) ? 'from' : 'to'
    } watchlist`;
  }

  watchlistMedian(item: WatchlistEntry): number | null {
    return item.quantityWeightedMedianCopper ?? item.medianCopper;
  }

  private releaseWatchlistAction(itemId?: number): void {
    if (itemId === undefined) return;
    const pending = new Set(this.pendingWatchlistItems());
    pending.delete(itemId);
    this.pendingWatchlistItems.set(pending);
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

  chartPath(segment: ChartSegment): string {
    return segment.points
      .map(
        (point, index) =>
          `${index === 0 ? 'M' : 'L'} ${this.chartX(point.timestamp)} ${this.chartY(point.value)}`,
      )
      .join(' ');
  }

  chartPointLabel(point: ChartPoint): string {
    const supply = point.supplyComplete && point.supply != null ? String(point.supply) : '--';
    return `${point.observedAt} · ${point.label}: ${this.money(point.value)} · Available supply: ${supply}`;
  }

  utcDate(timestamp: number) {
    return new Date(timestamp).toLocaleDateString('en-US', {
      month: 'short',
      day: 'numeric',
      timeZone: 'UTC',
    });
  }

  readonly formatMissing = formatMissing;

  money(copper: number | null): string {
    return formatCurrency(copper);
  }
}

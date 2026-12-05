import { Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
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
import {
  formatCount,
  formatCurrency,
  formatDateTime,
  formatLocalDate,
  formatMissing,
  formatRelativeTime,
} from '../../shared/formatting';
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

interface ChartSegment {
  series: 'minimum' | 'median';
  points: ChartPoint[];
}

interface ChartHoverPosition {
  left: number;
  top: number;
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
const SUPPLY_CHART_TOP = 12;
const SUPPLY_CHART_BOTTOM = 54;
const SUPPLY_CHART_LABEL_Y = 82;
const CHART_TOOLTIP_WIDTH = 248;
const CHART_TOOLTIP_HEIGHT = 148;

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
    @if (selected(); as item) {
      @let market = selectedMarket();
      <section class="panel selected-item-summary" aria-label="Selected item summary">
        <header class="summary-header">
          <div class="summary-title">
            <h2>{{ item.name }}</h2>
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
          </div>
          <div class="summary-freshness">
            <span>Updated</span>
            @if (market) {
              <time [attr.datetime]="market.observedAt" [title]="market.observedAt">
                {{ relativeTime(market.observedAt) }}
              </time>
            } @else {
              <span>--</span>
            }
          </div>
        </header>

        <div class="summary-stats" role="group" aria-label="Market statistics">
          <div class="summary-stat">
            <span class="summary-stat-label">Lowest price</span>
            <strong class="summary-stat-value">{{ money(market?.minimumCopper ?? null) }}</strong>
          </div>
          <div class="summary-stat">
            <span class="summary-stat-label">Median price</span>
            <strong class="summary-stat-value">
              {{ money(market?.quantityWeightedMedianCopper ?? null) }}
            </strong>
            <small class="summary-stat-help">
              Quantity-weighted median; each available unit contributes to its weight.
            </small>
          </div>
          <div class="summary-stat">
            <span class="summary-stat-label">Available units</span>
            <strong class="summary-stat-value">
              {{ count(market?.supplyComplete && market.supply != null ? market.supply : null) }}
            </strong>
          </div>
          <div class="summary-stat">
            <span class="summary-stat-label">Auction listings</span>
            <strong class="summary-stat-value">{{ count(market?.listingCount) }}</strong>
          </div>
          <div class="summary-stat">
            <span class="summary-stat-label">Vendor sell</span>
            <strong class="summary-stat-value">{{ money(item.vendorSellCopper) }}</strong>
          </div>
        </div>

        @if (marketLoading()) {
          <p class="summary-state" role="status">Loading market snapshot…</p>
        } @else if (marketError()) {
          <p class="summary-state error" role="alert">
            {{ marketError() }}
            <button type="button" (click)="retrySelected()">Retry snapshot</button>
          </p>
        } @else if (!market) {
          <p class="summary-state muted">No market snapshot is available for this item.</p>
        }

        <footer class="summary-footer">
          <div class="summary-context">
            <div class="snapshot-time">
              Market snapshot:
              <time [attr.datetime]="market?.observedAt" [title]="market?.observedAt">
                {{ dateTime(market?.observedAt) }}
              </time>
            </div>
          </div>
          <details
            class="data-details"
            [class.above]="dataDetailsAbove()"
            #dataDetails
            (toggle)="positionDataDetails(dataDetails)"
          >
            <summary>Data details</summary>
            <div class="data-details-popover">
              <dl class="data-details-grid">
                <dt>Observation</dt>
                <dd>
                  <time [attr.datetime]="market?.observedAt" [title]="market?.observedAt">
                    {{ dateTime(market?.observedAt) }}
                  </time>
                </dd>
                <dt>Retrieved</dt>
                <dd>
                  <time [attr.datetime]="market?.retrievedAt" [title]="market?.retrievedAt">
                    {{ dateTime(market?.retrievedAt) }}
                  </time>
                </dd>
                <dt>Published</dt>
                <dd>
                  <time [attr.datetime]="market?.publishedAt" [title]="market?.publishedAt">
                    {{ dateTime(market?.publishedAt) }}
                  </time>
                </dd>
                <dt>Catalog provenance</dt>
                <dd>
                  {{ formatMissing(item.sourceProvider) }} ·
                  {{ formatMissing(item.verificationStatus) }}
                </dd>
                <dt>Catalog observed</dt>
                <dd>
                  <time [attr.datetime]="item.sourceObservedAt" [title]="item.sourceObservedAt">
                    {{ dateTime(item.sourceObservedAt) }}
                  </time>
                </dd>
                <dt>Catalog retrieved</dt>
                <dd>
                  <time [attr.datetime]="item.retrievedAt" [title]="item.retrievedAt">
                    {{ dateTime(item.retrievedAt) }}
                  </time>
                </dd>
                <dt>Vendor-sell source</dt>
                <dd>
                  {{ formatMissing(item.vendorSellSourceProvider) }}
                </dd>
                <dt>Vendor observed</dt>
                <dd>
                  <time
                    [attr.datetime]="item.vendorSellSourceObservedAt"
                    [title]="item.vendorSellSourceObservedAt"
                  >
                    {{ dateTime(item.vendorSellSourceObservedAt) }}
                  </time>
                </dd>
                <dt>Vendor retrieved</dt>
                <dd>
                  <time
                    [attr.datetime]="item.vendorSellRetrievedAt"
                    [title]="item.vendorSellRetrievedAt"
                  >
                    {{ dateTime(item.vendorSellRetrievedAt) }}
                  </time>
                </dd>
                <dt>Market provenance</dt>
                <dd>{{ formatMissing(market?.provenance) }}</dd>
              </dl>
              <app-source-attribution
                label="Catalog:"
                [sources]="attributionForProvider(item.sourceProvider)"
                [providerSources]="item.sources ?? []"
              />
              @if (item.vendorSellCopper != null) {
                <app-source-attribution
                  label="Vendor sell:"
                  [sources]="attributionForProvider(item.vendorSellSourceProvider)"
                  [providerSources]="item.vendorSellSources ?? []"
                />
              }
              @if (market) {
                <app-source-attribution
                  label="Market:"
                  [sources]="sourceNames(market.provenance)"
                />
              }
              @if (market?.medianMethod === 'TK_UNIT_WEIGHTED_MEDIAN') {
                <p class="muted">
                  TK data is derived from Blizzard data; TK is not affiliated with or endorsed by
                  Blizzard.
                </p>
              }
            </div>
          </details>
        </footer>
      </section>
    }
    @if (selected()) {
      <section class="panel">
        <h2>Seven-day minimum and median history</h2>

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
        @if (historyLoading()) {
          <p class="muted" role="status">Loading seven-day market history…</p>
        } @else if (historyError()) {
          <p class="error" role="alert">{{ historyError() }}</p>
          <button type="button" (click)="retryHistory()">Retry history</button>
        } @else if (history().length === 0) {
          <p class="muted">No market history is available in the last seven days.</p>
        } @else {
          <div
            class="history-chart-container"
            #chartContainer
            (pointermove)="onChartPointerMove($event, priceChart, chartContainer)"
            (pointerleave)="onChartPointerLeave()"
          >
            <svg
              #priceChart
              viewBox="0 0 720 210"
              role="img"
              aria-label="Seven-day market history: lowest and median prices with a local-time axis"
              class="history-chart price-history-chart"
            >
              @for (tick of chartModel().priceTicks; track tick.value) {
                <line
                  [attr.x1]="CHART_LEFT"
                  [attr.x2]="CHART_RIGHT"
                  [attr.y1]="chartY(tick.value)"
                  [attr.y2]="chartY(tick.value)"
                  stroke="var(--border)"
                  stroke-opacity="0.5"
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
                  stroke-opacity="0.35"
                />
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
                  (focus)="onChartObservationFocus(point.observedAt, $event, chartContainer)"
                  (blur)="onChartObservationBlur(point.observedAt)"
                  r="7"
                  fill="transparent"
                />
              }
              @if (hoveredObservation(); as observation) {
                <line
                  class="chart-crosshair"
                  [attr.x1]="chartX(observation.timestamp)"
                  [attr.x2]="chartX(observation.timestamp)"
                  [attr.y1]="CHART_TOP"
                  [attr.y2]="CHART_BOTTOM"
                  stroke="var(--muted)"
                  stroke-dasharray="3 4"
                  stroke-width="1"
                  pointer-events="none"
                />
                @if (historySeries() !== 'median' && observation.minimumCopper != null) {
                  <circle
                    class="chart-observation-marker minimum-marker"
                    [attr.cx]="chartX(observation.timestamp)"
                    [attr.cy]="chartY(observation.minimumCopper)"
                    r="3.5"
                    fill="#6aa6d8"
                    pointer-events="none"
                  />
                }
                @if (historySeries() !== 'minimum' && chartMedianSeriesValue(observation) != null) {
                  <circle
                    class="chart-observation-marker median-marker"
                    [attr.cx]="chartX(observation.timestamp)"
                    [attr.cy]="chartY(chartMedianSeriesValue(observation)!)"
                    r="3.5"
                    fill="#26a884"
                    pointer-events="none"
                  />
                }
              }
            </svg>
            <svg
              viewBox="0 0 720 90"
              role="img"
              aria-label="Available units per historical snapshot, not sales volume"
              class="history-chart supply-history-chart"
            >
              <text x="62" y="12" text-anchor="end" class="axis-label">
                {{ formatMissing(chartModel().supplyMaximum) }}
              </text>
              <text x="62" [attr.y]="SUPPLY_CHART_BOTTOM + 3" text-anchor="end" class="axis-label">
                0
              </text>
              <line
                [attr.x1]="CHART_LEFT"
                [attr.x2]="CHART_RIGHT"
                [attr.y1]="SUPPLY_CHART_TOP"
                [attr.y2]="SUPPLY_CHART_TOP"
                stroke="var(--border)"
                stroke-opacity="0.5"
              />
              <line
                [attr.x1]="CHART_LEFT"
                [attr.x2]="CHART_RIGHT"
                [attr.y1]="SUPPLY_CHART_BOTTOM"
                [attr.y2]="SUPPLY_CHART_BOTTOM"
                stroke="var(--border)"
                stroke-opacity="0.5"
              />
              @for (tick of chartModel().timeTicks; track tick.timestamp) {
                <line
                  [attr.x1]="chartX(tick.timestamp)"
                  [attr.x2]="chartX(tick.timestamp)"
                  [attr.y1]="SUPPLY_CHART_TOP"
                  [attr.y2]="SUPPLY_CHART_BOTTOM"
                  stroke="var(--border)"
                  stroke-opacity="0.35"
                />
                <text
                  [attr.x]="chartX(tick.timestamp)"
                  [attr.y]="SUPPLY_CHART_LABEL_Y"
                  text-anchor="middle"
                  class="axis-label"
                >
                  {{ localDate(tick.timestamp) }}
                </text>
              }
              @for (observation of chartModel().observations; track observation.observedAt) {
                @if (hasSupply(observation)) {
                  <rect
                    [attr.x]="chartX(observation.timestamp) - supplyBarWidth() / 2"
                    [attr.y]="supplyY(observation.supply!)"
                    [attr.width]="supplyBarWidth()"
                    [attr.height]="supplyBarHeight(observation)"
                    [attr.data-observed-at]="observation.observedAt"
                    [attr.data-supply]="observation.supply"
                    [attr.aria-label]="supplyObservationLabel(observation)"
                    role="img"
                    tabindex="0"
                    class="supply-bar"
                    (focus)="
                      onChartObservationFocus(observation.observedAt, $event, chartContainer)
                    "
                    (blur)="onChartObservationBlur(observation.observedAt)"
                    fill="#8da0b3"
                    fill-opacity="0.65"
                  />
                }
              }
              @if (hoveredObservation(); as observation) {
                <line
                  class="chart-crosshair"
                  [attr.x1]="chartX(observation.timestamp)"
                  [attr.x2]="chartX(observation.timestamp)"
                  [attr.y1]="SUPPLY_CHART_TOP"
                  [attr.y2]="SUPPLY_CHART_BOTTOM"
                  stroke="var(--muted)"
                  stroke-dasharray="3 4"
                  stroke-width="1"
                  pointer-events="none"
                />
              }
            </svg>
            @if (hoveredObservation(); as observation) {
              @if (hoverPosition(); as position) {
                <div
                  class="chart-tooltip"
                  role="status"
                  aria-live="polite"
                  [style.left.px]="position.left"
                  [style.top.px]="position.top"
                >
                  <strong>
                    <time
                      [attr.datetime]="observation.observedAt"
                      [title]="'Exact timestamp: ' + observation.observedAt"
                    >
                      {{ dateTime(observation.observedAt) }}
                    </time>
                  </strong>
                  <div>
                    <span>Lowest asking price</span><b>{{ money(observation.minimumCopper) }}</b>
                  </div>
                  <div>
                    <span>Quantity-weighted median</span>
                    <b>{{ money(observation.quantityWeightedMedianCopper) }}</b>
                  </div>
                  <div>
                    <span>Available units</span>
                    <b>{{ formatSupply(observation) }}</b>
                  </div>
                  <div>
                    <span>Auction listings</span
                    ><b>{{ formatMissing(observation.listingCount) }}</b>
                  </div>
                </div>
              }
            }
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
        }
      </section>
      @if (selectedMarket()?.listingRecordsSupported) {
        <section class="panel">
          <h2>Current auction listings</h2>
          @for (listing of listings(); track listing.providerListingId ?? $index) {
            <div class="listing-row">
              <span>{{ money(listing.unitPriceCopper) }} per unit</span>
              <span>Quantity {{ count(listing.availableQuantity) }}</span>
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
        position: relative;
        max-width: 100%;
        overflow-x: auto;
      }
      .supply-history-chart {
        margin-top: -1px;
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
      .chart-hit-target:focus-visible,
      .supply-bar:focus-visible {
        stroke: var(--accent);
        stroke-width: 2;
        fill: color-mix(in srgb, var(--accent) 25%, transparent);
      }
      .supply-bar {
        cursor: crosshair;
      }
      .chart-tooltip {
        position: absolute;
        z-index: 2;
        box-sizing: border-box;
        width: ${CHART_TOOLTIP_WIDTH}px;
        max-width: calc(100% - 16px);
        padding: 8px;
        border: 1px solid var(--border);
        border-radius: 5px;
        background: var(--surface);
        box-shadow: 0 2px 8px rgb(0 0 0 / 28%);
        color: var(--foreground);
        font-size: 11px;
        pointer-events: none;
      }
      .chart-tooltip strong {
        display: block;
        margin-bottom: 5px;
      }
      .chart-tooltip div {
        display: flex;
        justify-content: space-between;
        gap: 12px;
      }
      .chart-tooltip span {
        color: var(--muted);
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
  readonly SUPPLY_CHART_TOP = SUPPLY_CHART_TOP;
  readonly SUPPLY_CHART_BOTTOM = SUPPLY_CHART_BOTTOM;
  readonly SUPPLY_CHART_LABEL_Y = SUPPLY_CHART_LABEL_Y;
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
  readonly dataDetailsAbove = signal(false);
  readonly historyWindowEnd = signal(Date.now());
  readonly hoveredObservation = signal<ChartObservation | null>(null);
  readonly hoverPosition = signal<ChartHoverPosition | null>(null);
  readonly dateTime = formatDateTime;
  readonly relativeTime = formatRelativeTime;
  readonly localDate = formatLocalDate;
  private focusedObservation: ChartObservation | null = null;
  private focusedPosition: ChartHoverPosition | null = null;
  private hoverSource: 'pointer' | 'keyboard' | null = null;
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
    const availableSupply = observations
      .filter((point) => point.supplyComplete && point.supply != null)
      .map((point) => point.supply!);
    const supplyMaximum = availableSupply.length ? Math.max(...availableSupply) : null;
    const supplyScaleMaximum = Math.max(supplyMaximum ?? 0, 1);
    return {
      start,
      end,
      observations,
      points,
      segments,
      minimum,
      maximum,
      priceTicks,
      timeTicks,
      supplyMaximum,
      supplyScaleMaximum,
    };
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
    const itemId = inject(ActivatedRoute).snapshot.queryParamMap.get('itemId');
    if (itemId && /^[1-9]\d*$/.test(itemId) && Number.isSafeInteger(Number(itemId))) {
      this.selectById(Number(itemId));
    }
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
    this.clearChartHover();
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

  supplyY(supply: number) {
    const height =
      (supply / this.chartModel().supplyScaleMaximum) * (SUPPLY_CHART_BOTTOM - SUPPLY_CHART_TOP);
    return SUPPLY_CHART_BOTTOM - Math.max(height, 1);
  }

  supplyBarHeight(observation: ChartObservation) {
    if (observation.supply == null) return 0;
    const height =
      (observation.supply / this.chartModel().supplyScaleMaximum) *
      (SUPPLY_CHART_BOTTOM - SUPPLY_CHART_TOP);
    return Math.max(height, 1);
  }

  supplyBarWidth() {
    const observationCount = this.chartModel().observations.length;
    if (observationCount < 2) return 6;
    return Math.min(8, Math.max(2, ((CHART_RIGHT - CHART_LEFT) / observationCount) * 0.75));
  }

  hasSupply(observation: ChartObservation) {
    return observation.supplyComplete && observation.supply != null;
  }

  formatSupply(observation: ChartObservation) {
    return formatMissing(this.hasSupply(observation) ? observation.supply : null);
  }

  chartMedianSeriesValue(observation: ChartObservation): number | null {
    return observation.medianMethod === 'TK_UNIT_WEIGHTED_MEDIAN'
      ? observation.quantityWeightedMedianCopper
      : observation.medianCopper;
  }

  onChartPointerMove(event: PointerEvent, priceChart: Element, container: HTMLDivElement) {
    const observations = this.chartModel().observations;
    const bounds = priceChart.getBoundingClientRect();
    if (observations.length === 0 || bounds.width === 0) return;

    const viewBoxX = ((event.clientX - bounds.left) / bounds.width) * 720;
    const { start } = this.chartModel();
    const timePosition = Math.min(
      1,
      Math.max(0, (viewBoxX - CHART_LEFT) / (CHART_RIGHT - CHART_LEFT)),
    );
    const timestamp = start + timePosition * HISTORY_WINDOW_MS;
    const observation = observations.reduce((nearest, candidate) =>
      Math.abs(candidate.timestamp - timestamp) < Math.abs(nearest.timestamp - timestamp)
        ? candidate
        : nearest,
    );
    if (
      this.hoverSource === 'pointer' &&
      this.hoveredObservation()?.observedAt === observation.observedAt
    ) {
      return;
    }

    const anchor = this.chartObservationAnchor(
      observation,
      priceChart,
      container,
      event.clientX,
      event.clientY,
    );
    this.showChartObservation(observation, anchor.x, anchor.y, container, 'pointer');
  }

  onChartPointerLeave() {
    if (this.focusedObservation && this.focusedPosition) {
      this.hoveredObservation.set(this.focusedObservation);
      this.hoverPosition.set(this.focusedPosition);
      this.hoverSource = 'keyboard';
      return;
    }
    this.clearChartHover();
  }

  onChartObservationFocus(observedAt: string, event: FocusEvent, container: HTMLDivElement) {
    const observation = this.chartModel().observations.find(
      (candidate) => candidate.observedAt === observedAt,
    );
    if (!observation) return;

    const bounds = (event.currentTarget as SVGGraphicsElement).getBoundingClientRect();
    this.focusedObservation = observation;
    this.focusedPosition = this.chartTooltipPosition(
      container,
      bounds.left + bounds.width / 2,
      bounds.top + bounds.height / 2,
    );
    this.hoveredObservation.set(observation);
    this.hoverPosition.set(this.focusedPosition);
    this.hoverSource = 'keyboard';
  }

  onChartObservationBlur(observedAt: string) {
    if (this.focusedObservation?.observedAt !== observedAt) return;
    this.focusedObservation = null;
    this.focusedPosition = null;
    if (this.hoverSource === 'keyboard') this.clearChartHover();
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
    const observation = this.chartModel().observations.find(
      (candidate) => candidate.observedAt === point.observedAt,
    );
    return `${point.label} at ${formatDateTime(point.observedAt)}; exact UTC timestamp ${point.observedAt}; ${this.money(point.value)}; available units ${observation ? this.formatSupply(observation) : '--'}.`;
  }

  supplyObservationLabel(observation: ChartObservation) {
    return `Available units ${this.formatSupply(observation)} at ${formatDateTime(observation.observedAt)}; exact UTC timestamp ${observation.observedAt}.`;
  }

  readonly formatMissing = formatMissing;

  count(value: number | null | undefined): string {
    return formatCount(value);
  }

  positionDataDetails(details: HTMLDetailsElement): void {
    if (!details.open) {
      this.dataDetailsAbove.set(false);
      return;
    }

    const popover = details.querySelector<HTMLElement>('.data-details-popover');
    if (!popover) return;

    const bounds = details.getBoundingClientRect();
    const spaceBelow = window.innerHeight - bounds.bottom - 8;
    const spaceAbove = bounds.top - 8;
    this.dataDetailsAbove.set(spaceBelow < popover.offsetHeight && spaceAbove > spaceBelow);
  }

  money(copper: number | null): string {
    return formatCurrency(copper);
  }

  private showChartObservation(
    observation: ChartObservation,
    clientX: number,
    clientY: number,
    container: HTMLDivElement,
    source: 'pointer' | 'keyboard',
  ) {
    const position = this.chartTooltipPosition(container, clientX, clientY);
    this.hoveredObservation.set(observation);
    this.hoverPosition.set(position);
    this.hoverSource = source;
    if (source === 'keyboard') this.focusedPosition = position;
  }

  private chartTooltipPosition(
    container: HTMLDivElement,
    clientX: number,
    clientY: number,
  ): ChartHoverPosition {
    const bounds = container.getBoundingClientRect();
    const width = container.clientWidth;
    const height = container.clientHeight;
    if (width <= 0 || height <= 0) return { left: 8, top: 8 };

    const tooltipWidth = Math.min(CHART_TOOLTIP_WIDTH, width - 16);
    const tooltipHeight = Math.min(CHART_TOOLTIP_HEIGHT, height - 16);
    const pointerX = clientX - bounds.left;
    const pointerY = clientY - bounds.top;
    const rightPosition = pointerX + 12;
    const leftPosition = pointerX - tooltipWidth - 12;
    const preferredLeft = rightPosition + tooltipWidth + 8 <= width ? rightPosition : leftPosition;
    const visibleLeft = Math.min(Math.max(preferredLeft, 8), Math.max(8, width - tooltipWidth - 8));
    const belowPosition = pointerY + tooltipHeight + 12;
    const preferredTop =
      belowPosition <= height - 8 ? pointerY + 12 : pointerY - tooltipHeight - 12;
    const visibleTop = Math.min(Math.max(preferredTop, 8), Math.max(8, height - tooltipHeight - 8));
    return { left: container.scrollLeft + visibleLeft, top: visibleTop };
  }

  private chartObservationAnchor(
    observation: ChartObservation,
    priceChart: Element,
    container: HTMLDivElement,
    fallbackX: number,
    fallbackY: number,
  ) {
    const priceBounds = priceChart.getBoundingClientRect();
    const x = priceBounds.left + (this.chartX(observation.timestamp) / 720) * priceBounds.width;
    const priceValue = observation.minimumCopper ?? this.chartMedianSeriesValue(observation);
    if (priceValue != null) {
      return {
        x,
        y: priceBounds.top + (this.chartY(priceValue) / 210) * priceBounds.height,
      };
    }

    const supplyChart = container.querySelector('.supply-history-chart');
    const supply = observation.supply;
    if (supplyChart && supply != null && this.hasSupply(observation)) {
      const supplyBounds = supplyChart.getBoundingClientRect();
      return {
        x,
        y: supplyBounds.top + (this.supplyY(supply) / 90) * supplyBounds.height,
      };
    }
    return { x: fallbackX, y: fallbackY };
  }

  private clearChartHover() {
    this.hoveredObservation.set(null);
    this.hoverPosition.set(null);
    this.hoverSource = null;
    this.focusedObservation = null;
    this.focusedPosition = null;
  }
}

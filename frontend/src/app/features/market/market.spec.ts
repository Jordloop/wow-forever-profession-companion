import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { Subject, of, throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  ApiService,
  CatalogItem,
  MarketHistoryObservation,
  MarketItem,
  MarketListing,
} from '../../core/api.service';
import { ApplicationContext } from '../../core/application-context';
import { SynchronizationCoordinator } from '../../core/synchronization-coordinator';
import { signal } from '@angular/core';
import { MarketPage } from './market';

const catalogItem: CatalogItem = {
  id: 2770,
  name: 'Copper Ore',
  vendorSellCopper: null,
  retrievedAt: null,
  verificationStatus: 'VERIFIED',
};

const listing: MarketListing = {
  providerListingId: 'listing-1',
  unitPriceCopper: 125,
  availableQuantity: null,
  timeLeft: null,
  provider: 'foreverdb',
  provenance: 'foreverdb',
  observedAt: '2026-01-01T10:00:00Z',
  retrievedAt: '2026-01-01T10:01:00Z',
  publishedAt: '2026-01-01T10:02:00Z',
};

let fixture: ComponentFixture<MarketPage> | undefined;

describe('MarketPage', () => {
  let api: {
    items: ReturnType<typeof vi.fn>;
    item: ReturnType<typeof vi.fn>;
    market: ReturnType<typeof vi.fn>;
    marketCoverage: ReturnType<typeof vi.fn>;
    marketListings: ReturnType<typeof vi.fn>;
    history: ReturnType<typeof vi.fn>;
    watchlist: ReturnType<typeof vi.fn>;
    addWatchlist: ReturnType<typeof vi.fn>;
    removeWatchlist: ReturnType<typeof vi.fn>;
  };

  beforeEach(async () => {
    api = {
      items: vi.fn(() => of([catalogItem])),
      item: vi.fn(() => of(catalogItem)),
      market: vi.fn(() => of(marketItem({ listingRecordsSupported: false }))),
      marketCoverage: vi.fn(() => of(null)),
      marketListings: vi.fn(() => of([])),
      history: vi.fn(() => of([])),
      watchlist: vi.fn(() => of([])),
      addWatchlist: vi.fn(() => of({ itemId: catalogItem.id, watched: true })),
      removeWatchlist: vi.fn(() => of(undefined)),
    };
    await TestBed.configureTestingModule({
      imports: [MarketPage],
      providers: [
        { provide: ApiService, useValue: api },
        { provide: SynchronizationCoordinator, useValue: { workflows: signal([]) } },
        provideRouter([]),
      ],
    }).compileComponents();
  });

  afterEach(() => {
    fixture?.destroy();
    fixture = undefined;
    vi.restoreAllMocks();
  });

  it('selects a canonical item requested by another workspace', () => {
    TestBed.overrideProvider(ActivatedRoute, {
      useValue: { snapshot: { queryParamMap: convertToParamMap({ itemId: '2770' }) } },
    });
    fixture = TestBed.createComponent(MarketPage);
    fixture.detectChanges();
    expect(api.item).toHaveBeenCalledWith(2770);
    expect(fixture.componentInstance.selected()?.id).toBe(2770);
  });

  it('shows complete retrieval and explicitly incomplete mapping coverage', async () => {
    api.marketCoverage.mockReturnValue(
      of({
        marketKey: 'US|Normal|Alliance',
        sourceComplete: true,
        mappingComplete: false,
        totalItems: 10,
        mappedItems: 7,
        unresolvedItems: 3,
        executionId: 'execution',
        observedAt: '2026-01-01T10:00:00Z',
      }),
    );
    fixture = TestBed.createComponent(MarketPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('7 / 10');
    expect(fixture.nativeElement.textContent).toContain('3 unresolved');
    expect(fixture.nativeElement.textContent).toContain('Catalog mapping incomplete');
  });

  it('reports coverage loading errors', async () => {
    api.marketCoverage.mockReturnValue(throwError(() => new Error('unavailable')));
    fixture = TestBed.createComponent(MarketPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain(
      'Market mapping coverage could not be loaded',
    );
  });

  it('updates watchlist stars without changing the selected item and reports watchlist errors', async () => {
    let entries: Array<{ itemId: number; [key: string]: unknown }> = [];
    api.watchlist.mockImplementation(() => of([...entries]));
    api.addWatchlist.mockImplementation((itemId: number) => {
      entries = [
        {
          itemId,
          name: 'Copper Ore',
          minimumCopper: null,
          medianCopper: null,
          quantityWeightedMedianCopper: null,
          supply: null,
          supplyComplete: false,
          listingCount: null,
          maximumCopper: null,
          maximumVerified: false,
          listingRecordsSupported: false,
          observedAt: null,
          retrievedAt: null,
          publishedAt: null,
          provenance: null,
        },
      ];
      return of({ itemId, watched: true });
    });
    api.removeWatchlist.mockImplementation((itemId: number) => {
      entries = entries.filter((item) => item.itemId !== itemId);
      return of(undefined);
    });
    fixture = await mount();

    (
      fixture.nativeElement.querySelector(
        'button[aria-label="Add Copper Ore to watchlist"]',
      ) as HTMLButtonElement
    ).click();
    await settle();
    expect(fixture.componentInstance.selected()).toBeNull();
    expect(fixture.nativeElement.querySelector('.watchlist-table')).not.toBeNull();
    expect(
      fixture.nativeElement
        .querySelector('.watchlist-table .star-control')
        .getAttribute('aria-pressed'),
    ).toBe('true');

    (
      fixture.nativeElement.querySelector('.catalog-table .row-select') as HTMLButtonElement
    ).click();
    await settle();
    const selectedId = fixture.componentInstance.selected()?.id;
    (
      fixture.nativeElement.querySelector(
        'button[aria-label="Remove Copper Ore from watchlist"]',
      ) as HTMLButtonElement
    ).click();
    await settle();
    expect(fixture.componentInstance.selected()?.id).toBe(selectedId);
    expect(fixture.nativeElement.querySelector('.watchlist-table')).toBeNull();
    expect(api.addWatchlist).toHaveBeenCalledWith(catalogItem.id);
    expect(api.removeWatchlist).toHaveBeenCalledWith(catalogItem.id);
  });

  it('shows and retries a watchlist loading error', async () => {
    api.watchlist
      .mockReturnValueOnce(throwError(() => new Error('unavailable')))
      .mockReturnValueOnce(of([]));
    fixture = await mount();
    expect(fixture.nativeElement.textContent).toContain('Could not load the watchlist');
    (
      fixture.nativeElement.querySelector(
        'button[aria-label="Retry watchlist"]',
      ) as HTMLButtonElement
    ).click();
    await settle();
    expect(fixture.nativeElement.textContent).toContain('No watched items.');
  });

  it('shows individual listings without treating unknown quantity as zero', async () => {
    api.market.mockReturnValue(
      of(
        marketItem({
          supply: null,
          supplyComplete: false,
          listingCount: 2,
          listingRecordsSupported: true,
          provenance: 'foreverdb',
        }),
      ),
    );
    api.marketListings.mockReturnValue(of([listing]));
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Available units --');
    expect(text).toContain('Auction listings2');
    expect(text).toContain('1s 25c per unit');
    expect(text).toContain('Quantity --');
    const sourceLink = fixture.nativeElement.querySelector(
      'app-source-attribution a',
    ) as HTMLAnchorElement;
    expect(sourceLink.href).toBe('https://foreverdb.net/');
  });

  it('credits catalog names separately from market provenance', async () => {
    const sourcedItem = { ...catalogItem, sourceProvider: 'FOREVERDB' };
    api.items.mockReturnValue(of([sourcedItem]));
    api.market.mockReturnValue(
      of(marketItem({ sourceProvider: 'FOREVERDB', provenance: 'blizzard' })),
    );
    api.watchlist.mockReturnValue(
      of([
        {
          itemId: sourcedItem.id,
          name: sourcedItem.name,
          itemSourceProvider: 'FOREVERDB',
          minimumCopper: null,
          medianCopper: null,
          quantityWeightedMedianCopper: null,
          supply: null,
          supplyComplete: null,
          listingCount: null,
          maximumCopper: null,
          maximumVerified: null,
          listingRecordsSupported: null,
          observedAt: null,
          retrievedAt: null,
          publishedAt: null,
          provenance: null,
        },
      ]),
    );
    fixture = await mount();
    fixture.componentInstance.select(sourcedItem);
    await settle();
    const link = 'app-source-attribution a[href="https://foreverdb.net"]';
    expect(fixture.nativeElement.querySelector('.watchlist-table')).not.toBeNull();
    const detail = Array.from(
      fixture.nativeElement.querySelectorAll('section') as NodeListOf<HTMLElement>,
    ).find((section) => section.querySelector('h2')?.textContent?.includes('Copper Ore'));
    expect(detail?.querySelector(link)).not.toBeNull();
    expect(fixture.componentInstance.sourceNames('SYNTHETIC_FIXTURE ForeverDB')).toEqual([]);
    fixture.componentInstance.history.set([
      historyPoint('2026-01-01T10:00:00Z', null, null, null, 'SYNTHETIC_FIXTURE ForeverDB'),
      historyPoint('2026-01-01T11:00:00Z', null, null, null, 'ForeverDB'),
    ]);
    expect(fixture.componentInstance.historySourceNames()).toEqual(['foreverdb']);
  });

  it('shows a verified complete empty snapshot as zero supply and zero listing records', async () => {
    api.market.mockReturnValue(
      of(
        marketItem({
          supply: 0,
          supplyComplete: true,
          listingCount: 0,
          listingRecordsSupported: true,
          provenance: 'blizzard',
        }),
      ),
    );
    api.marketListings.mockReturnValue(of([]));
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();

    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Available units 0');
    expect(text).toContain('Auction listings0');
    expect(text).toContain('The published snapshot contains no current listings.');
  });

  it('does not request individual listings when the publication says unsupported', async () => {
    api.market.mockReturnValue(
      of(
        marketItem({
          listingRecordsSupported: false,
          provenance: 'blizzard',
        }),
      ),
    );
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();

    expect(api.marketListings).not.toHaveBeenCalled();
  });

  it('keeps missing snapshots distinct from market request failures', async () => {
    api.market.mockReturnValue(
      throwError(
        () =>
          new HttpErrorResponse({
            status: 404,
            error: { title: 'MARKET_UNAVAILABLE' },
          }),
      ),
    );
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();

    expect(fixture.nativeElement.textContent).toContain('No market snapshot is available');
    expect(fixture.componentInstance.marketError()).toBeNull();
  });

  it('renders compact weighted statistics and keeps vendor provenance from the catalog item', async () => {
    const catalog = {
      ...catalogItem,
      vendorSellCopper: 5,
      sourceProvider: 'foreverdb',
      vendorSellSourceProvider: 'foreverdb',
    };
    const snapshot = marketItem({
      minimumCopper: 100,
      medianCopper: 999,
      quantityWeightedMedianCopper: 125,
      supply: 7485,
      supplyComplete: true,
      listingCount: 250,
      maximumCopper: 9999,
      medianMethod: 'TK_UNIT_WEIGHTED_MEDIAN',
      provenance: 'tk',
    });
    api.items.mockReturnValue(of([catalog]));
    api.item.mockReturnValue(of(catalog));
    api.market.mockReturnValue(of(snapshot));
    fixture = await mount();
    fixture.componentInstance.select(catalog);
    await settle();

    const summary = fixture.nativeElement.querySelector('.selected-item-summary') as HTMLElement;
    const text = summary.textContent ?? '';
    expect(text).toContain('Lowest price');
    expect(text).toContain('1s 25c');
    expect(text).toContain('7,485');
    expect(text).toContain('250');
    expect(text).toContain('5c');
    expect(text).not.toContain('9s 99c');
    expect(text).not.toContain('Maximum asking price');
    expect(text).not.toContain('Listing-record median');
    expect(text).toContain(
      'Quantity-weighted median; each available unit contributes to its weight.',
    );
    expect(text).toContain('TK data is derived from Blizzard data');
    expect(summary.querySelector('details > summary')?.textContent).toBe('Data details');
    expect(summary.querySelector('.summary-context app-source-attribution')).toBeNull();
    expect(summary.querySelector('.summary-context .summary-notice')).toBeNull();
    expect(summary.querySelector('.data-details-popover app-source-attribution')).not.toBeNull();
    expect(summary.querySelector('.data-details-popover .muted')?.textContent).toContain(
      'not affiliated with or endorsed by Blizzard',
    );
    const star = summary.querySelector('.summary-title .star-control') as HTMLButtonElement;
    expect(star.getAttribute('aria-label')).toBe('Add Copper Ore to watchlist');
    expect(star.getAttribute('aria-pressed')).toBe('false');
    star.click();
    await settle();
    expect(api.addWatchlist).toHaveBeenCalledWith(catalog.id);
    expect(fixture.componentInstance.selected()?.id).toBe(catalog.id);
  });

  it('draws straight observed-price lines over the full UTC week and supports each series', async () => {
    const weekEnd = Date.parse('2026-01-08T00:00:00Z');
    vi.spyOn(Date, 'now').mockReturnValue(weekEnd);
    api.history.mockReturnValue(
      of([
        historyPoint('2026-01-07T20:00:00Z', 50, 300, 1200),
        historyPoint('2026-01-07T21:00:00Z', 30, 200, 1000),
        historyPoint('2026-01-07T22:00:00Z', 40, 250, 1100),
        historyPoint('2026-01-08T00:00:00Z', 60, 280, 1300),
      ]),
    );
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();

    const component = fixture.componentInstance;
    const chart = fixture.nativeElement.querySelector('svg.history-chart') as SVGSVGElement;
    const points = Array.from(chart.querySelectorAll('circle[data-series]'));
    const minimumPoints = points.filter((point) => point.getAttribute('data-series') === 'minimum');
    const medianPoints = points.filter((point) => point.getAttribute('data-series') === 'median');
    const minimumX = minimumPoints.map((point) => Number(point.getAttribute('cx')));
    const medianX = medianPoints.map((point) => Number(point.getAttribute('cx')));

    expect(component.chartModel().start).toBe(weekEnd - 7 * 24 * 60 * 60 * 1000);
    expect(minimumPoints).toHaveLength(4);
    expect(medianPoints).toHaveLength(4);
    expect(minimumX[0]).toBeGreaterThan(component.CHART_LEFT);
    expect(minimumX[3]).toBe(component.CHART_RIGHT);
    expect(minimumX[1] - minimumX[0]).toBeCloseTo(3.75, 0);
    expect(minimumX[3] - minimumX[2]).toBeCloseTo(7.5, 0);
    expect(medianX).toEqual(minimumX);
    expect(points.map((point) => point.getAttribute('aria-label')).join(' ')).toContain(
      'Listing-record median',
    );
    expect(chart.querySelectorAll('path[data-series="minimum"]')).toHaveLength(1);
    expect(chart.querySelectorAll('path[data-series="median"]')).toHaveLength(1);
    expect(chart.querySelector('path[data-series="minimum"]')?.getAttribute('d')).toMatch(
      /^M .* L .* L /,
    );
    expect(component.chartModel().points.every((point) => point.value <= 300)).toBe(true);

    component.setHistorySeries('minimum');
    fixture.detectChanges();
    expect(chart.querySelectorAll('circle[data-series="minimum"]')).toHaveLength(4);
    expect(chart.querySelectorAll('circle[data-series="median"]')).toHaveLength(0);
    expect(chart.querySelectorAll('path[data-series="minimum"]')).toHaveLength(1);
    expect(chart.querySelectorAll('path[data-series="median"]')).toHaveLength(0);

    component.setHistorySeries('median');
    fixture.detectChanges();
    expect(chart.querySelectorAll('circle[data-series="minimum"]')).toHaveLength(0);
    expect(chart.querySelectorAll('circle[data-series="median"]')).toHaveLength(4);
  });

  it('breaks lines across missing observations and makes isolated prices discoverable', async () => {
    vi.spyOn(Date, 'now').mockReturnValue(Date.parse('2026-01-08T00:00:00Z'));
    api.history.mockReturnValue(
      of([
        historyPoint('2026-01-07T10:00:00Z', 5, 15, 15),
        historyPoint('2026-01-07T11:00:00Z', null, 16, 16),
        {
          ...historyPoint('2026-01-07T12:00:00Z', 30, 30, 30),
          supply: 123,
          supplyComplete: true,
        },
        historyPoint('2026-01-07T13:00:00Z', 31, 31, 31),
        historyPoint('2026-01-07T16:00:00Z', 40, 40, 40),
      ]),
    );
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();
    fixture.componentInstance.setHistorySeries('minimum');
    fixture.detectChanges();

    const chart = fixture.nativeElement.querySelector('svg.history-chart') as SVGSVGElement;
    const points = Array.from(
      chart.querySelectorAll('circle[data-series="minimum"]'),
    ) as SVGCircleElement[];
    expect(points).toHaveLength(4);
    expect(points.every((point) => point.getAttribute('tabindex') === '0')).toBe(true);
    expect(chart.querySelectorAll('path[data-series="minimum"]')).toHaveLength(1);
    expect(chart.querySelector('path[data-series="minimum"]')?.getAttribute('d')).toMatch(
      /^M .* L /,
    );
    expect(points[0].getAttribute('aria-label')).toContain('Lowest price at');
    expect(points[0].getAttribute('aria-label')).toContain('2026-01-07T10:00:00Z');
    expect(
      fixture.nativeElement
        .querySelector('.supply-history-chart rect')
        ?.getAttribute('data-supply'),
    ).toBe('123');
    expect(points[3].getAttribute('aria-label')).toContain('40c');
  });

  it('plots TK quantity-weighted history with its provider method', async () => {
    vi.spyOn(Date, 'now').mockReturnValue(Date.parse('2026-01-08T00:00:00Z'));
    api.history.mockReturnValue(
      of([
        {
          ...historyPoint('2026-01-07T12:00:00Z', 50, null, 300),
          medianMethod: 'TK_UNIT_WEIGHTED_MEDIAN',
          provenance: 'Auction House TK',
        },
      ]),
    );
    api.market.mockReturnValue(
      of(
        marketItem({
          medianCopper: null,
          quantityWeightedMedianCopper: 300,
          medianMethod: 'TK_UNIT_WEIGHTED_MEDIAN',
          provenance: 'Auction House TK',
          listingRecordsSupported: false,
        }),
      ),
    );
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();
    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Quantity-weighted median');
    expect(text).not.toContain('Maximum asking price');
    expect(text).not.toContain('Verified maximum unit price');
    expect(text).toContain('not affiliated with or endorsed by Blizzard');
    expect(text).not.toContain('Quantity-weighted lower median');
    expect(fixture.componentInstance.chartModel().points).toEqual(
      expect.arrayContaining([
        expect.objectContaining({
          label: 'Provider quantity-weighted median',
          value: 300,
        }),
      ]),
    );
    expect(
      fixture.nativeElement.querySelector('a[href="https://auctionhouse.tk.gg/"]'),
    ).not.toBeNull();
  });

  it('snaps both chart regions to observations and preserves known zero supply', async () => {
    vi.spyOn(Date, 'now').mockReturnValue(Date.parse('2026-01-08T00:00:00Z'));
    const zeroObservation: MarketHistoryObservation = {
      ...historyPoint('2026-01-07T10:00:00Z', 0, null, 0),
      medianMethod: 'TK_UNIT_WEIGHTED_MEDIAN',
      listingCount: 0,
      supply: 0,
      supplyComplete: true,
    };
    const missingObservation: MarketHistoryObservation = {
      ...historyPoint('2026-01-07T11:00:00Z', null, null, null),
      listingCount: null,
      supply: null,
      supplyComplete: false,
    };
    const highPriceObservation: MarketHistoryObservation = {
      ...historyPoint('2026-01-07T12:00:00Z', 5000, null, 8000),
      medianMethod: 'TK_UNIT_WEIGHTED_MEDIAN',
      supply: 5,
      supplyComplete: true,
    };
    api.history.mockReturnValue(of([zeroObservation, missingObservation, highPriceObservation]));
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();

    const component = fixture.componentInstance;
    const container = fixture.nativeElement.querySelector(
      '.history-chart-container',
    ) as HTMLDivElement;
    const priceChart = fixture.nativeElement.querySelector('.price-history-chart') as SVGSVGElement;
    Object.defineProperty(container, 'clientWidth', { configurable: true, value: 720 });
    Object.defineProperty(container, 'clientHeight', { configurable: true, value: 300 });
    vi.spyOn(container, 'getBoundingClientRect').mockReturnValue({
      x: 100,
      y: 50,
      left: 100,
      top: 50,
      right: 820,
      bottom: 350,
      width: 720,
      height: 300,
      toJSON: () => ({}),
    });
    vi.spyOn(priceChart, 'getBoundingClientRect').mockReturnValue({
      x: 100,
      y: 50,
      left: 100,
      top: 50,
      right: 820,
      bottom: 260,
      width: 720,
      height: 210,
      toJSON: () => ({}),
    });

    const firstX = component.chartX(Date.parse(zeroObservation.observedAt));
    component.onChartPointerMove(
      new MouseEvent('pointermove', {
        clientX: 100 + firstX + 1,
        clientY: 100,
      }) as PointerEvent,
      priceChart,
      container,
    );
    fixture.detectChanges();

    expect(component.hoveredObservation()?.observedAt).toBe(zeroObservation.observedAt);
    expect(
      fixture.nativeElement
        .querySelector('.price-history-chart .chart-crosshair')
        ?.getAttribute('x1'),
    ).toBe(String(firstX));
    expect(
      fixture.nativeElement
        .querySelector('.supply-history-chart .chart-crosshair')
        ?.getAttribute('x1'),
    ).toBe(String(firstX));
    expect(
      fixture.nativeElement.querySelectorAll('.price-history-chart .chart-observation-marker'),
    ).toHaveLength(2);
    const bars = Array.from(
      fixture.nativeElement.querySelectorAll('.supply-history-chart rect[data-supply]'),
    ) as SVGRectElement[];
    expect(bars).toHaveLength(2);
    expect(bars[0].getAttribute('data-supply')).toBe('0');
    expect(bars[0].getAttribute('height')).toBe('1');
    expect(bars.map((bar) => bar.getAttribute('data-observed-at'))).toEqual([
      zeroObservation.observedAt,
      highPriceObservation.observedAt,
    ]);
    const chartMissingObservation = component
      .chartModel()
      .observations.find((point) => point.observedAt === missingObservation.observedAt);
    expect(chartMissingObservation).toBeDefined();
    expect(component.formatSupply(chartMissingObservation!)).toBe('--');
    expect(component.chartModel().supplyMaximum).toBe(5);
    expect(component.chartModel().supplyScaleMaximum).toBe(5);
    expect(component.chartModel().maximum).toBeGreaterThan(
      component.chartModel().supplyScaleMaximum,
    );
    const tooltip = fixture.nativeElement.querySelector('.chart-tooltip') as HTMLElement;
    expect(Array.from(tooltip.querySelectorAll('b')).map((value) => value.textContent)).toEqual([
      '0c',
      '0c',
      '0',
      '0',
    ]);

    component.onChartPointerLeave();
    const minimumPoint = fixture.nativeElement.querySelector(
      '.price-history-chart circle[data-series="minimum"]',
    ) as SVGCircleElement;
    minimumPoint.focus();
    fixture.detectChanges();
    expect(component.hoveredObservation()?.observedAt).toBe(zeroObservation.observedAt);
    expect(fixture.nativeElement.querySelector('.chart-tooltip')).not.toBeNull();
    minimumPoint.blur();
    fixture.detectChanges();
    expect(component.hoveredObservation()).toBeNull();
  });

  it('scales a single flat observation without clipping and omits null metrics', async () => {
    vi.spyOn(Date, 'now').mockReturnValue(Date.parse('2026-01-08T00:00:00Z'));
    api.history.mockReturnValue(of([historyPoint('2026-01-04T00:00:00Z', 5000, 5000, 9000)]));
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();

    const component = fixture.componentInstance;
    const points = Array.from(
      fixture.nativeElement.querySelectorAll('svg.history-chart circle[data-series]'),
    ) as SVGCircleElement[];
    expect(points).toHaveLength(2);
    expect(points[0].getAttribute('cx')).toBe(points[1].getAttribute('cx'));
    expect(points[0].getAttribute('cy')).toBe(points[1].getAttribute('cy'));
    expect(Number(points[0].getAttribute('cy'))).toBeGreaterThanOrEqual(component.CHART_TOP);
    expect(Number(points[0].getAttribute('cy'))).toBeLessThanOrEqual(component.CHART_BOTTOM);
    expect(component.chartModel().priceTicks.length).toBeGreaterThan(1);
  });

  it('keeps clustered observations within their actual part of the full week', async () => {
    vi.spyOn(Date, 'now').mockReturnValue(Date.parse('2026-01-08T00:00:00Z'));
    api.history.mockReturnValue(
      of([
        historyPoint('2026-01-06T12:00:00Z', 100, 200, 300),
        historyPoint('2026-01-06T15:00:00Z', 110, 210, 310),
        historyPoint('2026-01-06T18:00:00Z', 120, 220, 320),
      ]),
    );
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();

    const component = fixture.componentInstance;
    const points = Array.from(
      fixture.nativeElement.querySelectorAll('svg.history-chart circle[data-series="minimum"]'),
    ) as SVGCircleElement[];
    const x = points.map((point) => Number(point.getAttribute('cx')));
    expect(points).toHaveLength(3);
    expect(x[0]).toBeGreaterThan(component.CHART_LEFT);
    expect(x[2]).toBeLessThan(component.CHART_RIGHT);
    expect(x[2] - x[0]).toBeCloseTo(22.5, 0);
    expect(component.chartModel().start).toBe(Date.parse('2026-01-01T00:00:00Z'));
  });

  it('shows an explicit history failure and supports retry', async () => {
    const first = new Subject<MarketHistoryObservation[]>();
    api.history.mockReturnValueOnce(first).mockReturnValueOnce(of([]));
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    fixture.detectChanges();
    expect(fixture.componentInstance.historyLoading()).toBe(true);

    first.error(new Error('history unavailable'));
    fixture.detectChanges();
    expect(fixture.componentInstance.historyError()).toContain('Retry');
    fixture.componentInstance.retryHistory();
    await settle();
    expect(fixture.componentInstance.historyError()).toBeNull();
    expect(fixture.nativeElement.textContent).toContain(
      'No market history is available in the last seven days.',
    );
  });

  it('explains when the TK history cache is full', async () => {
    api.history.mockReturnValue(
      throwError(
        () =>
          new HttpErrorResponse({
            status: 400,
            error: { title: 'TK_HISTORY_CACHE_FULL' },
          }),
      ),
    );
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();
    expect(fixture.componentInstance.historyError()).toContain('TK history cache is full');
  });

  it('uses a fresh seven-day window on delayed retry and ignores older success and failure', async () => {
    const firstRequest = new Subject<MarketHistoryObservation[]>();
    const retryRequest = new Subject<MarketHistoryObservation[]>();
    const initialEnd = Date.parse('2026-01-08T00:00:00Z');
    const retryEnd = Date.parse('2026-01-09T00:00:00Z');
    const clock = vi.spyOn(Date, 'now').mockReturnValue(initialEnd);
    api.history.mockReturnValueOnce(firstRequest).mockReturnValueOnce(retryRequest);
    fixture = await mount();
    const component = fixture.componentInstance;
    component.select(catalogItem);
    expect(component.historyWindowEnd()).toBe(initialEnd);

    clock.mockReturnValue(retryEnd);
    component.retryHistory();
    expect(component.historyWindowEnd()).toBe(retryEnd);
    expect(component.chartModel().start).toBe(retryEnd - 7 * 24 * 60 * 60 * 1000);

    firstRequest.next([historyPoint('2026-01-07T12:00:00Z', 10, 20, 30)]);
    firstRequest.error(new Error('superseded history failure'));
    fixture.detectChanges();
    expect(component.history()).toEqual([]);
    expect(component.historyLoading()).toBe(true);
    expect(component.historyError()).toBeNull();

    retryRequest.next([historyPoint('2026-01-08T12:00:00Z', 40, 50, 60)]);
    await settle();
    expect(component.history().map((point) => point.observedAt)).toEqual(['2026-01-08T12:00:00Z']);
    expect(component.historyLoading()).toBe(false);
    expect(component.historyError()).toBeNull();
  });

  it('keeps a current retry failure when an older history success arrives late', async () => {
    const firstRequest = new Subject<MarketHistoryObservation[]>();
    const retryRequest = new Subject<MarketHistoryObservation[]>();
    api.history.mockReturnValueOnce(firstRequest).mockReturnValueOnce(retryRequest);
    fixture = await mount();
    const component = fixture.componentInstance;
    component.select(catalogItem);
    component.retryHistory();

    retryRequest.error(new Error('current history failure'));
    fixture.detectChanges();
    const currentError = component.historyError();
    firstRequest.next([historyPoint('2026-01-07T12:00:00Z', 10, 20, 30)]);
    await settle();

    expect(component.history()).toEqual([]);
    expect(component.historyError()).toBe(currentError);
    expect(component.historyError()).toContain('Retry');
    expect(component.historyLoading()).toBe(false);
  });

  it('keeps only the latest catalog search result and ignores stale failures', async () => {
    fixture = await mount();
    const older = new Subject<CatalogItem[]>();
    const newer = new Subject<CatalogItem[]>();
    api.items.mockImplementation((query: string) => {
      if (query === 'older') return older;
      if (query === 'newer') return newer;
      return of([catalogItem]);
    });

    fixture.componentInstance.query = 'older';
    fixture.componentInstance.search();
    await delay(130);
    fixture.componentInstance.query = 'newer';
    fixture.componentInstance.search();
    await delay(130);
    older.next([{ ...catalogItem, name: 'Stale Catalog Item' }]);
    older.error(new Error('stale failure'));
    newer.next([{ ...catalogItem, id: 2840, name: 'Copper Bar' }]);
    await settle();

    expect(fixture.componentInstance.items().map((item) => item.name)).toEqual(['Copper Bar']);
    expect(fixture.componentInstance.searchError()).toBeNull();
    expect(fixture.componentInstance.searchLoading()).toBe(false);
  });

  it('searches the catalog when the search input changes', async () => {
    fixture = await mount();
    const input = fixture.nativeElement.querySelector(
      'input[placeholder="Copper"]',
    ) as HTMLInputElement;
    input.value = 'Copper Bar';
    input.dispatchEvent(new Event('input', { bubbles: true }));
    fixture.detectChanges();

    await delay(130);
    await fixture.whenStable();

    expect(api.items).toHaveBeenLastCalledWith('Copper Bar', 51, 0);
  });

  it('browses and searches a large catalog in bounded server pages', async () => {
    const catalog = Array.from({ length: 25_000 }, (_, index) => ({
      ...catalogItem,
      id: index + 1,
      name: `Item ${String(index + 1).padStart(5, '0')}`,
    }));
    api.items.mockImplementation((query: string, limit: number, offset: number) => {
      const matches = catalog.filter((item) => item.name.includes(query));
      return of(matches.slice(offset, offset + limit));
    });
    fixture = await mount();
    const component = fixture.componentInstance;
    expect(api.items).toHaveBeenLastCalledWith('', 51, 0);
    expect(component.items()).toHaveLength(50);
    expect(component.hasMoreItems()).toBe(true);
    expect(fixture.nativeElement.querySelectorAll('.catalog-table tbody .row-select')).toHaveLength(
      50,
    );

    component.nextCatalogPage();
    await delay(130);
    fixture.detectChanges();
    expect(api.items).toHaveBeenLastCalledWith('', 51, 50);
    expect(component.items()[0].name).toBe('Item 00051');
    component.query = 'Item 25000';
    component.search();
    await delay(130);
    fixture.detectChanges();
    expect(api.items).toHaveBeenLastCalledWith('Item 25000', 51, 0);
    expect(component.items().map((item) => item.name)).toEqual(['Item 25000']);
    expect(component.hasMoreItems()).toBe(false);
  });

  it('loads a watched item directly when it is outside the visible catalog page', async () => {
    fixture = await mount();
    const watched = { ...catalogItem, id: 4321, name: 'Watched item' };
    api.item.mockReturnValue(of(watched));
    fixture.componentInstance.selectById(watched.id);
    expect(api.item).toHaveBeenCalledWith(watched.id);
    expect(fixture.componentInstance.selected()).toEqual(watched);
  });

  it('finds an off-page watched item by identity when an older backend lacks item lookup', async () => {
    const watched = { ...catalogItem, id: 4321, name: 'Watched item' };
    api.watchlist.mockReturnValue(of([{ itemId: watched.id, name: watched.name }]));
    api.item.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    fixture = await mount();
    api.items.mockReturnValue(of([{ ...watched, id: 9999 }, watched]));

    fixture.componentInstance.selectById(watched.id);
    expect(api.items).toHaveBeenLastCalledWith(watched.name);
    expect(fixture.componentInstance.selected()).toEqual(watched);
  });

  it('distinguishes a failed catalog search from a valid empty result and retries', async () => {
    const failure = new Subject<CatalogItem[]>();
    fixture = await mount();
    api.items.mockReturnValueOnce(failure).mockReturnValueOnce(of([]));
    fixture.componentInstance.query = 'failure';
    fixture.componentInstance.search();
    await delay(130);
    failure.error(new Error('network failure'));
    fixture.detectChanges();

    expect(fixture.componentInstance.searchError()).toContain('Retry');
    fixture.componentInstance.retrySearch();
    await delay(130);
    fixture.detectChanges();
    expect(fixture.componentInstance.searchError()).toBeNull();
    expect(fixture.nativeElement.textContent).toContain(
      'No catalog items are currently available.',
    );
  });

  it('ignores stale same-item snapshot and history responses', async () => {
    const oldSnapshot = new Subject<MarketItem>();
    const newSnapshot = new Subject<MarketItem>();
    const oldHistory = new Subject<MarketHistoryObservation[]>();
    const newHistory = new Subject<MarketHistoryObservation[]>();
    api.market.mockReturnValueOnce(oldSnapshot).mockReturnValueOnce(newSnapshot);
    api.history.mockReturnValueOnce(oldHistory).mockReturnValueOnce(newHistory);
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    fixture.componentInstance.select(catalogItem);

    newSnapshot.next(marketItem({ observedAt: '2026-01-02T00:00:00Z' }));
    newHistory.next([historyPoint('2026-01-02T00:00:00Z', 30, 60, 90)]);
    oldSnapshot.error(new Error('stale snapshot failure'));
    oldHistory.next([historyPoint('2026-01-01T00:00:00Z', 10, 20, 30)]);
    await settle();

    expect(fixture.componentInstance.selectedMarket()?.observedAt).toBe('2026-01-02T00:00:00Z');
    expect(fixture.componentInstance.history()[0].observedAt).toBe('2026-01-02T00:00:00Z');
    expect(fixture.componentInstance.marketError()).toBeNull();
    expect(fixture.componentInstance.historyError()).toBeNull();
  });

  it('invalidates in-flight item requests when market context changes', async () => {
    const oldSnapshot = new Subject<MarketItem>();
    const newSnapshot = new Subject<MarketItem>();
    const oldHistory = new Subject<MarketHistoryObservation[]>();
    const newHistory = new Subject<MarketHistoryObservation[]>();
    api.market.mockReturnValueOnce(oldSnapshot).mockReturnValueOnce(newSnapshot);
    api.history.mockReturnValueOnce(oldHistory).mockReturnValueOnce(newHistory);
    fixture = await mount();
    const context = TestBed.inject(ApplicationContext);
    fixture.componentInstance.select(catalogItem);
    context.setMarket({ region: 'EU', ruleset: 'Normal', faction: 'Alliance' });
    fixture.detectChanges();
    await fixture.whenStable();

    expect(api.market).toHaveBeenCalledTimes(2);
    oldSnapshot.next(marketItem({ observedAt: '2026-01-01T00:00:00Z' }));
    oldHistory.error(new Error('stale history failure'));
    newSnapshot.next(marketItem({ observedAt: '2026-01-02T00:00:00Z' }));
    newHistory.next([historyPoint('2026-01-02T00:00:00Z', 10, 20, 30)]);
    await settle();

    expect(fixture.componentInstance.selectedMarket()?.observedAt).toBe('2026-01-02T00:00:00Z');
    expect(fixture.componentInstance.historyError()).toBeNull();
    expect(fixture.componentInstance.history()[0].observedAt).toBe('2026-01-02T00:00:00Z');
  });

  it('buffers rapid listing pages and appends out-of-order successes in page order', async () => {
    const pages = new Map<number, Subject<MarketListing[]>>();
    api.market.mockReturnValue(of(marketItem({ listingRecordsSupported: true })));
    api.marketListings.mockImplementation((_id: number, _limit: number, offset: number) => {
      const response = new Subject<MarketListing[]>();
      pages.set(offset, response);
      return response;
    });
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();
    pages.get(0)?.next(makeListings(0, 100));
    fixture.detectChanges();

    fixture.componentInstance.loadMoreListings();
    fixture.componentInstance.loadMoreListings();
    expect(api.marketListings.mock.calls.map((call) => call[2])).toEqual([0, 100, 200]);
    pages.get(200)?.next(makeListings(200, 100));
    fixture.detectChanges();
    expect(fixture.componentInstance.listings()).toHaveLength(100);

    pages.get(100)?.next(makeListings(100, 100));
    fixture.detectChanges();
    expect(fixture.componentInstance.listings()).toHaveLength(300);
    expect(fixture.componentInstance.listings()[0].providerListingId).toBe('page-0');
    expect(fixture.componentInstance.listings()[100].providerListingId).toBe('page-100');
    expect(fixture.componentInstance.listings()[200].providerListingId).toBe('page-200');
  });

  it('keeps a late page failure scoped to its offset during rapid pagination', async () => {
    const pages = new Map<number, Subject<MarketListing[]>>();
    api.market.mockReturnValue(of(marketItem({ listingRecordsSupported: true })));
    api.marketListings.mockImplementation((_id: number, _limit: number, offset: number) => {
      const response = new Subject<MarketListing[]>();
      pages.set(offset, response);
      return response;
    });
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    await settle();
    pages.get(0)?.next(makeListings(0, 100));
    fixture.detectChanges();

    fixture.componentInstance.loadMoreListings();
    fixture.componentInstance.loadMoreListings();
    pages.get(200)?.next(makeListings(200, 100));
    pages.get(100)?.error(new Error('page 100 unavailable'));
    await settle();

    expect(fixture.componentInstance.listings()).toHaveLength(100);
    expect(fixture.componentInstance.listingError()).toContain('offset 100');
    expect(fixture.componentInstance.listingLoading()).toBe(false);
  });

  it('ignores stale listing successes and failures after same-item reselection', async () => {
    const oldPage = new Subject<MarketListing[]>();
    const newPage = new Subject<MarketListing[]>();
    api.market.mockReturnValue(of(marketItem({ listingRecordsSupported: true })));
    api.marketListings.mockReturnValueOnce(oldPage).mockReturnValueOnce(newPage);
    fixture = await mount();
    fixture.componentInstance.select(catalogItem);
    fixture.componentInstance.select(catalogItem);

    newPage.next([listing]);
    oldPage.next([{ ...listing, providerListingId: 'stale-listing' }]);
    oldPage.error(new Error('stale listing failure'));
    await settle();

    expect(fixture.componentInstance.listings()).toEqual([listing]);
    expect(fixture.componentInstance.listingError()).toBeNull();
    expect(fixture.componentInstance.listingLoading()).toBe(false);
  });
});

async function mount() {
  const componentFixture = TestBed.createComponent(MarketPage);
  componentFixture.detectChanges();
  await delay(130);
  await componentFixture.whenStable();
  componentFixture.detectChanges();
  return componentFixture;
}

async function settle() {
  await Promise.resolve();
  await new Promise((resolve) => setTimeout(resolve, 0));
  if (fixture) {
    await fixture.whenStable();
    fixture.detectChanges();
  }
}

function delay(milliseconds: number) {
  return new Promise((resolve) => setTimeout(resolve, milliseconds));
}

function historyPoint(
  observedAt: string,
  minimumCopper: number | null,
  medianCopper: number | null,
  quantityWeightedMedianCopper: number | null,
  provenance = 'tk',
): MarketHistoryObservation {
  return {
    observedAt,
    minimumCopper,
    medianCopper,
    quantityWeightedMedianCopper,
    listingCount: 3,
    maximumCopper: null,
    maximumVerified: false,
    supply: null,
    supplyComplete: false,
    medianMethod: 'LISTING_RECORD_MEDIAN',
    provenance,
    retrievedAt: '2026-01-08T00:00:00Z',
  };
}

function makeListings(start: number, count: number): MarketListing[] {
  return Array.from({ length: count }, (_, index) => ({
    ...listing,
    providerListingId: `page-${start + index}`,
    unitPriceCopper: start + index,
  }));
}

function marketItem(overrides: Partial<MarketItem>): MarketItem {
  return {
    ...catalogItem,
    minimumCopper: 100,
    medianCopper: 150,
    quantityWeightedMedianCopper: 125,
    supply: 2,
    supplyComplete: true,
    listingCount: 2,
    maximumCopper: null,
    maximumVerified: false,
    medianMethod: 'LISTING_RECORD_FLOOR_AND_QUANTITY_WEIGHTED_LOWER_MEDIAN',
    listingRecordsSupported: true,
    observedAt: '2026-01-01T10:00:00Z',
    retrievedAt: '2026-01-01T10:01:00Z',
    publishedAt: '2026-01-01T10:02:00Z',
    provenance: 'source',
    region: 'US',
    ruleset: 'Normal',
    faction: 'Alliance',
    ...overrides,
  };
}

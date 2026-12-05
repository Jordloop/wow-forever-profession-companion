import { expect, test } from '@playwright/test';

test.use({ timezoneId: 'America/Chicago' });

const weekEnd = '2026-01-08T00:00:00Z';
const history = [
  observation('2026-01-08T00:00:00Z', 60, 350, 1300),
  observation('2026-01-07T22:00:00Z', 40, 250, 1100),
  observation('2026-01-07T21:00:00Z', 30, 200, 1000),
  observation('2026-01-07T20:00:00Z', 50, 300, 1200),
];

interface SearchTiming {
  inputAt: number;
  requestStart: number;
  responseEnd: number;
  renderedAt: number;
}

test('shows observed market history on the full seven-day local-time domain', async ({ page }) => {
  await page.addInitScript((end) => {
    Date.now = () => Date.parse(end);
  }, weekEnd);
  await page.route('**/api/v1/markets/2770', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        id: 2770,
        name: 'Copper Ore',
        minimumCopper: 50,
        medianCopper: 300,
        quantityWeightedMedianCopper: 1200,
        supply: null,
        supplyComplete: false,
        listingCount: 3,
        maximumCopper: null,
        maximumVerified: false,
        medianMethod: 'LISTING_RECORD_MEDIAN',
        listingRecordsSupported: false,
        observedAt: history[0].observedAt,
        retrievedAt: weekEnd,
        publishedAt: weekEnd,
        provenance: 'tk',
        region: 'US',
        ruleset: 'Normal',
        faction: 'Alliance',
      }),
    }),
  );
  await page.route('**/api/v1/markets/2770/history', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify(history),
    }),
  );

  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/market');
  await page
    .getByRole('table', { name: 'Item catalog' })
    .getByRole('button', { name: 'Copper Ore', exact: true })
    .click();

  const chart = page.getByRole('img', { name: /seven-day market history/i });
  await expect(chart).toBeVisible();
  const summary = page.locator('.selected-item-summary');
  await expect(summary).toContainText('Copper Ore');
  await expect(summary).toContainText('Median price');
  await expect(summary).toContainText('Vendor sell');
  await expect(summary).not.toContainText('Maximum asking price');
  await expect(summary).not.toContainText('Listing-record median');
  await summary.locator('details > summary').click();
  await expect(summary).toContainText('Market provenance');
  const detailsBounds = await summary.locator('.data-details-popover').boundingBox();
  const viewportHeight = await page.evaluate(() => window.innerHeight);
  expect(detailsBounds).not.toBeNull();
  if (detailsBounds) {
    expect(detailsBounds.y).toBeGreaterThanOrEqual(0);
    expect(detailsBounds.y + detailsBounds.height).toBeLessThanOrEqual(viewportHeight);
  }
  await expect(page.getByRole('button', { name: 'Median', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Lowest price', exact: true })).toBeVisible();
  await expect(page.getByText(/missing intervals remain gaps/i)).toBeVisible();

  const geometry = await chart.evaluate((element) => {
    const points = Array.from(element.querySelectorAll('circle[data-series="minimum"]'));
    return {
      x: points.map((point) => Number(point.getAttribute('cx'))),
      y: points.map((point) => Number(point.getAttribute('cy'))),
      horizontalGridStart: Math.min(
        ...Array.from(element.querySelectorAll('line'))
          .filter((line) => line.getAttribute('y1') === line.getAttribute('y2'))
          .map((line) => Number(line.getAttribute('x1'))),
      ),
      horizontalGridEnd: Math.max(
        ...Array.from(element.querySelectorAll('line'))
          .filter((line) => line.getAttribute('y1') === line.getAttribute('y2'))
          .map((line) => Number(line.getAttribute('x2'))),
      ),
      seriesPaths: Array.from(element.querySelectorAll('path[data-series="minimum"]')).map((path) =>
        path.getAttribute('d'),
      ),
      tooltip: points[0]?.getAttribute('aria-label'),
    };
  });
  expect(geometry.x).toEqual([...geometry.x].sort((left, right) => left - right));
  expect(geometry.x[0]).toBeGreaterThan(geometry.horizontalGridStart);
  expect(geometry.x[geometry.x.length - 1]).toBeLessThanOrEqual(geometry.horizontalGridEnd);
  expect(geometry.x).toHaveLength(4);
  expect(geometry.seriesPaths).toHaveLength(1);
  expect(geometry.seriesPaths[0]).toMatch(/^M .* L .* L /);
  expect(geometry.seriesPaths[0]).not.toMatch(/[CQ]/);
  expect(geometry.y.every((value) => value >= 20 && value <= 190)).toBe(true);
  expect(geometry.tooltip).toContain('2026-01-07T20:00:00Z');
  expect(geometry.tooltip).toContain('available units --');

  await page.getByRole('button', { name: 'Lowest price', exact: true }).click();
  await expect(chart.locator('circle[data-series="median"]')).toHaveCount(0);
  await expect(chart.locator('circle[data-series="minimum"]')).toHaveCount(4);

  const hasPageOverflow = await page.evaluate(
    () => document.documentElement.scrollWidth > document.documentElement.clientWidth,
  );
  expect(hasPageOverflow).toBe(false);
});

test('formats DST observations locally and keeps the synchronized tooltip inside the chart', async ({
  page,
}) => {
  const dstWeekEnd = '2026-03-08T08:02:00Z';
  const observations = [
    {
      ...observation('2026-03-01T08:02:00Z', 1, 2, 2),
      supply: 2,
      supplyComplete: true,
    },
    {
      ...observation('2026-03-08T07:59:00Z', 0, null, 0),
      medianMethod: 'TK_UNIT_WEIGHTED_MEDIAN',
      listingCount: 0,
      supply: 0,
      supplyComplete: true,
    },
    {
      ...observation('2026-03-08T08:01:00Z', 7, null, 5),
      medianMethod: 'TK_UNIT_WEIGHTED_MEDIAN',
      listingCount: 3,
      supply: 4,
      supplyComplete: true,
    },
    {
      ...observation('2026-03-08T08:02:00Z', 9, null, 7),
      medianMethod: 'TK_UNIT_WEIGHTED_MEDIAN',
      listingCount: 2,
      supply: 6,
      supplyComplete: true,
    },
  ];
  await page.addInitScript((end) => {
    Date.now = () => Date.parse(end);
  }, dstWeekEnd);
  await page.route('**/api/v1/markets/2770', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        id: 2770,
        name: 'Copper Ore',
        minimumCopper: 0,
        medianCopper: null,
        quantityWeightedMedianCopper: 0,
        supply: 0,
        supplyComplete: true,
        listingCount: 0,
        maximumCopper: 999999,
        maximumVerified: true,
        medianMethod: 'TK_UNIT_WEIGHTED_MEDIAN',
        listingRecordsSupported: false,
        observedAt: observations[0].observedAt,
        retrievedAt: dstWeekEnd,
        publishedAt: dstWeekEnd,
        provenance: 'tk',
        region: 'US',
        ruleset: 'Normal',
        faction: 'Alliance',
      }),
    }),
  );
  await page.route('**/api/v1/markets/2770/history', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify(observations),
    }),
  );
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.goto('/market');
  await page
    .getByRole('table', { name: 'Item catalog' })
    .getByRole('button', { name: 'Copper Ore', exact: true })
    .click();

  const minimumPoints = page.locator('.price-history-chart circle[data-series="minimum"]');
  const tooltipTime = page.locator('.chart-tooltip time');
  await minimumPoints.nth(1).focus();
  await expect(tooltipTime).toHaveText('Mar 8, 1:59 AM CST');
  await expect(tooltipTime).toHaveAttribute('datetime', observations[1].observedAt);
  await minimumPoints.nth(2).focus();
  await expect(tooltipTime).toHaveText('Mar 8, 3:01 AM CDT');
  await expect(page.getByText(/maximum asking price|verified maximum/i)).toHaveCount(0);

  const aligned = await page
    .locator('.supply-history-chart rect[data-supply]')
    .evaluateAll((bars) =>
      bars.map((bar) => ({
        observedAt: bar.getAttribute('data-observed-at'),
        barCenter: Number(bar.getAttribute('x')) + Number(bar.getAttribute('width')) / 2,
        priceX: Number(
          document
            .querySelector(
              `.price-history-chart circle[data-series="minimum"][aria-label*="${bar.getAttribute('data-observed-at')}"]`,
            )
            ?.getAttribute('cx'),
        ),
      })),
    );
  expect(aligned).toHaveLength(4);
  expect(aligned.every((bar) => Math.abs(bar.priceX - bar.barCenter) < 0.01)).toBe(true);

  const container = page.locator('.history-chart-container');
  const tooltip = page.locator('.chart-tooltip');
  await page.setViewportSize({ width: 390, height: 844 });
  await minimumPoints.nth(0).hover();
  const leftBoundary = await tooltip.evaluate((element) => {
    const tip = element.getBoundingClientRect();
    const chart = element.parentElement!.getBoundingClientRect();
    return { left: tip.left - chart.left, right: chart.right - tip.right };
  });
  expect(leftBoundary.left).toBeGreaterThanOrEqual(-1);
  expect(leftBoundary.right).toBeGreaterThanOrEqual(-1);

  await page.setViewportSize({ width: 1280, height: 900 });
  await minimumPoints.nth(3).hover();
  const rightBoundary = await tooltip.evaluate((element) => {
    const tip = element.getBoundingClientRect();
    const chart = element.parentElement!.getBoundingClientRect();
    return { left: tip.left - chart.left, right: chart.right - tip.right };
  });
  expect(rightBoundary.left).toBeGreaterThanOrEqual(-1);
  expect(rightBoundary.right).toBeGreaterThanOrEqual(-1);
  await expect(container).toBeVisible();
});

test('persists watchlist stars without changing selection and shares watchlist selection', async ({
  page,
}) => {
  await page.goto('/market');
  await page.getByRole('textbox', { name: 'Search item catalog' }).fill('Copper Ore');
  await expect(
    page.getByRole('table', { name: 'Item catalog' }).getByRole('button', {
      name: 'Copper Ore',
      exact: true,
    }),
  ).toBeVisible();
  const addStar = page.getByRole('button', { name: 'Add Copper Ore to watchlist' });
  await addStar.focus();
  await addStar.press('Enter');
  await expect(page.locator('.watchlist-table .row-select')).toHaveText('Copper Ore');
  await expect(page.locator('.watchlist-table .star-control')).toHaveAttribute(
    'aria-pressed',
    'true',
  );
  await expect(page.locator('.selected-row')).toHaveCount(0);

  await page.reload();
  const watchlistRow = page.locator('.watchlist-table .row-select');
  await expect(watchlistRow).toHaveText('Copper Ore');
  await watchlistRow.click();
  await expect(page.getByRole('heading', { name: 'Copper Ore', exact: true })).toBeVisible();

  const removeStar = page.getByRole('button', { name: 'Remove Copper Ore from watchlist' }).last();
  await removeStar.focus();
  await removeStar.press('Space');
  await expect(page.locator('.watchlist-table')).toHaveCount(0);
  await expect(page.getByRole('heading', { name: 'Copper Ore', exact: true })).toBeVisible();
});

test('debounces catalog search and records the three BA-R006 latency components', async ({
  page,
}) => {
  const metrics: Array<{
    query: string;
    debounceMs: number;
    requestLatencyMs: number;
    inputToResultsMs: number;
  }> = [];
  const catalogQueries: string[] = [];
  await page.addInitScript(() => {
    const observedWindow = window as Window & {
      __cp05InputTimes: Record<string, number>;
      __cp05RequestTimings: Record<string, { requestStart: number; responseEnd: number }>;
      __cp05SearchTimings: Record<string, SearchTiming>;
      __cp05RecordRenderedResult: (query: string) => SearchTiming | null;
    };
    observedWindow.__cp05InputTimes = {};
    observedWindow.__cp05RequestTimings = {};
    observedWindow.__cp05SearchTimings = {};
    const expectedResults: Record<string, string[]> = {
      Copper: ['Copper Bar', 'Copper Ore'],
      'Copper Ore': ['Copper Ore'],
      'Copper Bar': ['Copper Bar'],
    };
    const originalFetch = window.fetch.bind(window);
    window.fetch = async (...args) => {
      const requestUrl = args[0] instanceof Request ? args[0].url : String(args[0]);
      const url = new URL(requestUrl, location.href);
      const query = url.pathname === '/api/v1/catalog/items' ? url.searchParams.get('q') : null;
      const inputAt = query == null ? null : observedWindow.__cp05InputTimes[query];
      const requestStart = performance.now();
      const response = await originalFetch(...args);
      if (query != null && inputAt != null) {
        observedWindow.__cp05RequestTimings[query] = {
          requestStart,
          responseEnd: performance.now(),
        };
      }
      return response;
    };
    const recordRenderedResult = (query: string) => {
      const input = document.querySelector('input[placeholder="Copper"]');
      if (!(input instanceof HTMLInputElement) || input.value.trim() !== query) return null;
      const existingTiming = observedWindow.__cp05SearchTimings[query];
      if (existingTiming != null) return existingTiming;
      const inputAt = observedWindow.__cp05InputTimes[query];
      const request = observedWindow.__cp05RequestTimings[query];
      if (inputAt == null || request == null || !expectedResults[query]) {
        return null;
      }

      const list = input.closest('label')?.parentElement?.querySelector('.catalog-scroll');
      if (!list || list.querySelector('[role="status"], [role="alert"]')) return null;
      const names = Array.from(list.querySelectorAll('.catalog-table tbody .row-select'))
        .map((button) => button.textContent?.trim() ?? '')
        .sort();
      if (
        names.join('|') !== expectedResults[query].join('|') ||
        request.requestStart <= inputAt ||
        request.responseEnd < request.requestStart
      ) {
        return null;
      }

      const timing = {
        inputAt,
        requestStart: request.requestStart,
        responseEnd: request.responseEnd,
        renderedAt: performance.now(),
      };
      observedWindow.__cp05SearchTimings[query] = timing;
      return timing;
    };
    observedWindow.__cp05RecordRenderedResult = recordRenderedResult;
    new MutationObserver(() => {
      const input = document.querySelector('input[placeholder="Copper"]');
      if (input instanceof HTMLInputElement) {
        recordRenderedResult(input.value.trim());
      }
    }).observe(document, {
      childList: true,
      subtree: true,
      characterData: true,
    });

    document.addEventListener('input', (event) => {
      const input = event.target;
      if (!(input instanceof HTMLInputElement) || input.placeholder !== 'Copper') return;

      const query = input.value.trim();
      observedWindow.__cp05InputTimes[query] = performance.now();
    });
  });
  page.on('request', (request) => {
    const url = new URL(request.url());
    if (url.pathname === '/api/v1/catalog/items') {
      catalogQueries.push(url.searchParams.get('q') ?? '');
    }
  });
  await page.goto('/market');
  const catalog = page.getByRole('table', { name: 'Item catalog' });
  await expect(catalog.getByRole('button', { name: 'Copper Ore', exact: true })).toBeVisible();
  const search = page.getByRole('textbox', { name: 'Search item catalog' });

  const queries = ['Copper', 'Copper Ore', 'Copper Bar'];
  for (const [index, query] of queries.entries()) {
    const responsePromise = page.waitForResponse((response) => {
      const url = new URL(response.url());
      return url.pathname === '/api/v1/catalog/items' && url.searchParams.get('q') === query;
    });
    if (index === 0) {
      await page.evaluate(() => {
        const input = document.querySelector('input[placeholder="Copper"]');
        if (!(input instanceof HTMLInputElement)) {
          throw new Error('Catalog search input was not found.');
        }
        input.value = 'Cop';
        input.dispatchEvent(new Event('input', { bubbles: true }));
        input.value = 'Copper';
        input.dispatchEvent(new Event('input', { bubbles: true }));
      });
    } else {
      await search.fill(query);
    }
    await responsePromise;
    if (query === 'Copper Bar') {
      await expect(catalog.getByRole('button', { name: 'Copper Bar', exact: true })).toBeVisible();
      await expect(catalog.getByRole('button', { name: 'Copper Ore', exact: true })).toHaveCount(0);
    } else {
      await expect(catalog.getByRole('button', { name: 'Copper Ore', exact: true })).toBeVisible();
    }
    if (query === 'Copper') {
      await expect(catalog.getByRole('button', { name: 'Copper Bar', exact: true })).toBeVisible();
    }

    const timing = await page.evaluate(
      (measuredQuery) =>
        (
          window as Window & {
            __cp05RecordRenderedResult?: (value: string) => SearchTiming | null;
          }
        ).__cp05RecordRenderedResult?.(measuredQuery) ?? null,
      query,
    );
    expect(timing).not.toBeNull();
    const measurement = {
      query,
      debounceMs: timing!.requestStart - timing!.inputAt,
      requestLatencyMs: timing!.responseEnd - timing!.requestStart,
      inputToResultsMs: timing!.renderedAt - timing!.inputAt,
    };
    expect(measurement.inputToResultsMs).toBeGreaterThanOrEqual(
      measurement.debounceMs + measurement.requestLatencyMs - 1,
    );
    metrics.push(measurement);
  }

  expect(catalogQueries).not.toContain('Cop');
  console.info(`CP-05 search timings: ${JSON.stringify(metrics)}`);
  expect(
    metrics.every((measurement) => measurement.inputToResultsMs < 300),
    JSON.stringify(metrics),
  ).toBe(true);
});

function observation(
  observedAt: string,
  minimumCopper: number | null,
  medianCopper: number | null,
  quantityWeightedMedianCopper: number | null,
) {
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
    provenance: 'tk',
    retrievedAt: weekEnd,
  };
}

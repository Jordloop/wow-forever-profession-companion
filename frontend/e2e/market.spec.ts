import { expect, test } from '@playwright/test';

const weekEnd = '2026-01-08T00:00:00Z';
const history = [
  observation('2026-01-07T12:00:00Z', 50, 300, 1200),
  observation('2026-01-02T12:00:00Z', 30, 200, 1000),
  observation('2026-01-01T12:00:00Z', 10, 100, 900),
];

interface SearchTiming {
  inputAt: number;
  requestStart: number;
  responseEnd: number;
  renderedAt: number;
}

test('shows observed market history on the full seven-day UTC domain', async ({ page }) => {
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
  await page.getByRole('button', { name: 'Copper Ore', exact: true }).click();

  const chart = page.getByRole('img', { name: /seven-day market history/i });
  await expect(chart).toBeVisible();
  await expect(
    page.getByRole('button', { name: 'Listing-record median', exact: true }),
  ).toBeVisible();
  await expect(page.getByText(/blank time spans are unobserved, not zero/i)).toBeVisible();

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
      hasInterpolatedLine: element.querySelectorAll('polyline, path').length > 0,
    };
  });
  expect(geometry.x).toEqual([...geometry.x].sort((left, right) => left - right));
  expect(geometry.x[0]).toBeGreaterThan(geometry.horizontalGridStart);
  expect(geometry.x[geometry.x.length - 1]).toBeLessThan(geometry.horizontalGridEnd);
  expect(geometry.x[2] - geometry.x[1]).toBeGreaterThan(geometry.x[1] - geometry.x[0]);
  expect(geometry.y.every((value) => value >= 20 && value <= 190)).toBe(true);
  expect(geometry.hasInterpolatedLine).toBe(false);

  await page.getByRole('button', { name: 'Minimum', exact: true }).click();
  await expect(chart.locator('circle[data-series="median"]')).toHaveCount(0);
  await expect(chart.locator('circle[data-series="minimum"]')).toHaveCount(3);

  const hasPageOverflow = await page.evaluate(
    () => document.documentElement.scrollWidth > document.documentElement.clientWidth,
  );
  expect(hasPageOverflow).toBe(false);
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

      const list = input.closest('label')?.parentElement?.querySelector('.list');
      if (!list || list.querySelector('[role="status"], [role="alert"]')) return null;
      const names = Array.from(list.querySelectorAll('button'))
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
  await expect(page.getByRole('button', { name: 'Copper Ore', exact: true })).toBeVisible();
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
      await expect(page.getByRole('button', { name: 'Copper Bar', exact: true })).toBeVisible();
      await expect(page.getByRole('button', { name: 'Copper Ore', exact: true })).toHaveCount(0);
    } else {
      await expect(page.getByRole('button', { name: 'Copper Ore', exact: true })).toBeVisible();
    }
    if (query === 'Copper') {
      await expect(page.getByRole('button', { name: 'Copper Bar', exact: true })).toBeVisible();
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

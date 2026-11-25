import { expect, test } from '@playwright/test';

const weekEnd = '2026-01-08T00:00:00Z';
const history = [
  observation('2026-01-07T12:00:00Z', 50, 300, 1200),
  observation('2026-01-02T12:00:00Z', 30, 200, 1000),
  observation('2026-01-01T12:00:00Z', 10, 100, 900),
];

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
  const inputTimes = new Map<string, number>();
  const requestTimes = new Map<string, { inputAt: number; requestAt: number }>();
  const responseTimes = new Map<string, number>();
  const resultTimes = new Map<string, number>();
  await page.exposeFunction('__cp05MarketInput', (query: string, timestamp: number) => {
    inputTimes.set(query, timestamp);
  });
  await page.exposeFunction('__cp05MarketResult', (query: string, timestamp: number) => {
    resultTimes.set(query, timestamp);
  });
  await page.addInitScript(() => {
    document.addEventListener('input', (event) => {
      const input = event.target;
      if (input instanceof HTMLInputElement && input.placeholder === 'Copper') {
        const query = input.value;
        (
          window as Window & {
            __cp05MarketInput?: (query: string, timestamp: number) => Promise<void>;
          }
        ).__cp05MarketInput?.(query, Date.now());
        const list = input.closest('label')?.parentElement?.querySelector('.list');
        if (!list) return;
        const observer = new MutationObserver(() => {
          if (list.querySelector('[role="status"], [role="alert"]')) return;
          if (!list.querySelector('button')) return;
          (
            window as Window & {
              __cp05MarketResult?: (query: string, timestamp: number) => Promise<void>;
            }
          ).__cp05MarketResult?.(query, Date.now());
          observer.disconnect();
        });
        observer.observe(list, { childList: true, subtree: true });
      }
    });
  });
  page.on('request', (request) => {
    const url = new URL(request.url());
    if (url.pathname === '/api/v1/catalog/items') {
      const query = url.searchParams.get('q') ?? '';
      catalogQueries.push(query);
      const inputAt = inputTimes.get(query);
      if (inputAt != null) {
        requestTimes.set(query, { inputAt, requestAt: Date.now() });
      }
    }
  });
  page.on('response', (response) => {
    const url = new URL(response.url());
    if (url.pathname === '/api/v1/catalog/items') {
      responseTimes.set(url.searchParams.get('q') ?? '', Date.now());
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

    const request = requestTimes.get(query);
    const responseAt = responseTimes.get(query);
    const inputAt = inputTimes.get(query);
    await expect.poll(() => resultTimes.get(query)).toBeDefined();
    const resultsAt = resultTimes.get(query);
    expect(request).toBeDefined();
    expect(responseAt).toBeDefined();
    expect(inputAt).toBeDefined();
    expect(resultsAt).toBeDefined();
    metrics.push({
      query,
      debounceMs: request!.requestAt - request!.inputAt,
      requestLatencyMs: responseAt! - request!.requestAt,
      inputToResultsMs: resultsAt! - inputAt!,
    });
  }

  expect(catalogQueries).not.toContain('Cop');
  expect(metrics.every((measurement) => measurement.inputToResultsMs < 300)).toBe(true);
  console.info(`CP-05 search timings: ${JSON.stringify(metrics)}`);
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

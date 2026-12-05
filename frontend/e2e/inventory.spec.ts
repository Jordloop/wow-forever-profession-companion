import { expect, test, type Page } from '@playwright/test';
import { randomUUID } from 'node:crypto';

test('edits inventory per character, preserves drafts, and refreshes totals', async ({
  page,
}, testInfo) => {
  const suffix = `${testInfo.project.name}-${testInfo.workerIndex}-${randomUUID().slice(0, 8)}`;
  const firstName = `CP03 Inventory A ${suffix}`;
  const secondName = `CP03 Inventory B ${suffix}`;

  try {
    await createCharacter(page, firstName);
    await createCharacter(page, secondName);

    await page.getByLabel('Character', { exact: true }).selectOption({ label: firstName });
    await page.getByRole('link', { name: 'Inventory' }).click();
    const addSearch = page.getByRole('combobox', { name: 'Add item' });
    await addSearch.fill('copper o');
    await expect(page.getByRole('option', { name: 'Copper Ore', exact: true })).toBeVisible();
    await addSearch.press('ArrowDown');
    await addSearch.press('Escape');
    await expect(page.getByRole('listbox', { name: 'Catalog item suggestions' })).toHaveCount(0);
    await addSearch.fill('copper or');
    await expect(page.getByRole('option', { name: 'Copper Ore', exact: true })).toBeVisible();
    await addSearch.press('ArrowDown');
    await addSearch.press('Enter');
    await page.getByRole('button', { name: 'Add item', exact: true }).click();
    await expect(addSearch).toHaveValue('');
    await page.getByLabel('Copper Ore quantity', { exact: true }).fill('0');
    await page.getByRole('button', { name: 'Save changes' }).click();
    await expect(page.getByRole('status').getByText('1 inventory item saved.')).toBeVisible();

    const catalogSearch = page.getByRole('combobox', { name: 'Add item' });
    await catalogSearch.fill('Copper Ore');
    const recordedSuggestion = page.getByRole('option', {
      name: /Copper Ore.*Already recorded/,
    });
    await expect(recordedSuggestion).toBeDisabled();
    await expect(page.getByRole('button', { name: 'Add item', exact: true })).toBeDisabled();
    await addInventoryItem(page, 'Copper Bar');
    await page.getByLabel('Copper Ore quantity', { exact: true }).fill('5');
    await page.getByLabel('Copper Bar quantity', { exact: true }).fill('2');
    await page.getByRole('button', { name: 'Save changes' }).click();
    await expect(page.getByRole('status').getByText('2 inventory items saved.')).toBeVisible();
    await expectTotal(page, 'Copper Ore', '5*');

    await selectCharacter(page, secondName);
    await addInventoryItem(page, 'Copper Ore');
    const secondQuantity = page.getByLabel('Copper Ore quantity', { exact: true });
    await expect(secondQuantity).toHaveValue('');
    await secondQuantity.fill('7');

    await page.getByRole('link', { name: 'Market' }).click();
    await page.getByRole('link', { name: 'Inventory' }).click();
    await expect(page.getByLabel('Copper Ore quantity', { exact: true })).toHaveValue('7');
    await page.getByRole('button', { name: 'Save changes' }).click();
    await expect(page.getByRole('status').getByText('1 inventory item saved.')).toBeVisible();
    await expectTotal(page, 'Copper Ore', '12');

    await page.getByLabel('Character', { exact: true }).selectOption({ label: firstName });
    const switchStartedAt = await page.evaluate(() => performance.now());
    await page.getByLabel('Character', { exact: true }).selectOption({ label: secondName });
    await expect(page.getByRole('button', { name: 'Edit Copper Ore quantity' })).toHaveText('7');
    const characterSwitchMs = await page.evaluate(
      (startedAt) => performance.now() - startedAt,
      switchStartedAt,
    );
    console.info(
      `[BA-R006] character switch and inventory load: ${characterSwitchMs.toFixed(1)} ms`,
    );
    expect(characterSwitchMs).toBeLessThan(200);

    const holdingsTable = page.getByRole('table').first();
    const oreRow = page.getByRole('row', { name: /^Copper Ore / }).first();
    const originalViewport = page.viewportSize();
    for (const width of [1024, 1920]) {
      await page.setViewportSize({ width, height: 900 });
      const itemHeader = await holdingsTable
        .getByRole('columnheader', { name: 'Item' })
        .boundingBox();
      const quantityHeader = await holdingsTable
        .getByRole('columnheader', { name: 'Quantity' })
        .boundingBox();
      expect(itemHeader).not.toBeNull();
      expect(quantityHeader).not.toBeNull();
      expect((quantityHeader?.x ?? 0) - (itemHeader?.x ?? 0)).toBeLessThanOrEqual(321);
      await page.getByRole('button', { name: 'Edit Copper Ore quantity' }).click();
      const input = page.getByLabel('Copper Ore quantity (blank means unknown)');
      const editorCell = await oreRow.getByRole('cell').first().boundingBox();
      const saveButton = await page
        .getByRole('button', { name: 'Save', exact: true })
        .boundingBox();
      expect(editorCell).not.toBeNull();
      expect(saveButton).not.toBeNull();
      expect((saveButton?.x ?? 0) + (saveButton?.width ?? 0)).toBeLessThanOrEqual(
        (editorCell?.x ?? 0) + (editorCell?.width ?? 0),
      );
      await input.press('Escape');
    }
    if (originalViewport) await page.setViewportSize(originalViewport);
    const tableTopBefore = (await holdingsTable.boundingBox())?.y;
    const rowTopBefore = (await oreRow.boundingBox())?.y;
    const rowHeightBefore = (await oreRow.boundingBox())?.height;
    const quantityWidthBefore = (await oreRow.getByRole('cell').first().boundingBox())?.width;
    await page.getByRole('button', { name: 'Edit Copper Ore quantity' }).click();
    const escapeQuantity = page.getByLabel('Copper Ore quantity (blank means unknown)');
    await escapeQuantity.fill('9');
    await escapeQuantity.press('Escape');
    await expect(page.getByRole('button', { name: 'Edit Copper Ore quantity' })).toBeFocused();
    await expect(page.getByRole('button', { name: 'Edit Copper Ore quantity' })).toHaveText('7');

    const editStartedAt = await page.evaluate(() => performance.now());
    await page.getByRole('button', { name: 'Edit Copper Ore quantity' }).click();
    await page.getByLabel('Copper Ore quantity (blank means unknown)').fill('8');
    await page.getByLabel('Copper Ore quantity (blank means unknown)').press('Enter');
    await expect(page.getByRole('status').getByText('Copper Ore quantity saved.')).toBeVisible();
    const inventoryEditMs = await page.evaluate(
      (startedAt) => performance.now() - startedAt,
      editStartedAt,
    );
    const inventoryRequestTiming = await page.evaluate((startedAt) => {
      const request = performance
        .getEntriesByType('resource')
        .filter(
          (entry): entry is PerformanceResourceTiming =>
            entry.startTime >= startedAt &&
            entry.name.includes('/api/v1/characters/') &&
            entry.name.includes('/inventory/'),
        )
        .at(-1);
      return request
        ? {
            requestToFirstByteMs: request.responseStart - request.requestStart,
            requestToCompleteMs: request.responseEnd - request.requestStart,
          }
        : null;
    }, editStartedAt);
    console.info(`[BA-R006] inventory edit and save: ${inventoryEditMs.toFixed(1)} ms`);
    console.info(`[BA-R006] inventory save request: ${JSON.stringify(inventoryRequestTiming)}`);
    expect(inventoryEditMs).toBeLessThan(200);
    await expectTotal(page, 'Copper Ore', '13');

    expectStableMeasurement(tableTopBefore, (await holdingsTable.boundingBox())?.y);
    expectStableMeasurement(rowTopBefore, (await oreRow.boundingBox())?.y);
    expectStableMeasurement(rowHeightBefore, (await oreRow.boundingBox())?.height);
    expectStableMeasurement(
      quantityWidthBefore,
      (await oreRow.getByRole('cell').first().boundingBox())?.width,
    );

    await page.getByRole('button', { name: 'Edit Copper Ore quantity' }).click();
    const geometryQuantity = page.getByLabel('Copper Ore quantity (blank means unknown)');
    await geometryQuantity.fill('9');
    expectStableMeasurement(tableTopBefore, (await holdingsTable.boundingBox())?.y);
    expectStableMeasurement(rowTopBefore, (await oreRow.boundingBox())?.y);
    expectStableMeasurement(rowHeightBefore, (await oreRow.boundingBox())?.height);
    expectStableMeasurement(
      quantityWidthBefore,
      (await oreRow.getByRole('cell').first().boundingBox())?.width,
    );
    await geometryQuantity.press('Escape');
    await expect(page.getByRole('button', { name: 'Edit Copper Ore quantity' })).toBeFocused();
    await expect(page.getByRole('button', { name: 'Edit Copper Ore quantity' })).toHaveText('8');
    expectStableMeasurement(tableTopBefore, (await holdingsTable.boundingBox())?.y);
    expectStableMeasurement(rowTopBefore, (await oreRow.boundingBox())?.y);
    expectStableMeasurement(rowHeightBefore, (await oreRow.boundingBox())?.height);
    expectStableMeasurement(
      quantityWidthBefore,
      (await oreRow.getByRole('cell').first().boundingBox())?.width,
    );

    await expect(page.getByRole('button', { name: 'Edit Copper Ore quantity' })).toBeFocused();
    await page.getByRole('button', { name: 'Edit Copper Ore quantity' }).click();
    const inlineQuantity = page.getByLabel('Copper Ore quantity (blank means unknown)');
    await expect(inlineQuantity).toBeFocused();
    await inlineQuantity.press('Tab');
    await expect(page.getByRole('button', { name: 'Save', exact: true })).toBeFocused();

    await addInventoryItem(page, 'Copper Bar');
    await page.getByRole('button', { name: 'Save changes' }).click();
    await expect(page.getByRole('status').getByText('1 inventory item saved.')).toBeVisible();
    await expectTotal(page, 'Copper Bar', '2*');
  } finally {
    if (!page.isClosed()) {
      await deleteCharacter(page, firstName);
      await deleteCharacter(page, secondName);
    }
  }
});

test('blocks beforeunload while unsaved inventory edits are only in memory', async ({
  page,
}, testInfo) => {
  const name = `CP03 Unsaved ${testInfo.project.name}-${testInfo.workerIndex}-${randomUUID().slice(0, 8)}`;

  try {
    await createCharacter(page, name);
    await selectCharacter(page, name);
    await page.getByRole('link', { name: 'Inventory' }).click();
    await addInventoryItem(page, 'Copper Ore');
    await page.getByLabel('Copper Ore quantity', { exact: true }).fill('6');

    const preventedBeforeDiscard = await page.evaluate(() => {
      const event = new Event('beforeunload', { cancelable: true });
      window.dispatchEvent(event);
      return event.defaultPrevented;
    });
    expect(preventedBeforeDiscard).toBe(true);

    page.once('dialog', (confirm) => confirm.accept());
    await page.getByRole('button', { name: 'Cancel', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Cancel', exact: true })).toHaveCount(0);
    const prevented = await page.evaluate(() => {
      const event = new Event('beforeunload', { cancelable: true });
      window.dispatchEvent(event);
      return event.defaultPrevented;
    });
    expect(prevented).toBe(false);
  } finally {
    if (!page.isClosed()) await deleteCharacter(page, name);
  }
});

test('marks, undoes and atomically saves removals with quantity edits', async ({ page }) => {
  const character = { id: 'fixture-ux031', name: 'Fixture UX031' };
  let holdings = [
    { itemId: 2770, name: 'Fixture Ore', quantity: 12, updatedAt: '2026-01-01T00:00:00Z' },
    { itemId: 2840, name: 'Fixture Bar', quantity: 0, updatedAt: '2026-01-01T00:00:00Z' },
  ];
  let submitted: unknown;
  await page.route('**/api/v1/characters', (route) => route.fulfill({ json: [character] }));
  await page.route('**/api/v1/characters/fixture-ux031/inventory/changes', (route) => {
    submitted = route.request().postDataJSON();
    holdings = holdings
      .filter((item) => item.itemId !== 2770)
      .map((item) => ({ ...item, quantity: 3 }));
    return route.fulfill({ json: { updated: 2 } });
  });
  await page.route('**/api/v1/characters/fixture-ux031', (route) =>
    route.fulfill({ json: { ...character, inventory: holdings, professions: [] } }),
  );
  await page.route('**/api/v1/inventory/totals?*', (route) =>
    route.fulfill({
      json: [],
      headers: { 'X-Inventory-Totals-Paginated': 'true', 'X-Inventory-Totals-Count': '0' },
    }),
  );
  await page.goto('/inventory');
  await page.getByLabel('Character', { exact: true }).selectOption({ label: character.name });
  const table = page.locator('.holdings-table');
  const before = await table.boundingBox();
  await page.getByRole('button', { name: 'Edit inventory' }).click();
  const updatedHeader = await table.getByRole('columnheader', { name: 'Updated' }).boundingBox();
  const removeHeader = await table.getByRole('columnheader', { name: 'Remove' }).boundingBox();
  expect(updatedHeader).not.toBeNull();
  expect(removeHeader).not.toBeNull();
  if (!updatedHeader || !removeHeader) throw new Error('Holdings headers are not visible');
  expect(removeHeader.x - updatedHeader.x).toBeLessThanOrEqual(201);
  await page.getByRole('button', { name: 'Remove Fixture Ore' }).click();
  await expect(page.getByText('1 pending removal')).toBeVisible();
  await page.getByRole('button', { name: 'Undo removal of Fixture Ore' }).click();
  await expect(page.getByText('1 pending removal')).toHaveCount(0);
  await page.getByRole('button', { name: 'Remove Fixture Ore' }).click();
  await page.getByLabel('Fixture Bar quantity').fill('3');
  const during = await table.boundingBox();
  expect(during?.width).toBe(before?.width);
  await page.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByRole('button', { name: 'Edit inventory' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Edit Fixture Ore quantity' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Edit Fixture Bar quantity' })).toHaveText('3');
  expect(submitted).toEqual([
    { itemId: 2770, remove: true },
    { itemId: 2840, quantity: 3 },
  ]);
});

test('scales filtered cross-character inventory with pinned columns', async ({ page }) => {
  test.setTimeout(90_000);
  let characterCount = 1;
  const characters = Array.from({ length: 8 }, (_, index) => ({
    id: `fixture-${index}`,
    name: index === 0 ? 'A very long character name for layout inspection' : `Character ${index}`,
  }));
  const names = [
    'Alpha complete',
    'Beta partial',
    'Gamma unknown',
    ...Array.from({ length: 30 }, (_, index) => `Item ${String(index).padStart(2, '0')}`),
  ];
  await page.route('**/api/v1/characters', (route) =>
    route.fulfill({ json: characters.slice(0, characterCount) }),
  );
  await page.route('**/api/v1/characters/fixture-*', (route) =>
    route.fulfill({
      json: {
        ...characters[0],
        inventory: names.map((name, itemId) => ({
          itemId: itemId + 1,
          name,
          quantity: itemId === 0 ? 0 : null,
          updatedAt: '2026-11-25T10:00:00Z',
        })),
      },
    }),
  );
  await page.route('**/api/v1/inventory/totals?*', (route) => {
    const url = new URL(route.request().url());
    const filter = (url.searchParams.get('search') ?? '').toLowerCase();
    const offset = Number(url.searchParams.get('offset'));
    const limit = Number(url.searchParams.get('limit'));
    const totals = names
      .filter((name) => name.toLowerCase().includes(filter))
      .map((name, itemId) => {
        const holdings =
          name === 'Gamma unknown'
            ? [{ characterId: characters[0].id, quantity: null }]
            : name === 'Beta partial'
              ? [{ characterId: characters[0].id, quantity: 0 }]
              : characters.slice(0, characterCount).map(({ id }, index) => ({
                  characterId: id,
                  quantity: index === 0 ? 0 : 2,
                }));
        const known = holdings.filter(({ quantity }) => quantity !== null);
        return {
          itemId,
          name,
          holdings,
          recordedTotal: known.length
            ? known.reduce((sum, item) => sum + (item.quantity ?? 0), 0)
            : null,
          hasUnknown: known.length < characterCount,
          knownCharacterCount: known.length,
          totalCharacterCount: characterCount,
          characterCount: holdings.length,
        };
      });
    return route.fulfill({
      json: totals.slice(offset, offset + limit),
      headers: {
        'X-Inventory-Totals-Paginated': 'true',
        'X-Inventory-Totals-Filtered': 'true',
        'X-Inventory-Totals-Count': String(totals.length),
      },
    });
  });

  for (const count of [1, 2, 3, 5, 8]) {
    characterCount = count;
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.goto('/inventory');
    await page.getByLabel('Character', { exact: true }).selectOption({ label: characters[0].name });
    const addWidth = await page.locator('.add-controls').evaluate((element) => element.clientWidth);
    expect(addWidth).toBeGreaterThanOrEqual(300);
    expect(addWidth).toBeLessThanOrEqual(400);
    const region = page.getByRole('region', { name: 'Inventory across characters table' });
    const table = region.getByRole('table');
    await expect(table.getByRole('columnheader')).toHaveCount(count + 2);
    await expect(table.getByRole('columnheader', { name: characters[0].name })).toHaveAttribute(
      'title',
      characters[0].name,
    );
    await expectTotal(page, 'Alpha complete', String((count - 1) * 2));
    await expectTotal(page, 'Beta partial', count === 1 ? '0' : '0*');
    await expectTotal(page, 'Gamma unknown', '--');
    const beta = table.getByRole('row', { name: /^Beta partial / });
    await expect(beta.getByRole('cell').first()).toHaveText('0');
    if (count > 1) await expect(beta.getByRole('cell').nth(1)).toHaveText('--');

    for (const viewport of [
      { width: 1024, height: 768 },
      { width: 1280, height: 800 },
      { width: 1920, height: 1080 },
    ]) {
      await page.setViewportSize(viewport);
      const itemHeader = table.getByRole('columnheader', { name: 'Item', exact: true });
      const totalHeader = table.getByRole('columnheader', { name: 'Total', exact: true });
      const before = [await itemHeader.boundingBox(), await totalHeader.boundingBox()];
      const scrollable = await region.evaluate(
        (element) => element.scrollWidth > element.clientWidth,
      );
      if (count === 8 && viewport.width <= 1280) expect(scrollable).toBe(true);
      if (scrollable) {
        await region.evaluate((element) => (element.scrollLeft = element.scrollWidth));
        expectStableMeasurement(before[0]?.x, (await itemHeader.boundingBox())?.x);
        expectStableMeasurement(before[1]?.x, (await totalHeader.boundingBox())?.x);
        await region.evaluate((element) => (element.scrollLeft = 0));
      }
      const headerY = (await itemHeader.boundingBox())?.y;
      await region.evaluate((element) => (element.scrollTop = element.scrollHeight));
      expectStableMeasurement(headerY, (await itemHeader.boundingBox())?.y);
      await region.evaluate((element) => (element.scrollTop = 0));
    }
  }

  const holdingsFilter = page.getByLabel('Filter holdings');
  const totalsFilter = page.getByLabel('Filter items', { exact: true });
  const totalsNavigation = page.getByRole('navigation', { name: 'Recorded totals pagination' });
  await totalsNavigation.getByRole('button', { name: 'Next' }).click();
  await expect(totalsNavigation).toContainText('Page 2 of 2');
  await holdingsFilter.fill('alpha');
  await totalsFilter.fill('iTeM 29');
  await expect(page.getByRole('row', { name: /^Item 29 / })).toBeVisible();
  await expect(totalsNavigation).toContainText('Page 1 of 1');
  await expect(totalsNavigation).toContainText('1 matching items');
  await expect(holdingsFilter).toHaveValue('alpha');
  await expect(page.getByRole('combobox', { name: 'Add item' })).toHaveValue('');
  const region = page.getByRole('region', { name: 'Inventory across characters table' });
  const smallHeight = await region.evaluate((element) => element.clientHeight);
  expect(smallHeight).toBeLessThan(100);
  await totalsFilter.fill('no matching fixture');
  await expect(
    page.getByText('No inventory items match this filter. 0 matching items.'),
  ).toBeVisible();
  await totalsFilter.clear();
  await expect(totalsNavigation).toContainText('33 matching items');
  const dimensions = await region.evaluate((element) => ({
    height: element.clientHeight,
    content: element.scrollHeight,
  }));
  expect(dimensions.content).toBeGreaterThan(dimensions.height);
});

async function expectTotal(page: Page, item: string, expected: string): Promise<void> {
  const row = page
    .getByRole('table')
    .nth(1)
    .getByRole('row', { name: new RegExp(`^${item} `) });
  await expect(row.getByRole('cell').last()).toHaveText(expected);
  if (expected.endsWith('*')) {
    await expect(row.getByLabel(/known subtotal; some character quantities/)).toBeVisible();
  }
}

function expectStableMeasurement(before: number | undefined, after: number | undefined): void {
  expect(before).toBeDefined();
  expect(after).toBeDefined();
  expect(Math.abs((after ?? 0) - (before ?? 0))).toBeLessThanOrEqual(1);
}

async function addInventoryItem(page: Page, name: string): Promise<void> {
  const search = page.getByRole('combobox', { name: 'Add item' });
  await search.fill(name);
  await page.getByRole('option', { name, exact: true }).click();
  await page.getByRole('button', { name: 'Add item', exact: true }).click();
}

async function createCharacter(page: Page, name: string): Promise<void> {
  await page.goto('/characters');
  await page.getByRole('button', { name: 'Create character' }).click();
  await page.getByLabel('Character name').fill(name);
  await page.getByRole('combobox', { name: 'Profession', exact: true }).selectOption('Mining');
  await page.getByRole('button', { name: 'Add profession' }).click();
  await page.locator('.details').getByRole('button', { name: 'Create character' }).click();
  await expect(page.getByRole('row').filter({ hasText: name })).toBeVisible();
}

async function selectCharacter(page: Page, name: string): Promise<void> {
  await page.getByRole('link', { name: 'Characters' }).click();
  await page
    .getByRole('combobox', { name: 'Character', exact: true })
    .selectOption({ label: name });
  await page.getByRole('link', { name: 'Inventory' }).click();
}

async function deleteCharacter(page: Page, name: string): Promise<void> {
  await page.goto('/characters');
  const row = page.getByRole('row').filter({ hasText: name });
  if ((await row.count()) === 0) return;
  await row.getByRole('button', { name: `View ${name}`, exact: true }).click();
  await page.locator('.action-menu summary').click();
  page.once('dialog', (dialog) => dialog.accept());
  await page.getByRole('button', { name: 'Delete character' }).click();
  await expect(row).toHaveCount(0);
}

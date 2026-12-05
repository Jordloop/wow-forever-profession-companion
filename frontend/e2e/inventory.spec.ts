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

    await page.getByLabel('Character').selectOption({ label: firstName });
    await page.getByRole('link', { name: 'Inventory' }).click();
    await addInventoryItem(page, 'Copper Ore');
    await page.getByLabel('Copper Ore quantity', { exact: true }).fill('0');
    await page.getByRole('button', { name: 'Save all changes' }).click();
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
    await page.getByRole('button', { name: 'Save all changes' }).click();
    await expect(page.getByRole('status').getByText('2 inventory items saved.')).toBeVisible();
    await expectTotal(page, 'Copper Ore', 5, 1, 'Incomplete: quantities missing or unknown');

    await selectCharacter(page, secondName);
    await addInventoryItem(page, 'Copper Ore');
    const secondQuantity = page.getByLabel('Copper Ore quantity', { exact: true });
    await expect(secondQuantity).toHaveValue('');
    await secondQuantity.fill('7');

    await page.getByRole('link', { name: 'Market' }).click();
    await page.getByRole('link', { name: 'Inventory' }).click();
    await expect(page.getByLabel('Copper Ore quantity', { exact: true })).toHaveValue('7');
    await page.getByRole('button', { name: 'Save all changes' }).click();
    await expect(page.getByRole('status').getByText('1 inventory item saved.')).toBeVisible();
    await expectTotal(page, 'Copper Ore', 12, 2, 'Complete');

    await page.getByLabel('Character').selectOption({ label: firstName });
    const switchStartedAt = await page.evaluate(() => performance.now());
    await page.getByLabel('Character').selectOption({ label: secondName });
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
    await page.getByRole('button', { name: 'Save all changes' }).click();
    await expect(page.getByRole('status').getByText('1 inventory item saved.')).toBeVisible();
    await expect(page.getByText('Incomplete: quantities missing or unknown').first()).toBeVisible();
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
    await page.getByRole('button', { name: 'Discard', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Discard', exact: true })).toHaveCount(0);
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

async function expectTotal(
  page: Page,
  item: string,
  minimumQuantity: number,
  minimumCharacters: number,
  completeness: string,
): Promise<void> {
  const row = page
    .getByRole('table')
    .nth(1)
    .getByRole('row', { name: new RegExp(`^${item} `) });
  await expect
    .poll(async () => {
      const cells = row.getByRole('cell');
      const count = await cells.count();
      return Number(await cells.nth(count - 3).textContent());
    })
    .toBeGreaterThanOrEqual(minimumQuantity);
  await expect
    .poll(async () =>
      Number(
        (
          await row
            .getByRole('cell')
            .nth((await row.getByRole('cell').count()) - 2)
            .textContent()
        )?.match(/\((\d+) recorded\)/)?.[1],
      ),
    )
    .toBeGreaterThanOrEqual(minimumCharacters);
  const completenessCell = async () => {
    const cells = row.getByRole('cell');
    const count = await cells.count();
    return (await cells.nth(count - 1).textContent())?.trim() ?? '';
  };
  if (completeness === 'Complete') {
    await expect
      .poll(async () => {
        const cells = row.getByRole('cell');
        const count = await cells.count();
        const coverage =
          (await cells.nth(count - 2).textContent())?.match(/(\d+)\s*\/\s*(\d+)\s*known/) ?? null;
        const status = await completenessCell();
        if (!coverage) return false;
        return (
          status ===
          (Number(coverage[1]) === Number(coverage[2])
            ? 'Complete'
            : 'Incomplete: quantities missing or unknown')
        );
      })
      .toBe(true);
  } else {
    await expect.poll(completenessCell).toBe(completeness);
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
  await page.getByLabel('Name').fill(name);
  await page.getByLabel('Include Mining').check();
  await page.getByRole('button', { name: 'Create', exact: true }).click();
  await expect(page.getByRole('row').filter({ hasText: name })).toBeVisible();
}

async function selectCharacter(page: Page, name: string): Promise<void> {
  await page.getByRole('link', { name: 'Characters' }).click();
  const row = page.getByRole('row').filter({ hasText: name });
  await row.getByRole('button', { name: `Select ${name}` }).click();
  await page.getByRole('link', { name: 'Inventory' }).click();
}

async function deleteCharacter(page: Page, name: string): Promise<void> {
  await page.goto('/characters');
  const row = page.getByRole('row').filter({ hasText: name });
  if ((await row.count()) === 0) return;
  page.once('dialog', (dialog) => dialog.accept());
  await row.getByRole('button', { name: `Delete ${name}` }).click();
  await expect(row).toHaveCount(0);
}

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
    await page.getByLabel('Add inventory item').selectOption({ label: 'Copper Ore' });
    await page.getByRole('button', { name: 'Add item', exact: true }).click();
    await page.getByLabel('Copper Ore quantity', { exact: true }).fill('0');
    await page.getByRole('button', { name: 'Save all changes' }).click();
    await expect(page.getByRole('status').getByText('1 inventory item saved.')).toBeVisible();

    await page.getByLabel('Add inventory item').selectOption({ label: 'Copper Bar' });
    await page.getByRole('button', { name: 'Add item', exact: true }).click();
    await page.getByLabel('Copper Ore quantity', { exact: true }).fill('5');
    await page.getByLabel('Copper Bar quantity', { exact: true }).fill('2');
    await page.getByRole('button', { name: 'Save all changes' }).click();
    await expect(page.getByRole('status').getByText('2 inventory items saved.')).toBeVisible();
    await expectTotal(page, 'Copper Ore', 5, 1, 'Incomplete: quantities missing or unknown');

    await selectCharacter(page, secondName);
    await page.getByLabel('Add inventory item').selectOption({ label: 'Copper Ore' });
    await page.getByRole('button', { name: 'Add item', exact: true }).click();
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

    await expect(page.getByRole('button', { name: 'Edit Copper Ore quantity' })).toBeFocused();
    await page.getByRole('button', { name: 'Edit Copper Ore quantity' }).click();
    const inlineQuantity = page.getByLabel('Copper Ore quantity (blank means unknown)');
    await expect(inlineQuantity).toBeFocused();
    await inlineQuantity.press('Tab');
    await expect(page.getByRole('button', { name: 'Save', exact: true })).toBeFocused();

    await page.getByLabel('Add inventory item').selectOption({ label: 'Copper Bar' });
    await page.getByRole('button', { name: 'Add item', exact: true }).click();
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
    await page.getByLabel('Add inventory item').selectOption({ label: 'Copper Ore' });
    await page.getByRole('button', { name: 'Add item', exact: true }).click();
    await page.getByLabel('Copper Ore quantity', { exact: true }).fill('6');

    const preventedBeforeDiscard = await page.evaluate(() => {
      const event = new Event('beforeunload', { cancelable: true });
      window.dispatchEvent(event);
      return event.defaultPrevented;
    });
    expect(preventedBeforeDiscard).toBe(true);

    page.once('dialog', (confirm) => confirm.accept());
    await page.getByRole('button', { name: 'Discard edits', exact: true }).click();
    await expect(page.getByRole('button', { name: 'Discard edits', exact: true })).toHaveCount(0);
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
  const cells = row.getByRole('cell');
  const count = await cells.count();
  await expect
    .poll(async () => Number(await cells.nth(count - 3).textContent()))
    .toBeGreaterThanOrEqual(minimumQuantity);
  await expect
    .poll(async () =>
      Number((await cells.nth(count - 2).textContent())?.match(/\((\d+) recorded\)/)?.[1]),
    )
    .toBeGreaterThanOrEqual(minimumCharacters);
  await expect(cells.nth(count - 1)).toHaveText(completeness);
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

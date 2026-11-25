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
    await page.getByLabel('Inventory item', { exact: true }).selectOption({ label: 'Copper Ore' });
    const quantity = page.getByLabel('Quantity (blank means unknown)');
    await expect(quantity).toHaveValue('');
    await quantity.fill('0');
    await page.getByRole('button', { name: 'Save quantity' }).click();
    await expect(page.getByRole('status').getByText('Copper Ore quantity saved.')).toBeVisible();

    await page.getByLabel('Add inventory item').selectOption({ label: 'Copper Bar' });
    await page.getByRole('button', { name: 'Add item', exact: true }).click();
    await page.getByLabel('Copper Ore quantity').fill('5');
    await page.getByLabel('Copper Bar quantity').fill('2');
    await page.getByRole('button', { name: 'Save all changes' }).click();
    await expect(page.getByRole('status').getByText('2 inventory items saved.')).toBeVisible();
    await expectTotal(page, 'Copper Ore', 5, 1, 'Complete');

    await selectCharacter(page, secondName);
    await expect(page.getByLabel('Inventory item', { exact: true })).toBeVisible();
    await page.getByLabel('Inventory item', { exact: true }).selectOption({ label: 'Copper Ore' });
    const secondQuantity = page.getByLabel('Quantity (blank means unknown)');
    await expect(secondQuantity).toHaveValue('');
    await secondQuantity.fill('7');

    await page.getByRole('link', { name: 'Market' }).click();
    await page.getByRole('link', { name: 'Inventory' }).click();
    await page.getByLabel('Inventory item', { exact: true }).selectOption({ label: 'Copper Ore' });
    await expect(page.getByLabel('Quantity (blank means unknown)')).toHaveValue('7');
    await page.getByRole('button', { name: 'Save quantity' }).click();
    await expect(page.getByRole('status').getByText('Copper Ore quantity saved.')).toBeVisible();
    await expectTotal(page, 'Copper Ore', 12, 2, 'Complete');

    await page.getByLabel('Character').selectOption({ label: firstName });
    await page.getByLabel('Inventory item', { exact: true }).selectOption({ label: 'Copper Ore' });
    const switchStartedAt = await page.evaluate(() => performance.now());
    await page.getByLabel('Character').selectOption({ label: secondName });
    await page.getByLabel('Inventory item', { exact: true }).selectOption({ label: 'Copper Ore' });
    await expect(page.getByLabel('Quantity (blank means unknown)')).toHaveValue('7');
    const characterSwitchMs = await page.evaluate(
      (startedAt) => performance.now() - startedAt,
      switchStartedAt,
    );
    console.info(
      `[BA-R006] character switch and inventory load: ${characterSwitchMs.toFixed(1)} ms`,
    );
    expect(characterSwitchMs).toBeLessThan(200);

    const editStartedAt = await page.evaluate(() => performance.now());
    await page.getByLabel('Quantity (blank means unknown)').fill('8');
    await page.getByRole('button', { name: 'Save quantity' }).click();
    await expect(page.getByRole('status').getByText('Copper Ore quantity saved.')).toBeVisible();
    const inventoryEditMs = await page.evaluate(
      (startedAt) => performance.now() - startedAt,
      editStartedAt,
    );
    console.info(`[BA-R006] inventory edit and save: ${inventoryEditMs.toFixed(1)} ms`);
    expect(inventoryEditMs).toBeLessThan(200);

    await page.getByLabel('Inventory item', { exact: true }).selectOption({ label: 'Copper Bar' });
    await page.getByRole('button', { name: 'Set unknown' }).click();
    await expect(page.getByRole('status').getByText('Copper Bar quantity saved.')).toBeVisible();
    await expect(page.getByText('Incomplete: some quantities are unknown').first()).toBeVisible();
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
    await page.getByLabel('Inventory item', { exact: true }).selectOption({ label: 'Copper Ore' });
    await page.getByLabel('Quantity (blank means unknown)').fill('6');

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
  await expect
    .poll(async () => Number(await cells.nth(0).textContent()))
    .toBeGreaterThanOrEqual(minimumQuantity);
  await expect
    .poll(async () => Number(await cells.nth(1).textContent()))
    .toBeGreaterThanOrEqual(minimumCharacters);
  await expect(cells.nth(2)).toHaveText(completeness);
}

async function createCharacter(page: Page, name: string): Promise<void> {
  await page.goto('/characters');
  await page.getByLabel('Name').fill(name);
  await page.getByLabel('Include Mining').check();
  await page.getByRole('button', { name: 'Create', exact: true }).click();
  await expect(page.getByRole('heading', { name, exact: true })).toBeVisible();
}

async function selectCharacter(page: Page, name: string): Promise<void> {
  await page.getByRole('link', { name: 'Characters' }).click();
  const card = page.getByRole('heading', { name, exact: true }).locator('xpath=ancestor::section');
  await card.getByRole('button', { name: 'Select' }).click();
  await page.getByRole('link', { name: 'Inventory' }).click();
}

async function deleteCharacter(page: Page, name: string): Promise<void> {
  await page.goto('/characters');
  const heading = page.getByRole('heading', { name, exact: true });
  if ((await heading.count()) === 0) return;
  const card = heading.locator('xpath=ancestor::section');
  page.once('dialog', (dialog) => dialog.accept());
  await card.getByRole('button', { name: 'Delete', exact: true }).click();
  await expect(heading).toHaveCount(0);
}

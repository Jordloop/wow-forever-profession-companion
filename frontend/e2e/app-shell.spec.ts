import { expect, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';

const workspaces = [
  { path: 'overview', title: 'Overview' },
  { path: 'professions', title: 'Professions' },
  { path: 'market', title: 'Market' },
  { path: 'opportunities', title: 'Opportunities' },
  { path: 'inventory', title: 'Inventory' },
  { path: 'characters', title: 'Characters' },
  { path: 'reference-data', title: 'Reference Data' },
  { path: 'settings', title: 'Settings' },
];

test('renders accessible shell context and enabled implemented controls', async ({ page }) => {
  await page.goto('/');

  const navigation = page.getByRole('navigation', { name: 'Workspaces' });
  await expect(navigation.getByRole('link')).toHaveCount(workspaces.length);
  await expect(page.getByText('US · Normal · Alliance')).toBeVisible();
  await expect(page.getByRole('button', { name: /refresh fixture sync/i })).toHaveCount(0);
  await expect(page.getByRole('combobox', { name: 'Character' })).toBeEnabled();
});

test('loads each workspace directly and navigates between workspaces', async ({ page }) => {
  for (const workspace of workspaces) {
    await page.goto(`/${workspace.path}`);
    await expect(page.getByRole('heading', { name: workspace.title, exact: true })).toBeVisible();
  }

  await page.getByRole('link', { name: 'Market' }).click();
  await expect(page).toHaveURL(/\/market$/);
  await expect(page.getByRole('heading', { name: 'Market', exact: true })).toBeVisible();
});

test('supports keyboard skip navigation and identifies the active workspace', async ({ page }) => {
  await page.goto('/overview');

  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Skip to workspace' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.locator('#workspace')).toBeFocused();
  await expect(page.getByRole('link', { name: 'Overview' })).toHaveAttribute(
    'aria-current',
    'page',
  );
});

test('keeps the shell navigable at a narrow viewport', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/overview');

  await expect(page.getByRole('navigation', { name: 'Workspaces' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Overview', exact: true })).toBeVisible();
  const hasHorizontalOverflow = await page.evaluate(
    () => document.documentElement.scrollWidth > document.documentElement.clientWidth,
  );
  expect(hasHorizontalOverflow).toBe(false);
});

test('shows catalog items without inventing market or synchronization data', async ({ page }) => {
  await page.goto('/market');
  await expect(page.getByRole('heading', { name: 'Watchlist', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Copper Ore' })).toBeVisible();
  await expect(page.getByText('No watched items.')).toBeVisible();
  await page.getByRole('button', { name: 'Copper Ore' }).click();
  await expect(page.getByText('No market snapshot is available for this item.')).toBeVisible();
  await expect(page.getByText(/Synthetic fixture/i)).toHaveCount(0);

  await page.goto('/opportunities');
  await expect(page.getByText(/Smelt Bronze/)).toHaveCount(0);

  await page.goto('/settings');
  await expect(page.getByText('Provider: Not configured').first()).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Provider attempt history' })).toBeVisible();
  await expect(page.getByText('No provider attempts recorded.')).toBeVisible();
});

test('creates and selects a character through the user workflow', async ({ page }, testInfo) => {
  const fixtureName = `Browser Fixture ${testInfo.project.name}-${testInfo.workerIndex}-${randomUUID().slice(0, 8)}`;

  await page.goto('/characters');
  await page.getByLabel('Name').fill(fixtureName);
  await page.getByRole('button', { name: 'Create', exact: true }).click();

  const characterHeading = page.getByRole('heading', {
    name: fixtureName,
    exact: true,
  });
  await expect(characterHeading).toBeVisible();
  const characterCard = characterHeading.locator('xpath=ancestor::section');

  try {
    await characterCard.getByRole('button', { name: 'Select', exact: true }).click();
    await expect(
      page.getByRole('combobox', { name: 'Character' }).locator('option:checked'),
    ).toHaveText(fixtureName);
  } finally {
    page.once('dialog', (dialog) => dialog.accept());
    await characterCard.getByRole('button', { name: 'Delete', exact: true }).click();
    await expect(characterHeading).toHaveCount(0);
  }
});

import { expect, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';

const workspaces = [
  { path: 'opportunities', title: 'Opportunities' },
  { path: 'professions', title: 'Professions' },
  { path: 'market', title: 'Market' },
  { path: 'inventory', title: 'Inventory' },
  { path: 'characters', title: 'Characters' },
  { path: 'reference-data', title: 'Reference Data' },
  { path: 'settings', title: 'Settings' },
];

test('renders accessible shell context and enabled implemented controls', async ({ page }) => {
  await page.goto('/');

  const navigation = page.getByRole('navigation', { name: 'Workspaces' });
  await expect(navigation.getByRole('link')).toHaveCount(workspaces.length);
  await expect(page.getByRole('heading', { name: 'Opportunities', exact: true })).toBeVisible();
  await expect(navigation.getByRole('link', { name: 'Opportunities' })).toHaveAttribute(
    'aria-current',
    'page',
  );
  await expect(page.locator('#workspace h1')).toHaveCSS('font-size', '23px');
  await expect(page.locator('#workspace .detail-panel h2').first()).toHaveCSS('font-size', '15px');
  await expect(page.locator('#workspace .detail-panel h2').first()).toHaveCSS(
    'margin-bottom',
    '8px',
  );
  await expect(page.locator('#workspace .panel').first()).toHaveCSS('padding', '10px 12px');
  await expect(page.locator('#workspace .panel').first()).toHaveCSS('border-radius', '6px');
  await expect(page.getByText('US · Normal · Alliance')).toBeVisible();
  await expect(page.getByRole('button', { name: /refresh fixture sync/i })).toHaveCount(0);
  await expect(page.getByRole('combobox', { name: 'Character' })).toBeEnabled();
});

test('loads each workspace directly and navigates between workspaces', async ({ page }) => {
  for (const workspace of workspaces) {
    await page.goto(`/${workspace.path}`);
    await expect(page.locator('#workspace h1')).toHaveText(workspace.title);
  }

  await page.getByRole('link', { name: 'Market' }).click();
  await expect(page).toHaveURL(/\/market$/);
  await expect(page.getByRole('heading', { name: 'Market', exact: true })).toBeVisible();

  await page.goto('/overview');
  await expect(page).toHaveURL(/\/opportunities$/);
  await expect(page.getByRole('heading', { name: 'Opportunities', exact: true })).toBeVisible();
});

test('supports keyboard skip navigation and identifies the active workspace', async ({ page }) => {
  await page.goto('/');

  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Skip to workspace' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.locator('#workspace')).toBeFocused();
  await expect(page.getByRole('link', { name: 'Opportunities' })).toHaveAttribute(
    'aria-current',
    'page',
  );
});

test('keeps the shell navigable at a narrow viewport', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/');

  await expect(page.getByRole('navigation', { name: 'Workspaces' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Opportunities', exact: true })).toBeVisible();
  const hasHorizontalOverflow = await page.evaluate(
    () => document.documentElement.scrollWidth > document.documentElement.clientWidth,
  );
  expect(hasHorizontalOverflow).toBe(false);
});

test('shows catalog items without inventing market or synchronization data', async ({ page }) => {
  await page.goto('/market');
  await expect(page.getByRole('heading', { name: 'Watchlist', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Copper Ore', exact: true })).toBeVisible();
  await expect(page.getByText('No watched items.')).toBeVisible();
  await page.getByRole('button', { name: 'Copper Ore', exact: true }).click();
  await expect(page.getByText('No market snapshot is available for this item.')).toBeVisible();
  await expect(page.getByText(/Synthetic fixture/i)).toHaveCount(0);

  await page.goto('/settings');
  await expect(page.getByText('Provider: Not configured').first()).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Provider attempt history' })).toBeVisible();
  await expect(page.getByText('No provider attempts recorded.')).toBeVisible();
});

test('requires a selected character before opening profession features', async ({ page }) => {
  await page.goto('/professions');

  await expect(
    page.getByText('Select a character before opening profession features.'),
  ).toBeVisible();
  await expect(page.getByRole('button', { name: 'Mining' })).toHaveCount(0);
});

test('creates a selected profession, edits its goal, and confirms destructive removal', async ({
  page,
}, testInfo) => {
  const fixtureName = `Browser Fixture ${testInfo.project.name}-${testInfo.workerIndex}-${randomUUID().slice(0, 8)}`;

  await page.goto('/characters');
  await page.getByRole('button', { name: 'Create character' }).click();
  await page.getByLabel('Character name').fill(fixtureName);
  await page.getByRole('combobox', { name: 'Profession', exact: true }).selectOption('Mining');
  await page.getByRole('button', { name: 'Add profession' }).click();
  await page.getByLabel('Mining skill').fill('45');
  await page.locator('.details').getByRole('button', { name: 'Create character' }).click();

  const characterRow = page.getByRole('row').filter({ hasText: fixtureName });
  await expect(characterRow).toBeVisible();

  try {
    await page.getByRole('combobox', { name: 'Character' }).selectOption({ label: fixtureName });
    await expect(
      page.getByRole('combobox', { name: 'Character' }).locator('option:checked'),
    ).toHaveText(fixtureName);

    await page.route('**/api/v1/catalog/recipes?*', async (route) => {
      const profession = new URL(route.request().url()).searchParams.get('profession');
      await route.fulfill({
        json: [
          {
            id: `synthetic-${profession}`,
            profession,
            name: `${profession} synthetic recipe`,
            learnedSkill: 1,
            outputQuantity: 1,
            outputItemId: null,
            outputItemName: null,
            outputItemSourceProvider: null,
            outputItemSourceObservedAt: null,
            outputItemRetrievedAt: null,
            verificationStatus: 'UNVERIFIED',
            provenance: 'SYNTHETIC_FIXTURE',
            effectiveFields: {},
          },
        ],
      });
    });
    await page.getByRole('link', { name: 'Professions', exact: true }).click();
    const miningTab = page.getByRole('button', { name: 'Mining', exact: true });
    const herbalismTab = page.getByRole('button', { name: 'Herbalism', exact: true });
    const tabs = page.locator('#workspace .tabs');
    await expect(miningTab).toHaveAttribute('aria-pressed', 'true');
    await expect(miningTab).toHaveCSS('background-color', 'rgb(213, 180, 123)');
    await expect(miningTab).toHaveCSS('font-weight', '600');
    await expect(tabs).toHaveCSS('gap', '5px');
    await expect(tabs).toHaveCSS('margin', '8px 0px');
    await expect(page.getByText('Mining synthetic recipe')).toBeVisible();
    await miningTab.click();
    await expect(page.getByText('Mining synthetic recipe')).toBeVisible();
    await herbalismTab.click();
    await expect(miningTab).toHaveAttribute('aria-pressed', 'false');
    await expect(herbalismTab).toHaveAttribute('aria-pressed', 'true');
    await expect(herbalismTab).toHaveCSS('background-color', 'rgb(213, 180, 123)');
    await expect(page.getByRole('heading', { name: 'Gathering', exact: true })).toBeVisible();
    await herbalismTab.click();
    await expect(page.getByRole('heading', { name: 'Gathering', exact: true })).toBeVisible();
    await page.getByRole('link', { name: 'Characters', exact: true }).click();

    await characterRow.getByRole('button', { name: `View ${fixtureName}`, exact: true }).click();
    const characterCard = page.locator('.details');
    await characterCard.getByRole('button', { name: 'Edit', exact: true }).click();
    await characterCard.getByLabel('Mining target').fill('75');
    await characterCard.getByLabel('Mining strategy').selectOption('Balanced');
    await characterCard.getByRole('button', { name: 'Save changes' }).click();
    await expect(characterCard.getByRole('status')).toContainText('Changes saved.');
    await characterCard.getByRole('button', { name: 'Edit', exact: true }).click();
    await characterCard.getByRole('button', { name: 'Remove Mining' }).click();
    await expect(characterCard.getByText(/Existing goals for removed professions/)).toBeVisible();
    await characterCard.getByRole('button', { name: 'Undo removal of Mining' }).click();
    await characterCard.getByRole('button', { name: 'Remove Mining' }).click();
    await characterCard.getByRole('button', { name: 'Save changes' }).click();
    await expect(characterCard.getByText('No professions recorded.')).toBeVisible();
  } finally {
    await page.goto('/characters');
    await characterRow.getByRole('button', { name: `View ${fixtureName}`, exact: true }).click();
    await page.locator('.action-menu summary').click();
    page.once('dialog', (dialog) => dialog.accept());
    await page.getByRole('button', { name: 'Delete character' }).click();
    await expect(characterRow).toHaveCount(0);
  }
});

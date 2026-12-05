import { expect, test } from '@playwright/test';

test('character details and edit mode adapt without changing the active character', async ({
  page,
}) => {
  const first = {
    id: 'fixture-first',
    name: 'First fixture',
    professions: [{ profession: 'Mining', skillLevel: 35, rankCap: 75 }],
    goals: [{ profession: 'Mining', targetSkill: 50, strategy: 'Balanced' }],
    inventory: [],
  };
  const second = {
    id: 'fixture-second',
    name: 'Second fixture',
    professions: [{ profession: 'Herbalism', skillLevel: 20, rankCap: null }],
    goals: [],
    inventory: [],
  };
  let submitted: unknown;
  await page.route('**/api/**', (route) => route.fulfill({ json: {} }));
  await page.route('**/api/v1/sync/**', (route) => route.fulfill({ json: [] }));
  await page.route('**/api/v1/characters', (route) => route.fulfill({ json: [first, second] }));
  await page.route('**/api/v1/characters/fixture-first', (route) => route.fulfill({ json: first }));
  await page.route('**/api/v1/characters/fixture-second', (route) =>
    route.fulfill({ json: second }),
  );
  await page.route('**/api/v1/characters/fixture-second/profile', (route) => {
    submitted = route.request().postDataJSON();
    return route.fulfill({ json: { id: second.id, name: second.name } });
  });
  await page.setViewportSize({ width: 1280, height: 800 });
  await page.goto('/characters');
  await page.getByLabel('Character', { exact: true }).selectOption({ label: first.name });
  await page.getByRole('button', { name: 'View Second fixture', exact: true }).click();
  await expect(page.getByRole('heading', { name: second.name })).toBeVisible();
  await expect(page.getByLabel('Character', { exact: true }).locator('option:checked')).toHaveText(
    first.name,
  );
  const panels = page.locator('.layout > .panel');
  const left = await panels.nth(0).boundingBox();
  const right = await panels.nth(1).boundingBox();
  expect(left).not.toBeNull();
  expect(right).not.toBeNull();
  if (!left || !right) throw new Error('Character panels are not visible');
  expect(right.x).toBeGreaterThan(left.x + left.width);
  expect(left.width / (left.width + right.width)).toBeCloseTo(0.4, 1);
  await page.getByRole('button', { name: 'Edit', exact: true }).click();
  await page.getByLabel('Herbalism skill').fill('30');
  await page.getByRole('button', { name: 'Remove Herbalism' }).click();
  await expect(page.getByText(/1 pending removal/)).toBeVisible();
  await page.getByRole('button', { name: 'Undo removal of Herbalism' }).click();
  await page.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByRole('button', { name: 'Edit', exact: true })).toBeVisible();
  expect(submitted).toEqual({
    name: 'Second fixture',
    professions: [
      {
        profession: 'Herbalism',
        skillLevel: 30,
        rankCap: null,
        targetSkill: null,
        strategy: null,
        remove: false,
        clearGoal: false,
      },
    ],
  });
  await page.setViewportSize({ width: 760, height: 800 });
  const narrowLeft = await panels.nth(0).boundingBox();
  const narrowRight = await panels.nth(1).boundingBox();
  expect(narrowLeft).not.toBeNull();
  expect(narrowRight).not.toBeNull();
  if (!narrowLeft || !narrowRight) throw new Error('Character panels are not visible');
  expect(narrowRight.y).toBeGreaterThanOrEqual(narrowLeft.y + narrowLeft.height);
});

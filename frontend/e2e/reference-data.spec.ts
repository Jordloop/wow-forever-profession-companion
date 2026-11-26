import { expect, test } from '@playwright/test';

test('records, confirms, edits, and removes contextual gathering corrections', async ({
  page,
}, testInfo) => {
  const itemId = testInfo.project.name === 'production-compose' ? '990000101' : '990000102';
  const itemName =
    testInfo.project.name === 'production-compose'
      ? 'CP06 Reference Fixture Production Compose'
      : 'CP06 Reference Fixture Development Proxy';

  await page.goto('/reference-data');
  await expect(page.getByRole('heading', { name: 'Reference Data', exact: true })).toBeVisible();
  await page.getByText('Manual gathering reference', { exact: true }).first().click();
  const assertionForm = page
    .locator('section.panel')
    .filter({ has: page.getByRole('heading', { name: 'Manual gathering reference' }) });
  await assertionForm.getByLabel('Canonical item ID').fill(itemId);
  await assertionForm.getByLabel('Evidence type').selectOption('MANUAL_NOTE');
  await assertionForm.getByLabel('Evidence note').fill('Disposable browser observation');
  await assertionForm.getByRole('button', { name: 'Save gathering reference' }).click();
  await expect(
    page.getByRole('status').getByText('Gathering reference saved as unverified.'),
  ).toBeVisible();
  await page.getByText('Browse effective reference values', { exact: true }).click();
  await page.getByText('Gathering assertions', { exact: true }).first().click();
  await page.getByText('Manual corrections and review items', { exact: true }).first().click();
  await expect(page.getByText(itemName, { exact: true }).first()).toBeVisible();
  await expect(page.getByText('Gathering eligibility: UNKNOWN')).toBeVisible();

  const assertionCard = page
    .locator('section.panel')
    .filter({ hasText: 'Gap-filling reference' })
    .filter({ hasText: itemId });
  await assertionCard.getByRole('button', { name: 'Correct eligibility' }).click();

  const correctionForm = page
    .locator('section.panel')
    .filter({ has: page.getByRole('heading', { name: 'Add manual correction' }) });
  await expect(correctionForm.getByLabel('Subject')).toHaveValue('gathering');
  await expect(correctionForm.getByLabel('Canonical item ID')).toHaveValue(itemId);
  await correctionForm.getByLabel('Field').selectOption('eligibilityStatus');
  await correctionForm.getByLabel('Corrected value').selectOption('ELIGIBLE');
  await correctionForm.getByLabel('Evidence type').selectOption('EXTERNAL_REFERENCE');
  await correctionForm.getByLabel('Evidence URL').fill('https://foreverdb.net/cp06-test-reference');
  await correctionForm.getByRole('button', { name: 'Save correction' }).click();
  await expect(page.getByRole('status').getByText('Correction saved as unverified.')).toBeVisible();
  await expect(page.getByText('Gathering eligibility: ELIGIBLE')).toBeVisible();
  await expect(page.getByRole('link', { name: 'Open evidence' }).first()).toHaveAttribute(
    'href',
    'https://foreverdb.net/cp06-test-reference',
  );
  await expect(page.locator('app-source-attribution a[href="https://foreverdb.net"]')).toHaveCount(
    0,
  );

  const correctionCard = page
    .locator('section.panel')
    .filter({ hasText: `gathering · ${itemId} · eligibilityStatus` });
  await expect(correctionCard).toContainText('UNVERIFIED');
  await correctionCard.getByRole('button', { name: 'Confirm as user' }).click();
  await expect(correctionCard).toContainText('USER_CONFIRMED');
  await expect(correctionCard).toContainText('not independently or provider verified');

  await correctionCard.getByRole('button', { name: 'Edit' }).click();
  const editForm = page
    .locator('section.panel')
    .filter({ has: page.getByRole('heading', { name: 'Update manual correction' }) });
  await editForm.getByLabel('Corrected value').selectOption('INELIGIBLE');
  await editForm.getByRole('button', { name: 'Save correction' }).click();
  await expect(page.getByRole('status').getByText('Correction saved as unverified.')).toBeVisible();
  await expect(page.getByText('Gathering eligibility: INELIGIBLE')).toBeVisible();
  await expect(correctionCard).toContainText('UNVERIFIED');

  await correctionCard.getByRole('button', { name: 'Remove' }).click();
  await expect(page.getByText('Gathering eligibility: UNKNOWN')).toBeVisible();
  await assertionCard.getByRole('button', { name: 'Remove' }).click();
  await expect(page.getByText('Gap-filling reference')).toHaveCount(0);
  await expect(page.getByText(itemName, { exact: true })).toHaveCount(0);
});

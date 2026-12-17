import { readFile } from 'node:fs/promises'

import { expect, test } from '@playwright/test'

const daysAgo = (days) => {
  const d = new Date()
  d.setDate(d.getDate() - days)
  return d.toISOString().slice(0, 10)
}

test('the dashboard and reports reflect invoices and payments, and export to CSV', async ({ page }) => {
  await page.goto('/register')
  await expect(page.getByRole('heading', { name: 'Create your account' })).toBeVisible()
  await page.getByLabel('Organisation name').fill('Acme Studio')
  await page.getByLabel('Your name').fill('Ada Owner')
  await page.getByLabel('Email address').fill(`ada.${Date.now()}.${Math.random()}@example.test`)
  await page.getByLabel(/^Password/).fill('correct horse battery')
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Ada' })).toBeVisible()
  await expect(page.getByText('Your figures appear here once you’ve issued an invoice.')).toBeVisible()

  // An invoice 20 days late, part paid.
  await page.goto('/customers/new')
  await expect(page.getByRole('heading', { name: 'New customer' })).toBeVisible()
  await page.getByLabel('Name', { exact: true }).fill('Contoso Retail')
  await page.getByRole('button', { name: 'Add customer' }).click()
  await page.getByRole('link', { name: 'New invoice' }).click()
  await expect(page.getByRole('heading', { name: 'New invoice' })).toBeVisible()
  await page.getByLabel('Issue date').fill(daysAgo(50))
  await page.getByLabel(/^Due date/).fill(daysAgo(20))
  await page.getByLabel('Line 1 description').fill('Design work')
  await page.getByLabel('Line 1 price').fill('10000')
  await expect(page.getByLabel('Line 1 amount')).toContainText('10,000.00')
  await page.getByRole('button', { name: 'Save and issue' }).click()
  await expect(page.getByRole('heading', { name: 'Invoice INV-00001' })).toBeVisible()
  await page.getByRole('link', { name: 'Record payment' }).click()
  await page.getByLabel(/^Amount received/).fill('4000')
  await page.getByLabel('Amount for INV-00001').fill('4000')
  await page.getByRole('button', { name: 'Record payment' }).click()
  await expect(page.getByRole('heading', { name: /4,000\.00 from Contoso Retail/ })).toBeVisible()

  // The dashboard's figures.
  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Dashboard' }).click()
  const figures = page.getByRole('region', { name: 'Key figures' })
  await expect(figures).toContainText('6,000.00')
  await expect(figures).toContainText('1 past due')
  await expect(figures).toContainText('4,000.00')
  await expect(page.getByRole('img', { name: /Invoiced and collected/ })).toBeVisible()

  // The aging report places it in the 1–30 days column, and exports it.
  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Reports' }).click()
  const row = page.getByRole('row', { name: /Contoso Retail/ })
  await expect(row.getByRole('cell').nth(1)).toContainText('6,000.00')
  const download = page.waitForEvent('download')
  await page.getByRole('link', { name: 'Aging CSV' }).click()
  const csv = await readFile(await (await download).path(), 'utf8')
  expect(csv).toContain('"Contoso Retail","INR","0.00","6000.00","0.00","0.00","0.00","6000.00"')
})

import { expect, test } from '@playwright/test'

test('a visitor can open a private demo full of sample data', async ({ page }) => {
  await page.goto('/login')
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible()
  await page.getByRole('button', { name: 'Try the live demo' }).click()

  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })
  await expect(page.getByText('Demo sandbox.')).toBeVisible()
  await expect(page.getByText('Lotus Lane Studio').first()).toBeVisible()

  await page.getByRole('link', { name: 'Invoices' }).first().click()
  await expect(page.getByRole('heading', { name: 'Invoices' })).toBeVisible()
  await expect(page.getByRole('link', { name: 'LL-00001' })).toBeVisible()

  await page.getByRole('link', { name: 'Sent emails' }).first().click()
  await expect(page.getByRole('heading', { name: 'Sent emails' })).toBeVisible()
  await expect(page.getByText('Not sent (kept here)')).toHaveCount(3)
})

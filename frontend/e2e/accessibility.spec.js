import { AxeBuilder } from '@axe-core/playwright'
import { expect, test } from '@playwright/test'

const PAGES = [
  '/',
  '/invoices',
  '/invoices/new',
  '/payments',
  '/payments/new',
  '/follow-ups',
  '/customers',
  '/customers/new',
  '/reports',
  '/settings/organization',
  '/settings/tax',
  '/settings/reminders',
  '/settings/team',
  '/settings/emails',
  '/settings/audit',
]

/** Serious accessibility problems (WCAG 2.1 A and AA) on the page that is open. */
async function problems(page) {
  const { violations } = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze()
  return violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(' | ')}`)
}

for (const colorScheme of ['light', 'dark']) {
  test(`every page passes the accessibility checks in ${colorScheme} mode`, async ({ page }) => {
    test.setTimeout(180_000)
    await page.emulateMedia({ colorScheme, reducedMotion: 'reduce' })
    await page.goto('/login')
    await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible()
    expect.soft(await problems(page), '/login').toEqual([])
    await page.getByRole('button', { name: 'Try the live demo' }).click()
    await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })

    const { items } = await (await page.request.get('/api/v1/invoices?size=50')).json()
    const customers = await (await page.request.get('/api/v1/customers')).json()
    const payments = await (await page.request.get('/api/v1/payments')).json()
    const details = [
      `/invoices/${items.find((i) => i.number === 'LL-00008').id}`,
      `/invoices/${items.find((i) => i.status === 'DRAFT').id}/edit`,
      `/customers/${customers.items[0].id}`,
      `/payments/${payments.items[0].id}`,
    ]
    for (const path of [...PAGES, ...details]) {
      await page.goto(path)
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
      await page.waitForLoadState('networkidle')
      expect.soft(await problems(page), path).toEqual([])
    }
  })
}

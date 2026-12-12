import { expect, test } from '@playwright/test'

async function issueInvoice(page, customerId, description, price) {
  await page.goto(`/invoices/new?customer=${customerId}`)
  await expect(page.getByRole('heading', { name: 'New invoice' })).toBeVisible()
  await page.getByLabel('Line 1 description').fill(description)
  await page.getByLabel('Line 1 price').fill(price)
  await expect(page.getByLabel('Line 1 amount')).not.toHaveText('—')
  await page.getByRole('button', { name: 'Save and issue' }).click()
  await expect(page.getByRole('heading', { name: /^Invoice INV-/ })).toBeVisible()
  return page.url()
}

test('a payment is split, a credit note settles the rest, and a reversal undoes the payment', async ({ page }) => {
  await page.goto('/register')
  await expect(page.getByRole('heading', { name: 'Create your account' })).toBeVisible()
  await page.getByLabel('Organisation name').fill('Acme Studio')
  await page.getByLabel('Your name').fill('Ada Owner')
  await page.getByLabel('Email address').fill(`ada.${Date.now()}.${Math.random()}@example.test`)
  await page.getByLabel(/^Password/).fill('correct horse battery')
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Ada' })).toBeVisible()

  await page.goto('/customers/new')
  await expect(page.getByRole('heading', { name: 'New customer' })).toBeVisible()
  await page.getByLabel('Name', { exact: true }).fill('Northwind Traders')
  await page.getByRole('button', { name: 'Add customer' }).click()
  await expect(page.getByRole('heading', { name: 'Northwind Traders' })).toBeVisible()
  const customerUrl = page.url()
  const customerId = customerUrl.split('/').pop()

  const first = await issueInvoice(page, customerId, 'Design', '1000')
  const second = await issueInvoice(page, customerId, 'Hosting', '500')

  // One payment of 1,200 settles the older invoice and part of the newer one.
  await page.goto(customerUrl)
  await page.getByRole('link', { name: 'Record payment' }).click()
  await expect(page.getByRole('heading', { name: 'Record a payment' })).toBeVisible()
  await page.getByLabel(/^Amount received/).fill('1200')
  await page.getByLabel('Reference').fill('UTR-88231')
  await page.getByRole('button', { name: 'Apply oldest first' }).click()
  await expect(page.getByLabel('Amount for INV-00001')).toHaveValue('1000.00')
  await expect(page.getByLabel('Amount for INV-00002')).toHaveValue('200.00')
  await page.getByRole('button', { name: 'Record payment' }).click()
  await expect(page.getByRole('heading', { name: /1,200\.00 from Northwind Traders/ })).toBeVisible()
  const paymentUrl = page.url()

  await page.goto(first)
  await expect(page.getByText('Paid', { exact: true }).first()).toBeVisible()
  await page.goto(second)
  await expect(page.getByText('Partly paid')).toBeVisible()

  // A credit note for the remaining 300 settles it.
  await page.getByRole('button', { name: 'Credit note' }).click()
  await expect(page.getByLabel(/^Amount/)).toHaveValue('300.00')
  await page.getByLabel('Reason').fill('Hosting was down for a week')
  await page.getByRole('button', { name: 'Issue credit note' }).click()
  await expect(page.getByRole('region', { name: 'Payments and credit notes' })).toContainText('Credit note CN-00001')
  await expect(page.getByRole('button', { name: 'Credit note' })).toHaveCount(0)

  // The payment bounces: reversing it makes both invoices owed again, but the credit note stays.
  await page.goto(paymentUrl)
  await page.getByRole('button', { name: 'Reverse' }).click()
  await page.getByLabel('Reason').fill('Payment returned by the bank')
  await page.getByRole('button', { name: 'Reverse payment' }).click()
  await expect(page.getByText(/Reversed on .*Payment returned by the bank/)).toBeVisible()

  await page.goto(customerUrl)
  const owed = page.getByRole('definition').filter({ hasText: '1,200.00' })
  await expect(owed).toBeVisible()
  await expect(page.getByText('2 open invoices')).toBeVisible()
})

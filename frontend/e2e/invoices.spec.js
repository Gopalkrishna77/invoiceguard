import { expect, test } from '@playwright/test'

function menuLink(page, name) {
  return page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name, exact: true })
}

test('an owner drafts, issues, downloads and voids an invoice', async ({ page }) => {
  await page.goto('/register')
  await expect(page.getByRole('heading', { name: 'Create your account' })).toBeVisible()
  await page.getByLabel('Organisation name').fill('Acme Studio')
  await page.getByLabel('Your name').fill('Ada Owner')
  await page.getByLabel('Email address').fill(`ada.${Date.now()}.${Math.random()}@example.test`)
  await page.getByLabel(/^Password/).fill('correct horse battery')
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Ada' })).toBeVisible()

  // A tax code and a customer to bill.
  await menuLink(page, 'Tax codes').click()
  await page.getByRole('button', { name: 'New tax code' }).click()
  await page.getByLabel(/^Name/).fill('GST 18%')
  await page.getByLabel('Part 1 name').fill('CGST')
  await page.getByLabel('Rate %').fill('9')
  await page.getByRole('button', { name: 'Add a part' }).click()
  await page.getByLabel('Part 2 name').fill('SGST')
  await page.getByLabel('Rate %').nth(1).fill('9')
  await page.getByRole('button', { name: 'Add tax code' }).click()
  await expect(page.getByText('CGST 9% + SGST 9% = 18%')).toBeVisible()

  await page.goto('/customers/new')
  await expect(page.getByRole('heading', { name: 'New customer' })).toBeVisible()
  await page.getByLabel('Name', { exact: true }).fill('Northwind Traders')
  await page.getByLabel('Payment terms (days)').fill('15')
  await page.getByRole('button', { name: 'Add customer' }).click()
  await expect(page.getByRole('heading', { name: 'Northwind Traders' })).toBeVisible()

  // The worked example from the plan: 3 × 333.33, 10% off, GST 18% = 1,061.99.
  await page.getByRole('link', { name: 'New invoice' }).click()
  await expect(page.getByRole('heading', { name: 'New invoice' })).toBeVisible()
  await expect(page.getByText('15 days after issue')).toBeVisible()
  await page.getByLabel('Line 1 description').fill('Brand design')
  await page.getByLabel('Line 1 quantity').fill('3')
  await page.getByLabel('Line 1 price').fill('333.33')
  await page.getByLabel('Line 1 discount').fill('10')
  await page.getByLabel('Line 1 tax').selectOption({ label: 'GST 18%' })
  await expect(page.getByLabel('Line 1 amount')).toContainText('899.99')
  await expect(page.getByText(/1,061\.99/).first()).toBeVisible()
  await expect(page.getByText('CGST 9%')).toBeVisible()
  await page.getByRole('button', { name: 'Save and issue' }).click()

  await expect(page.getByRole('heading', { name: 'Invoice INV-00001' })).toBeVisible()
  await expect(page.getByText('Awaiting payment')).toBeVisible()
  const invoiceUrl = page.url()

  // The PDF downloads for the signed-in user.
  const pdf = await page.request.get(invoiceUrl.replace('/invoices/', '/api/v1/invoices/') + '/pdf')
  expect(pdf.status()).toBe(200)
  expect(pdf.headers()['content-type']).toBe('application/pdf')
  expect((await pdf.body()).subarray(0, 4).toString()).toBe('%PDF')

  // A second invoice saved as a draft, edited, then deleted.
  await menuLink(page, 'Invoices').click()
  await page.getByRole('link', { name: 'New invoice' }).first().click()
  await page.getByLabel('Customer').selectOption({ label: 'Northwind Traders (INR)' })
  await page.getByLabel('Line 1 description').fill('Hosting')
  await page.getByLabel('Line 1 price').fill('500')
  await page.getByRole('button', { name: 'Save draft' }).click()
  await expect(page.getByRole('heading', { name: 'Draft invoice' })).toBeVisible()
  await page.getByRole('link', { name: 'Edit' }).click()
  await page.getByLabel('Line 1 price').fill('750')
  await expect(page.getByLabel('Line 1 amount')).toContainText('750.00')
  await page.getByRole('button', { name: 'Save draft' }).click()
  await expect(page.getByRole('heading', { name: 'Draft invoice' })).toBeVisible()
  await expect(page.getByRole('article', { name: 'Invoice' })).toContainText('750.00')
  await page.getByRole('button', { name: 'Delete this draft' }).click()
  await page.getByRole('button', { name: 'Delete draft' }).click()
  await expect(page.getByRole('heading', { name: 'Invoices' })).toBeVisible()
  await expect(page.getByText('INV-00001')).toBeVisible()
  await expect(page.getByText('Draft', { exact: true })).toHaveCount(0)

  // Voiding needs a reason, which the history keeps.
  await page.goto(invoiceUrl)
  await page.getByRole('button', { name: 'Void' }).click()
  await page.getByLabel('Reason').fill('Sent to the wrong department')
  await page.getByRole('button', { name: 'Void invoice' }).click()
  await expect(page.getByText(/Voided on .*Sent to the wrong department/)).toBeVisible()
  await expect(page.getByRole('region', { name: 'History' })).toContainText('voided invoice INV-00001')
  await expect(page.getByRole('button', { name: 'Void' })).toHaveCount(0)
})

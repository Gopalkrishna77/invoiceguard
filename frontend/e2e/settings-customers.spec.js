import { expect, test } from '@playwright/test'

const PASSWORD = 'correct horse battery'
// A 1×1 PNG, enough to exercise the upload.
const PIXEL = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==',
  'base64',
)

function menuLink(page, name) {
  return page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name, exact: true })
}

test('an owner sets up the organisation, a tax code and a customer', async ({ page }) => {
  await page.goto('/register')
  await expect(page.getByRole('heading', { name: 'Create your account' })).toBeVisible()
  await page.getByLabel('Organisation name').fill('Northwind Design Co.')
  await page.getByLabel('Your name').fill('Priya Raman')
  await page.getByLabel('Email address').fill(`priya.${Date.now()}.${Math.random()}@example.test`)
  await page.getByLabel(/^Password/).fill(PASSWORD)
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Priya' })).toBeVisible()

  // Company details and logo.
  await menuLink(page, 'Organisation').click()
  await expect(page.getByRole('heading', { name: 'Organisation' })).toBeVisible()
  await page.getByLabel('Tax registration number').fill('36AAACN1234A1Z5')
  await page.getByLabel('Address line 1').fill('12 Road No. 3, Banjara Hills')
  await page.getByLabel('City').fill('Hyderabad')
  await page.getByLabel(/^Payment terms/).fill('15')
  await page.getByRole('button', { name: 'Save changes' }).click()
  await expect(page.getByRole('status').filter({ hasText: 'Saved.' })).toBeVisible()
  await page.getByLabel('Logo file').setInputFiles({ name: 'logo.png', mimeType: 'image/png', buffer: PIXEL })
  await expect(page.getByRole('img', { name: 'Your logo' })).toBeVisible()

  // A tax code made of two parts.
  await menuLink(page, 'Tax codes').click()
  await page.getByRole('button', { name: 'New tax code' }).click()
  await page.getByLabel(/^Name/).fill('GST 18%')
  await page.getByLabel('Part 1 name').fill('CGST')
  await page.getByLabel('Rate %').fill('9')
  await page.getByRole('button', { name: 'Add a part' }).click()
  await page.getByLabel('Part 2 name').fill('SGST')
  await page.getByLabel('Rate %').nth(1).fill('9')
  await expect(page.getByText('18%', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Add tax code' }).click()
  await expect(page.getByText('CGST 9% + SGST 9% = 18%')).toBeVisible()

  // A customer with a billing contact.
  await menuLink(page, 'Customers').click()
  await expect(page.getByText('No customers yet')).toBeVisible()
  await page.getByRole('link', { name: 'New customer' }).first().click()
  await expect(page.getByRole('heading', { name: 'New customer' })).toBeVisible()
  await page.getByLabel('Name', { exact: true }).fill('Contoso Retail')
  await page.getByLabel('City').fill('Pune')
  await page.getByRole('button', { name: 'Add a contact' }).click()
  await page.getByLabel('Name', { exact: true }).nth(1).fill('Asha Menon')
  await page.getByLabel('Email', { exact: true }).nth(1).fill('accounts@contoso.test')
  await page.getByRole('radio', { name: 'Contact 1 is the billing contact' }).check()
  await page.getByRole('button', { name: 'Add customer' }).click()
  await expect(page.getByRole('heading', { name: 'Contoso Retail' })).toBeVisible()

  // Find it, archive it, and find it again among archived customers.
  await page.getByRole('link', { name: 'Customers' }).first().click()
  await page.getByLabel('Search customers').fill('contoso')
  await expect(page.getByText('accounts@contoso.test')).toBeVisible()
  await page.getByRole('link', { name: /Contoso Retail/ }).click()
  await page.getByRole('button', { name: 'Archive' }).click()
  await expect(page.getByText('Archived customers are hidden from lists')).toBeVisible()
  await menuLink(page, 'Customers').click()
  await expect(page.getByText('No customers yet')).toBeVisible()
  await page.getByRole('button', { name: 'Archived' }).click()
  await expect(page.getByText('Contoso Retail')).toBeVisible()

  // The dashboard shows the progress, and the audit log the history.
  await menuLink(page, 'Dashboard').click()
  await expect(page.getByText('Add your company details (done)')).toBeVisible()
  await expect(page.getByText('Set up your tax codes (done)')).toBeVisible()
  await menuLink(page, 'Audit log').click()
  await expect(page.getByText('added the tax code GST 18% (18%)')).toBeVisible()
  await expect(page.getByText('archived the customer Contoso Retail')).toBeVisible()
})

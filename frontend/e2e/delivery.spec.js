import { createHmac } from 'node:crypto'

import { expect, test } from '@playwright/test'

function isoDaysAgo(days) {
  const d = new Date()
  d.setDate(d.getDate() - days)
  return d.toISOString().slice(0, 10)
}

async function linkFromMailbox(page, subjectPart) {
  await page.goto('/dev/mailbox')
  const message = page.getByRole('listitem').filter({ hasText: subjectPart }).first()
  await expect(message).toBeVisible()
  return message.getByRole('link').getAttribute('href')
}

test('an invoice is emailed, opened by the customer, and chased by a reminder', async ({ page, browser }) => {
  const stamp = `${Date.now()}${Math.floor(Math.random() * 1000)}`
  await page.goto('/register')
  await expect(page.getByRole('heading', { name: 'Create your account' })).toBeVisible()
  await page.getByLabel('Organisation name').fill(`Acme ${stamp}`)
  await page.getByLabel('Your name').fill('Ada Owner')
  await page.getByLabel('Email address').fill(`ada.${stamp}@example.test`)
  await page.getByLabel(/^Password/).fill('correct horse battery')
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Ada' })).toBeVisible()

  // A customer with a billing email, and an invoice that fell due five days ago.
  await page.goto('/customers/new')
  await expect(page.getByRole('heading', { name: 'New customer' })).toBeVisible()
  await page.getByLabel('Name', { exact: true }).fill('Northwind Traders')
  await page.getByLabel('Email', { exact: true }).fill(`accounts.${stamp}@northwind.test`)
  await page.getByRole('button', { name: 'Add customer' }).click()
  await page.getByRole('link', { name: 'New invoice' }).click()
  await expect(page.getByRole('heading', { name: 'New invoice' })).toBeVisible()
  await page.getByLabel('Issue date').fill(isoDaysAgo(35))
  await page.getByLabel(/^Due date/).fill(isoDaysAgo(5))
  await page.getByLabel('Line 1 description').fill('Design work')
  await page.getByLabel('Line 1 price').fill('1000')
  await page.getByRole('button', { name: 'Save and issue' }).click()
  await expect(page.getByRole('heading', { name: 'Invoice INV-00001' })).toBeVisible()
  const invoiceUrl = page.url()

  // Email it.
  await page.getByRole('button', { name: 'Send' }).click()
  await expect(page.getByLabel('To', { exact: true })).toHaveValue(`accounts.${stamp}@northwind.test`)
  await page.getByLabel('Message', { exact: true }).fill('Thanks for working with us.')
  await page.getByRole('button', { name: 'Send invoice' }).click()
  await expect(page.getByRole('region', { name: 'Emails' })).toContainText('Not sent (kept in Sent emails)')

  // The customer opens the link in their own browser and downloads the PDF.
  const link = await linkFromMailbox(page, `Invoice INV-00001 from Acme ${stamp}`)
  const customer = await (await browser.newContext()).newPage()
  await customer.goto(link)
  await expect(customer.getByRole('heading', { name: 'INV-00001' })).toBeVisible()
  await expect(customer.getByText(`Invoice from Acme ${stamp}`)).toBeVisible()
  const download = customer.waitForEvent('download')
  await customer.getByRole('button', { name: 'Download PDF' }).click()
  expect((await download).suggestedFilename()).toBe('INV-00001.pdf')

  // Turning the links off stops that link working.
  await page.goto(invoiceUrl)
  await page.getByRole('button', { name: 'Share link' }).click()
  await page.getByRole('button', { name: 'Turn off all links' }).click()
  await expect(page.getByText('Turned off 1 link(s).')).toBeVisible()
  await customer.reload()
  await expect(customer.getByText(/This link doesn’t work/)).toBeVisible()

  // A reminder schedule: one day after the due date, asking first.
  await page.goto('/settings/reminders')
  await page.getByRole('button', { name: 'Use a suggested schedule' }).click()
  await page.getByRole('button', { name: 'Save schedule' }).click()
  await expect(page.getByText('Saved.')).toBeVisible()

  // The scheduler's signed call runs the daily check.
  const ts = Math.floor(Date.now() / 1000)
  const signature = createHmac('sha256', 'e2e-job-secret').update(`daily.${ts}`).digest('hex')
  const job = await page.request.post('/api/v1/internal/jobs/daily', {
    headers: { 'X-Job-Timestamp': String(ts), 'X-Job-Signature': signature },
  })
  expect(job.status()).toBe(200)

  // The reminder waits under Follow-ups; sending it emails the customer.
  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Follow-ups' }).click()
  const reminders = page.getByRole('region', { name: 'Reminders to send' })
  await expect(reminders).toContainText('INV-00001')
  await expect(page.getByRole('region', { name: 'Overdue invoices' })).toContainText('5 days overdue')
  await reminders.getByRole('button', { name: 'Send' }).click()
  await expect(reminders).toContainText('Nothing waiting')
  await linkFromMailbox(page, 'Overdue: invoice INV-00001')
})

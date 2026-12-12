import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { accountantMe, mockApi, ownerMe, renderRoute } from '../../test/render.jsx'

describe('reminder schedule', () => {
  it('offers a suggested schedule and saves days before and after the due date', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/reminder-settings': { autoSend: false, rules: [], suggested: [-3, 1, 7] },
      'PUT /api/v1/reminder-settings': (body) => ({ ...body, suggested: [-3, 1, 7] }),
    })
    renderRoute('/settings/reminders')
    await userEvent.click(await screen.findByRole('button', { name: 'Use a suggested schedule' }))
    expect(screen.getByLabelText('Reminder 1: before or after')).toHaveValue('before')
    await userEvent.click(screen.getByLabelText(/Send automatically/))
    await userEvent.click(screen.getByRole('button', { name: 'Save schedule' }))

    await waitFor(() => expect(calls.some((c) => c.key === 'PUT /api/v1/reminder-settings')).toBe(true))
    expect(calls.find((c) => c.key === 'PUT /api/v1/reminder-settings').body).toEqual({
      autoSend: true,
      rules: [
        { offsetDays: -3, enabled: true },
        { offsetDays: 1, enabled: true },
        { offsetDays: 7, enabled: true },
      ],
    })
  })

  it('refuses the same day twice', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/reminder-settings': {
        autoSend: false,
        rules: [{ offsetDays: 7, enabled: true }],
        suggested: [],
      },
    })
    renderRoute('/settings/reminders')
    await userEvent.click(await screen.findByRole('button', { name: 'Add a reminder day' }))
    await userEvent.click(screen.getByRole('button', { name: 'Save schedule' }))
    expect(await screen.findByText('Each reminder day can appear only once.')).toBeInTheDocument()
    expect(calls.some((c) => c.key.startsWith('PUT'))).toBe(false)
  })

  it('is read-only for roles that can’t change it', async () => {
    mockApi({
      'GET /api/v1/auth/me': accountantMe,
      'GET /api/v1/reminder-settings': { autoSend: false, rules: [{ offsetDays: 1, enabled: true }], suggested: [] },
    })
    renderRoute('/settings/reminders')
    expect(await screen.findByLabelText('Reminder 1: number of days')).toBeDisabled()
    expect(screen.queryByRole('button', { name: 'Save schedule' })).not.toBeInTheDocument()
  })
})

describe('follow-ups', () => {
  it('shows a waiting reminder’s email and sends it', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/work-queue': {
        canSend: true,
        pending: [
          {
            id: 'r1',
            invoiceId: 'i1',
            number: 'INV-00007',
            customer: 'Northwind',
            email: 'accounts@northwind.test',
            currency: 'INR',
            balance: '1000.00',
            offsetDays: 7,
            subject: 'Overdue: invoice INV-00007 from Acme',
            body: 'Hello Northwind, this is a friendly reminder.',
          },
        ],
        overdue: [],
      },
      'POST /api/v1/reminders/r1/send': null,
    })
    renderRoute('/follow-ups')
    expect(await screen.findByText(/7 days after the due date/)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Read email' }))
    expect(screen.getByText('Hello Northwind, this is a friendly reminder.')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Send' }))
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/v1/reminders/r1/send')).toBe(true))
  })
})

describe('customer invoice link', () => {
  it('shows the invoice to the customer without signing in', async () => {
    mockApi({
      'POST /api/v1/portal/invoice': {
        number: 'INV-00001',
        status: 'ISSUED',
        displayStatus: 'ISSUED',
        currency: 'INR',
        issueDate: '2026-12-01',
        dueDate: '2026-12-31',
        reference: null,
        notes: null,
        lines: [],
        subtotal: '1000.00',
        discountTotal: '0.00',
        taxSummary: [],
        total: '1000.00',
        amountPaid: '0.00',
        amountCredited: '0.00',
        balance: '1000.00',
        seller: { name: 'Acme Studio', address: [] },
        buyer: { name: 'Northwind', address: [] },
      },
      'GET /api/v1/status': {},
    })
    document.cookie = 'XSRF-TOKEN=t; path=/'
    renderRoute('/view#token=abc123abc123')
    expect(await screen.findByRole('heading', { name: 'INV-00001' })).toBeInTheDocument()
    expect(screen.getByText('Invoice from Acme Studio')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Download PDF' })).toBeInTheDocument()
  })

  it('explains a link that no longer works', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    mockApi({ 'POST /api/v1/portal/invoice': new Response(null, { status: 404 }) })
    renderRoute('/view#token=expired-token')
    expect(await screen.findByText(/This link doesn’t work/)).toBeInTheDocument()
  })
})

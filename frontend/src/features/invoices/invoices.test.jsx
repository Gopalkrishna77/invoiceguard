import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { addDays, formatMoney, todayIso } from '../../lib/money.js'
import { mockApi, ownerMe, renderRoute } from '../../test/render.jsx'

const customers = {
  items: [{ id: 'c1', displayName: 'Northwind Traders', currency: 'INR', archived: false }],
  totalItems: 1,
  totalPages: 1,
}
const gst = { id: 't1', name: 'GST 18%', components: [], totalRate: '18.0000', archived: false }
const customer = { id: 'c1', displayName: 'Northwind Traders', effectivePaymentTermsDays: 15 }

function editorHandlers(extra = {}) {
  return {
    'GET /api/v1/auth/me': ownerMe,
    'GET /api/v1/customers?size=100&sort=name': customers,
    'GET /api/v1/tax-codes': [gst],
    'GET /api/v1/customers/c1': customer,
    'POST /api/v1/invoices/preview': (body) => ({
      currency: 'INR',
      lines: body.lines.map(() => ({ net: '899.99', total: '1061.99' })),
      subtotal: '999.99',
      discountTotal: '100.00',
      taxSummary: [
        { name: 'CGST', rate: '9.0000', taxableAmount: '899.99', amount: '81.00' },
        { name: 'SGST', rate: '9.0000', taxableAmount: '899.99', amount: '81.00' },
      ],
      taxTotal: '162.00',
      total: '1061.99',
    }),
    ...extra,
  }
}

async function fillFirstLine() {
  await userEvent.type(screen.getByLabelText('Line 1 description'), 'Design work')
  await userEvent.clear(screen.getByLabelText('Line 1 quantity'))
  await userEvent.type(screen.getByLabelText('Line 1 quantity'), '3')
  await userEvent.type(screen.getByLabelText('Line 1 price'), '333.33')
  await userEvent.type(screen.getByLabelText('Line 1 discount'), '10')
  await userEvent.selectOptions(screen.getByLabelText('Line 1 tax'), 't1')
}

describe('invoice editor', () => {
  it('shows the server’s totals as you type and dates the invoice from the customer’s terms', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi(editorHandlers())
    renderRoute('/invoices/new?customer=c1')

    expect(await screen.findByLabelText('Customer')).toHaveValue('c1')
    await waitFor(() => expect(screen.getByLabelText(/^Due date/)).toHaveValue(addDays(todayIso(), 15)))
    expect(screen.getByText('15 days after issue')).toBeInTheDocument()

    await fillFirstLine()
    expect(await screen.findByText(formatMoney('1061.99', 'INR'))).toBeInTheDocument()
    expect(screen.getByLabelText('Line 1 amount')).toHaveTextContent(formatMoney('899.99', 'INR'))
    expect(screen.getByText('CGST 9%')).toBeInTheDocument()
    const preview = calls.filter((c) => c.key === 'POST /api/v1/invoices/preview').at(-1)
    expect(preview.body).toEqual({
      customerId: 'c1',
      lines: [{ quantity: '3', unitPrice: '333.33', discountPercent: '10', taxCodeId: 't1' }],
    })
  })

  it('sends amounts as typed strings and empty choices as nothing', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi(
      editorHandlers({
        'POST /api/v1/invoices': { id: 'i1' },
        'GET /api/v1/invoices/i1': { id: 'i1' },
      }),
    )
    renderRoute('/invoices/new?customer=c1')
    await screen.findByLabelText('Customer')
    await userEvent.type(screen.getByLabelText('Line 1 description'), 'Hosting')
    await userEvent.type(screen.getByLabelText('Line 1 price'), '0.10')
    await userEvent.click(screen.getByRole('button', { name: 'Save draft' }))

    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/v1/invoices')).toBe(true))
    const body = calls.find((c) => c.key === 'POST /api/v1/invoices').body
    expect(body.lines).toEqual([
      { description: 'Hosting', quantity: '1', unitPrice: '0.10', discountPercent: null, taxCodeId: null },
    ])
    expect(body.customerId).toBe('c1')
  })

  it('catches mistakes before saving', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi(editorHandlers())
    renderRoute('/invoices/new?customer=c1')
    await screen.findByLabelText('Customer')
    await userEvent.clear(screen.getByLabelText(/^Due date/))
    await userEvent.type(screen.getByLabelText(/^Due date/), '2020-01-01')
    await userEvent.type(screen.getByLabelText('Line 1 price'), '12.345678')
    await userEvent.click(screen.getByRole('button', { name: 'Save draft' }))

    expect(await screen.findByText('The due date can’t be before the issue date.')).toBeInTheDocument()
    expect(screen.getByText('Describe the work.')).toBeInTheDocument()
    expect(screen.getByText('Use a price, up to 4 decimals.')).toBeInTheDocument()
    expect(calls.some((c) => c.key === 'POST /api/v1/invoices')).toBe(false)
  })
})

const issued = {
  id: 'i1',
  number: 'INV-00001',
  status: 'ISSUED',
  displayStatus: 'OVERDUE',
  customer: { id: 'c1', name: 'Northwind Traders' },
  currency: 'INR',
  issueDate: '2026-11-01',
  dueDate: '2026-11-16',
  reference: 'PO-77',
  notes: null,
  lines: [
    {
      description: 'Design work',
      quantity: '3.0000',
      unitPrice: '333.3300',
      discountPercent: '10.0000',
      taxCodeName: 'GST 18%',
      net: '899.99',
      total: '1061.99',
      taxes: [],
    },
  ],
  subtotal: '999.99',
  discountTotal: '100.00',
  taxSummary: [],
  taxTotal: '162.00',
  total: '1061.99',
  amountPaid: '0.00',
  amountCredited: '0.00',
  balance: '1061.99',
  payments: [],
  creditNotes: [],
  deliveries: [],
  seller: { name: 'Acme Studio', address: ['Hyderabad'] },
  buyer: { name: 'Northwind Traders', address: ['Pune'], email: 'accounts@northwind.test' },
  actions: {
    edit: false,
    issue: false,
    voidInvoice: true,
    writeOff: true,
    recordPayment: true,
    creditNote: true,
    send: true,
  },
}

describe('invoice page', () => {
  it('shows an issued invoice with its overdue warning, and needs a reason to void it', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/invoices/i1': issued,
      'GET /api/v1/audit-events?targetId=i1&size=50': { items: [] },
      'POST /api/v1/invoices/i1/void': {
        ...issued,
        status: 'VOID',
        displayStatus: 'VOID',
        voidReason: 'Wrong customer',
      },
    })
    renderRoute('/invoices/i1')

    expect(await screen.findByRole('heading', { name: 'Invoice INV-00001' })).toBeInTheDocument()
    expect(screen.getByText(/Overdue by \d+ days/)).toBeInTheDocument()
    expect(screen.queryByRole('link', { name: /Edit/ })).not.toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'PDF' })).toHaveAttribute('href', '/api/v1/invoices/i1/pdf')

    await userEvent.click(screen.getByRole('button', { name: 'Void' }))
    await userEvent.click(screen.getByRole('button', { name: 'Void invoice' }))
    expect(await screen.findByText('Give a reason. It is kept in the history.')).toBeInTheDocument()
    expect(calls.some((c) => c.key.endsWith('/void'))).toBe(false)

    await userEvent.type(screen.getByLabelText('Reason'), 'Wrong customer')
    await userEvent.click(screen.getByRole('button', { name: 'Void invoice' }))
    await waitFor(() => expect(calls.find((c) => c.key.endsWith('/void'))?.body).toEqual({ reason: 'Wrong customer' }))
  })
})

describe('money formatting', () => {
  it('formats server strings without changing them', () => {
    expect(formatMoney('1061.99', 'INR')).toMatch(/1,061\.99/)
    expect(formatMoney('0.30', 'USD')).toMatch(/0\.30/)
    expect(formatMoney(null, 'INR')).toBe('—')
  })
})

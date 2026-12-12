import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { mockApi, ownerMe, problem, renderRoute } from '../../test/render.jsx'

const customers = {
  items: [{ id: 'c1', displayName: 'Northwind Traders', currency: 'INR', archived: false }],
  totalItems: 1,
  totalPages: 1,
}
const open = {
  items: [
    {
      id: 'i2',
      number: 'INV-00002',
      currency: 'INR',
      dueDate: '2026-12-20',
      balance: '800.00',
      displayStatus: 'ISSUED',
    },
    {
      id: 'i1',
      number: 'INV-00001',
      currency: 'INR',
      dueDate: '2026-11-15',
      balance: '1000.00',
      displayStatus: 'OVERDUE',
    },
  ],
  totalItems: 2,
  totalPages: 1,
}

function handlers(extra = {}) {
  return {
    'GET /api/v1/auth/me': ownerMe,
    'GET /api/v1/customers?size=100&sort=name': customers,
    'GET /api/v1/invoices?customerId=c1&status=OUTSTANDING&size=100': open,
    ...extra,
  }
}

describe('recording a payment', () => {
  it('spreads the money over the oldest invoices first and keeps the rest as credit', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi(handlers({ 'POST /api/v1/payments': { id: 'p1' }, 'GET /api/v1/payments/p1': { id: 'p1' } }))
    renderRoute('/payments/new?customer=c1')

    await userEvent.type(await screen.findByLabelText(/^Amount received/), '1500')
    await userEvent.click(await screen.findByRole('button', { name: 'Apply oldest first' }))
    expect(screen.getByLabelText('Amount for INV-00001')).toHaveValue('1000.00')
    expect(screen.getByLabelText('Amount for INV-00002')).toHaveValue('500.00')
    expect(screen.getByText(/left as credit/)).toHaveTextContent('0.00')

    await userEvent.click(screen.getByRole('button', { name: 'Record payment' }))
    await waitFor(() => expect(calls.some((c) => c.key === 'POST /api/v1/payments')).toBe(true))
    const body = calls.find((c) => c.key === 'POST /api/v1/payments').body
    expect(body.amount).toBe('1500')
    expect(body.method).toBe('BANK_TRANSFER')
    expect(body.allocations).toEqual([
      { invoiceId: 'i1', amount: '1000.00' },
      { invoiceId: 'i2', amount: '500.00' },
    ])
    expect(body.idempotencyKey).toMatch(/^[0-9a-f-]{36}$/)
  })

  it('warns when more is applied than was paid', async () => {
    mockApi(handlers())
    renderRoute('/payments/new?customer=c1')
    await userEvent.type(await screen.findByLabelText(/^Amount received/), '100')
    await userEvent.type(await screen.findByLabelText('Amount for INV-00001'), '150')
    expect(screen.getByText(/more than was paid/)).toHaveTextContent('50.00')
  })

  it('sends the same key when retrying, so a payment is never recorded twice', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    let attempts = 0
    const calls = mockApi(
      handlers({
        'POST /api/v1/payments': () => {
          attempts += 1
          return attempts === 1 ? problem(503, 'Something went wrong on our side.') : { id: 'p1' }
        },
        'GET /api/v1/payments/p1': { id: 'p1' },
      }),
    )
    renderRoute('/payments/new?customer=c1')
    await userEvent.type(await screen.findByLabelText(/^Amount received/), '250')
    await userEvent.click(screen.getByRole('button', { name: 'Record payment' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Something went wrong')
    await userEvent.click(screen.getByRole('button', { name: 'Record payment' }))

    await waitFor(() => expect(calls.filter((c) => c.key === 'POST /api/v1/payments')).toHaveLength(2))
    const [first, second] = calls.filter((c) => c.key === 'POST /api/v1/payments')
    expect(second.body.idempotencyKey).toBe(first.body.idempotencyKey)
  })

  it('checks the amount before sending', async () => {
    const calls = mockApi(handlers())
    renderRoute('/payments/new?customer=c1')
    await userEvent.type(await screen.findByLabelText(/^Amount received/), '10.005')
    await userEvent.click(screen.getByRole('button', { name: 'Record payment' }))
    expect(await screen.findByText(/at most 2 decimals/)).toBeInTheDocument()
    expect(calls.some((c) => c.key === 'POST /api/v1/payments')).toBe(false)
  })
})

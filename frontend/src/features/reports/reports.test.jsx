import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { compact, niceMax } from '../../components/charts.jsx'
import { formatMoney } from '../../lib/money.js'
import { dashboardHandlers, mockApi, ownerMe, renderRoute } from '../../test/render.jsx'

const months = Array.from({ length: 12 }, (_, i) => ({
  month: `2026-${String(i + 1).padStart(2, '0')}`,
  invoiced: i === 11 ? '45000.00' : '0.00',
  collected: i === 11 ? '12000.00' : '0.00',
}))
const buckets = (current, late) => ({
  current,
  days1to30: late,
  days31to60: '0.00',
  days61to90: '0.00',
  over90: '0.00',
  total: String(Number(current) + Number(late)) + '.00',
})
const aging = {
  asOf: '2026-12-17',
  currencies: [
    {
      currency: 'INR',
      totals: buckets('30000', '15000'),
      customers: [{ customerId: 'c1', customer: 'Contoso Retail', buckets: buckets('30000', '15000') }],
    },
  ],
}

describe('chart helpers', () => {
  it('rounds axis tops to clean numbers and shortens big ones', () => {
    expect(niceMax(43_000)).toBe(50_000)
    expect(niceMax(1_200)).toBe(1_200)
    expect(niceMax(1_300)).toBe(1_500)
    expect(niceMax(0)).toBe(1)
    expect(compact(2_000)).toBe('2,000')
    expect(compact(25_000)).toMatch(/25K/)
  })
})

describe('dashboard', () => {
  it('shows the headline figures, the monthly chart and its table view', async () => {
    mockApi({
      ...dashboardHandlers,
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/reports/summary': {
        asOf: '2026-12-17',
        averageDaysToPay: 12,
        paidInvoicesMeasured: 1,
        currencies: [
          {
            currency: 'INR',
            outstanding: '45000.00',
            overdue: '15000.00',
            dueSoon: '30000.00',
            collectedThisMonth: '12000.00',
            invoicedThisMonth: '45000.00',
            unusedCredit: '0.00',
            openInvoices: 2,
            overdueInvoices: 1,
          },
          {
            currency: 'USD',
            outstanding: '100.00',
            overdue: '0.00',
            dueSoon: '0.00',
            collectedThisMonth: '0.00',
            invoicedThisMonth: '0.00',
            unusedCredit: '0.00',
            openInvoices: 1,
            overdueInvoices: 0,
          },
        ],
      },
      'GET /api/v1/reports/trend?months=12': { asOf: '2026-12-17', currencies: [{ currency: 'INR', months }] },
      'GET /api/v1/reports/aging': aging,
    })
    renderRoute('/')

    const figures = await screen.findByRole('region', { name: 'Key figures' })
    expect(figures).toHaveTextContent(formatMoney('45000.00', 'INR'))
    expect(figures).toHaveTextContent('Paid in 12 days on average')
    expect(screen.getByText(/Also owed in other currencies/)).toHaveTextContent(formatMoney('100.00', 'USD'))
    expect(screen.getByRole('img', { name: /Invoiced and collected/ })).toBeInTheDocument()

    await userEvent.click(screen.getAllByRole('button', { name: 'Show as table' })[0])
    expect(screen.getByRole('cell', { name: formatMoney('12000.00', 'INR') })).toBeInTheDocument()
    expect(screen.getByText('Contoso Retail')).toBeInTheDocument()
  })
})

describe('reports page', () => {
  it('lists aging by customer and offers CSV downloads', async () => {
    mockApi({ 'GET /api/v1/auth/me': ownerMe, 'GET /api/v1/reports/aging': aging })
    renderRoute('/reports')
    expect(await screen.findByRole('rowheader', { name: 'Contoso Retail' })).toBeInTheDocument()
    expect(screen.getAllByText(formatMoney('15000.00', 'INR')).length).toBeGreaterThan(0)
    expect(screen.getByRole('link', { name: 'Aging CSV' })).toHaveAttribute('href', '/api/v1/exports/aging.csv')
    await userEvent.type(screen.getByLabelText('Invoices issued from'), '2026-04-01')
    expect(screen.getByRole('link', { name: 'Invoices CSV' })).toHaveAttribute(
      'href',
      '/api/v1/exports/invoices.csv?from=2026-04-01',
    )
  })
})

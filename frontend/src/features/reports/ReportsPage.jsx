import { useQuery } from '@tanstack/react-query'
import { Download } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router'

import { Alert, Card, InlineLoader, PageHeader, TextField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatIsoDate, formatMoney } from '../../lib/money.js'

const BUCKETS = [
  ['current', 'Not yet due'],
  ['days1to30', '1–30'],
  ['days31to60', '31–60'],
  ['days61to90', '61–90'],
  ['over90', '90+'],
]

export function ReportsPage() {
  const aging = useQuery({ queryKey: ['reports', 'aging'], queryFn: () => api('/api/v1/reports/aging') })
  const [currency, setCurrency] = useState(null)
  const currencies = aging.data?.currencies ?? []
  const shown = currencies.find((c) => c.currency === currency) ?? currencies[0]

  return (
    <>
      <PageHeader title="Reports" description="Who owes what, for how long, and files to take elsewhere." />
      <div className="space-y-6">
        <Card
          title="Aging by customer"
          description={
            aging.data && `As of ${formatIsoDate(aging.data.asOf)}. Days are counted past each invoice’s due date.`
          }
          actions={
            currencies.length > 1 && (
              <div
                role="group"
                aria-label="Currency"
                className="inline-flex rounded-lg border border-line p-0.5 text-sm"
              >
                {currencies.map((c) => (
                  <button
                    key={c.currency}
                    type="button"
                    aria-pressed={c === shown}
                    onClick={() => setCurrency(c.currency)}
                    className={`cursor-pointer rounded-md px-3 py-1 ${c === shown ? 'bg-brand/10 font-medium text-brand' : 'text-ink-soft'}`}
                  >
                    {c.currency}
                  </button>
                ))}
              </div>
            )
          }
        >
          {aging.isPending && <InlineLoader />}
          {aging.isError && <Alert tone="error">{aging.error.message}</Alert>}
          {aging.isSuccess && !shown && <p className="text-ink-soft">Nothing is owed right now.</p>}
          {shown && <AgingTable aging={shown} />}
        </Card>

        <Exports />

        <Card title="What the figures mean">
          <dl className="grid gap-x-8 gap-y-3 text-sm sm:grid-cols-2">
            {[
              [
                'Owed',
                'The total of issued invoices less payments and credit notes. Voided and written-off invoices owe nothing.',
              ],
              ['Overdue', 'The part owed on invoices whose due date has passed, in your organisation’s time zone.'],
              [
                'Collected',
                'Payments received in the period, including money not yet applied to an invoice. Reversed payments don’t count.',
              ],
              ['Invoiced', 'The totals of invoices issued in the period, except voided ones.'],
              [
                'Average days to pay',
                'For invoices fully paid in the last 90 days: the days from issue to the payment that settled them.',
              ],
              [
                'Currencies',
                'Amounts in different currencies are always shown separately and never converted or added together.',
              ],
            ].map(([term, meaning]) => (
              <div key={term}>
                <dt className="font-medium">{term}</dt>
                <dd className="text-ink-soft">{meaning}</dd>
              </div>
            ))}
          </dl>
        </Card>
      </div>
    </>
  )
}

function AgingTable({ aging }) {
  const money = (v) => (Number(v) === 0 ? '—' : formatMoney(v, aging.currency))
  return (
    <div className="-mx-5 overflow-x-auto">
      <table className="w-full min-w-[44rem] text-sm">
        <thead>
          <tr className="border-b border-line text-left text-xs tracking-wide text-ink-soft uppercase">
            <th scope="col" className="px-5 py-2 font-medium">
              Customer
            </th>
            {BUCKETS.map(([, label]) => (
              <th key={label} scope="col" className="px-3 py-2 text-right font-medium">
                {label}
              </th>
            ))}
            <th scope="col" className="px-5 py-2 text-right font-medium">
              Total
            </th>
          </tr>
        </thead>
        <tbody>
          {aging.customers.map((c) => (
            <tr key={c.customerId} className="border-b border-line">
              <th scope="row" className="px-5 py-2.5 text-left font-normal">
                <Link to={`/customers/${c.customerId}`} className="underline">
                  {c.customer}
                </Link>
              </th>
              {BUCKETS.map(([key]) => (
                <td
                  key={key}
                  className={`px-3 py-2.5 text-right tabular-nums ${key === 'over90' && Number(c.buckets[key]) > 0 ? 'text-bad' : ''}`}
                >
                  {money(c.buckets[key])}
                </td>
              ))}
              <td className="px-5 py-2.5 text-right font-medium tabular-nums">{money(c.buckets.total)}</td>
            </tr>
          ))}
        </tbody>
        <tfoot>
          <tr className="font-semibold">
            <th scope="row" className="px-5 py-2.5 text-left">
              Total
            </th>
            {BUCKETS.map(([key]) => (
              <td key={key} className="px-3 py-2.5 text-right tabular-nums">
                {money(aging.totals[key])}
              </td>
            ))}
            <td className="px-5 py-2.5 text-right tabular-nums">{money(aging.totals.total)}</td>
          </tr>
        </tfoot>
      </table>
    </div>
  )
}

function Exports() {
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const invoiceQuery = new URLSearchParams(Object.entries({ from, to }).filter(([, v]) => v)).toString()
  const link =
    'inline-flex min-h-10 items-center gap-2 rounded-lg border border-line bg-surface px-4 text-sm font-medium hover:bg-ground'
  return (
    <Card
      title="Download as CSV"
      description="Opens in Excel or Google Sheets. Every download is recorded in the audit log."
    >
      <div className="space-y-5">
        <div className="flex flex-wrap items-end gap-3">
          <TextField label="Invoices issued from" type="date" value={from} onChange={(e) => setFrom(e.target.value)} />
          <TextField label="to" type="date" value={to} onChange={(e) => setTo(e.target.value)} />
          <a className={link} href={`/api/v1/exports/invoices.csv${invoiceQuery ? `?${invoiceQuery}` : ''}`} download>
            <Download aria-hidden="true" className="size-4" /> Invoices CSV
          </a>
        </div>
        <div className="flex flex-wrap gap-3">
          <a className={link} href="/api/v1/exports/aging.csv" download>
            <Download aria-hidden="true" className="size-4" /> Aging CSV
          </a>
          <a className={link} href="/api/v1/exports/payments.csv" download>
            <Download aria-hidden="true" className="size-4" /> Payments CSV
          </a>
        </div>
      </div>
    </Card>
  )
}

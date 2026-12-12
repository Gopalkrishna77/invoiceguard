import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Plus, Search, Wallet } from 'lucide-react'
import { useDeferredValue, useState } from 'react'
import { Link } from 'react-router'

import { Alert, Badge, Button, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatIsoDate, formatMoney } from '../../lib/money.js'
import { can, useMe } from '../auth/session.js'
import { METHODS } from './labels.js'

export function PaymentsPage() {
  const { data: me } = useMe()
  const [query, setQuery] = useState('')
  const [withCredit, setWithCredit] = useState(false)
  const [page, setPage] = useState(0)
  const search = useDeferredValue(query.trim())
  const payments = useQuery({
    queryKey: ['payments', { search, withCredit, page }],
    queryFn: () => api(`/api/v1/payments?${new URLSearchParams({ q: search, withCredit, page, size: 25 })}`),
    placeholderData: keepPreviousData,
  })

  const record = can(me, 'RECORD_PAYMENTS') && (
    <Link
      to="/payments/new"
      className="inline-flex min-h-10 items-center gap-2 rounded-lg bg-brand px-4 text-sm font-medium text-on-brand hover:opacity-90"
    >
      <Plus aria-hidden="true" className="size-4" />
      Record payment
    </Link>
  )

  return (
    <>
      <PageHeader title="Payments" description="Money received, and what it paid." actions={record} />
      <Card>
        <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
          <div className="relative w-full sm:max-w-xs">
            <Search
              aria-hidden="true"
              className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-ink-soft"
            />
            <input
              type="search"
              aria-label="Search payments"
              placeholder="Search by reference or customer"
              value={query}
              onChange={(e) => {
                setQuery(e.target.value)
                setPage(0)
              }}
              className="h-10 w-full rounded-lg border border-line bg-surface pr-3 pl-9 text-sm"
            />
          </div>
          <label className="flex cursor-pointer items-center gap-2 text-sm text-ink-soft">
            <input
              type="checkbox"
              checked={withCredit}
              onChange={(e) => {
                setWithCredit(e.target.checked)
                setPage(0)
              }}
            />
            Only with unused credit
          </label>
        </div>

        {payments.isPending && <InlineLoader />}
        {payments.isError && <Alert tone="error">{payments.error.message}</Alert>}
        {payments.isSuccess && payments.data.items.length === 0 && (
          <EmptyState
            icon={Wallet}
            title={search || withCredit ? 'No payments match' : 'No payments yet'}
            action={!search && !withCredit && record}
          />
        )}
        {payments.isSuccess && payments.data.items.length > 0 && (
          <>
            <ul className="-mx-5 divide-y divide-line border-y border-line">
              {payments.data.items.map((p) => (
                <li key={p.id}>
                  <Link
                    to={`/payments/${p.id}`}
                    className="grid grid-cols-[minmax(0,1fr)_auto] gap-x-4 gap-y-1 px-5 py-3 hover:bg-ground sm:grid-cols-[7rem_minmax(0,1fr)_9rem_9rem_8rem] sm:items-center"
                  >
                    <span className="text-sm text-ink-soft">{formatIsoDate(p.receivedOn)}</span>
                    <span className="order-first col-span-2 truncate font-medium sm:order-none sm:col-span-1">
                      {p.customer.name}
                    </span>
                    <span className="truncate text-sm text-ink-soft">
                      {METHODS[p.method]}
                      {p.reference && ` · ${p.reference}`}
                    </span>
                    <span className="text-right font-medium tabular-nums sm:text-right">
                      {formatMoney(p.amount, p.currency)}
                    </span>
                    <span className="flex justify-end">
                      {p.status === 'REVERSED' ? (
                        <Badge tone="bad">Reversed</Badge>
                      ) : Number(p.unallocated) > 0 ? (
                        <Badge tone="wait">{formatMoney(p.unallocated, p.currency)} credit</Badge>
                      ) : (
                        <Badge tone="good">Applied</Badge>
                      )}
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
            {payments.data.totalPages > 1 && (
              <nav aria-label="Pages" className="mt-4 flex items-center justify-end gap-3">
                <Button variant="secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>
                  Previous
                </Button>
                <span className="text-sm text-ink-soft">
                  Page {page + 1} of {payments.data.totalPages}
                </span>
                <Button
                  variant="secondary"
                  disabled={page + 1 >= payments.data.totalPages}
                  onClick={() => setPage(page + 1)}
                >
                  Next
                </Button>
              </nav>
            )}
          </>
        )}
      </Card>
    </>
  )
}

import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { FileText, Plus, Search } from 'lucide-react'
import { useDeferredValue, useState } from 'react'
import { Link } from 'react-router'

import { Alert, Button, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatIsoDate, formatMoney } from '../../lib/money.js'
import { can, useMe } from '../auth/session.js'
import { InvoiceStatus } from './status.jsx'

const FILTERS = [
  ['ALL', 'All'],
  ['DRAFT', 'Drafts'],
  ['OUTSTANDING', 'Awaiting payment'],
  ['OVERDUE', 'Overdue'],
  ['PAID', 'Paid'],
  ['VOID', 'Void'],
  ['WRITTEN_OFF', 'Written off'],
]
const PAGE_SIZE = 25

export function InvoicesPage() {
  const { data: me } = useMe()
  const [query, setQuery] = useState('')
  const [status, setStatus] = useState('ALL')
  const [page, setPage] = useState(0)
  const search = useDeferredValue(query.trim())

  const invoices = useQuery({
    queryKey: ['invoices', { search, status, page }],
    queryFn: () => api(`/api/v1/invoices?${new URLSearchParams({ q: search, status, page, size: PAGE_SIZE })}`),
    placeholderData: keepPreviousData,
  })

  const newInvoice = can(me, 'EDIT_DRAFT_INVOICES') && (
    <Link
      to="/invoices/new"
      className="inline-flex min-h-10 items-center gap-2 rounded-lg bg-brand px-4 text-sm font-medium text-on-brand hover:opacity-90"
    >
      <Plus aria-hidden="true" className="size-4" />
      New invoice
    </Link>
  )

  return (
    <>
      <PageHeader title="Invoices" description="Drafts, sent invoices and what is still owed." actions={newInvoice} />
      <Card>
        <div className="mb-4 flex flex-wrap items-center gap-3">
          <div className="relative w-full sm:max-w-xs">
            <Search
              aria-hidden="true"
              className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-ink-soft"
            />
            <input
              type="search"
              aria-label="Search invoices"
              placeholder="Search by number or customer"
              value={query}
              onChange={(e) => {
                setQuery(e.target.value)
                setPage(0)
              }}
              className="h-10 w-full rounded-lg border border-line bg-surface pr-3 pl-9 text-sm"
            />
          </div>
          <div role="group" aria-label="Show" className="flex flex-wrap gap-1 text-sm">
            {FILTERS.map(([value, label]) => (
              <button
                key={value}
                type="button"
                aria-pressed={status === value}
                onClick={() => {
                  setStatus(value)
                  setPage(0)
                }}
                className={`cursor-pointer rounded-md px-3 py-1.5 ${status === value ? 'bg-brand/10 font-medium text-brand' : 'text-ink-soft hover:bg-ground'}`}
              >
                {label}
              </button>
            ))}
          </div>
        </div>

        {invoices.isPending && <InlineLoader />}
        {invoices.isError && <Alert tone="error">{invoices.error.message}</Alert>}
        {invoices.isSuccess && invoices.data.items.length === 0 && (
          <EmptyState
            icon={FileText}
            title={search || status !== 'ALL' ? 'No invoices match' : 'No invoices yet'}
            action={!search && status === 'ALL' && newInvoice}
          >
            {!search && status === 'ALL' && 'Create a draft, check the totals, then issue it.'}
          </EmptyState>
        )}
        {invoices.isSuccess && invoices.data.items.length > 0 && (
          <>
            <div className="-mx-5 hidden border-y border-line bg-ground px-5 py-2 text-xs font-medium tracking-wide text-ink-soft uppercase sm:grid sm:grid-cols-[8rem_minmax(0,1fr)_7rem_7rem_8rem_9rem] sm:gap-4">
              <span>Number</span>
              <span>Customer</span>
              <span>Issued</span>
              <span>Due</span>
              <span className="text-right">Total</span>
              <span>Status</span>
            </div>
            <ul className="-mx-5 divide-y divide-line border-b border-line" aria-busy={invoices.isFetching}>
              {invoices.data.items.map((i) => (
                <li key={i.id}>
                  <Link
                    to={`/invoices/${i.id}`}
                    className="grid grid-cols-[minmax(0,1fr)_auto] gap-x-4 gap-y-1 px-5 py-3 hover:bg-ground sm:grid-cols-[8rem_minmax(0,1fr)_7rem_7rem_8rem_9rem] sm:items-center"
                  >
                    <span className="font-medium tabular-nums">{i.number ?? 'Draft'}</span>
                    <span className="order-3 col-span-2 truncate text-sm sm:order-none sm:col-span-1 sm:text-base">
                      {i.customer.name}
                    </span>
                    <span className="hidden text-sm text-ink-soft sm:block">{formatIsoDate(i.issueDate)}</span>
                    <span className="hidden text-sm text-ink-soft sm:block">{formatIsoDate(i.dueDate)}</span>
                    <span className="text-right tabular-nums">
                      <span className="block font-medium">{formatMoney(i.total, i.currency)}</span>
                      {i.status === 'ISSUED' && i.balance !== i.total && Number(i.balance) > 0 && (
                        <span className="block text-xs text-ink-soft">{formatMoney(i.balance, i.currency)} owed</span>
                      )}
                    </span>
                    <span className="order-4 sm:order-none">
                      <InvoiceStatus status={i.displayStatus} />
                    </span>
                  </Link>
                </li>
              ))}
            </ul>
            <nav aria-label="Pages" className="mt-4 flex flex-wrap items-center justify-between gap-3">
              <span className="text-sm text-ink-soft">
                {invoices.data.totalItems} {invoices.data.totalItems === 1 ? 'invoice' : 'invoices'}
              </span>
              {invoices.data.totalPages > 1 && (
                <div className="flex items-center gap-3">
                  <Button variant="secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>
                    Previous
                  </Button>
                  <span className="text-sm text-ink-soft">
                    Page {page + 1} of {invoices.data.totalPages}
                  </span>
                  <Button
                    variant="secondary"
                    disabled={page + 1 >= invoices.data.totalPages}
                    onClick={() => setPage(page + 1)}
                  >
                    Next
                  </Button>
                </div>
              )}
            </nav>
          </>
        )}
      </Card>
    </>
  )
}

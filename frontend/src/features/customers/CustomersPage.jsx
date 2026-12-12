import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Plus, Search, Users } from 'lucide-react'
import { useDeferredValue, useState } from 'react'
import { Link } from 'react-router'

import { Alert, Badge, Button, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { can, useMe } from '../auth/session.js'

const PAGE_SIZE = 25

export function CustomersPage() {
  const { data: me } = useMe()
  const [query, setQuery] = useState('')
  const [archived, setArchived] = useState(false)
  const [page, setPage] = useState(0)
  // Typing stays responsive; the search runs on the settled text.
  const search = useDeferredValue(query.trim())
  const editable = can(me, 'EDIT_CUSTOMERS')
  const onlyMine = !can(me, 'VIEW_ALL_CUSTOMERS')

  const customers = useQuery({
    queryKey: ['customers', { search, archived, page }],
    queryFn: () => api(`/api/v1/customers?${new URLSearchParams({ q: search, archived, page, size: PAGE_SIZE })}`),
    placeholderData: keepPreviousData,
  })

  const newCustomer = editable && (
    <Link
      to="/customers/new"
      className="inline-flex min-h-10 items-center gap-2 rounded-lg bg-brand px-4 text-sm font-medium text-on-brand hover:opacity-90"
    >
      <Plus aria-hidden="true" className="size-4" />
      New customer
    </Link>
  )

  return (
    <>
      <PageHeader
        title="Customers"
        description={onlyMine ? 'Customers assigned to you.' : 'Everyone you invoice.'}
        actions={newCustomer}
      />
      <Card>
        <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
          <div className="relative w-full sm:max-w-xs">
            <Search
              aria-hidden="true"
              className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-ink-soft"
            />
            <input
              type="search"
              aria-label="Search customers"
              placeholder="Search by name or email"
              value={query}
              onChange={(e) => {
                setQuery(e.target.value)
                setPage(0)
              }}
              className="h-10 w-full rounded-lg border border-line bg-surface pr-3 pl-9 text-sm"
            />
          </div>
          <div role="group" aria-label="Show" className="inline-flex rounded-lg border border-line p-0.5 text-sm">
            {[
              [false, 'Active'],
              [true, 'Archived'],
            ].map(([value, label]) => (
              <button
                key={label}
                type="button"
                aria-pressed={archived === value}
                onClick={() => {
                  setArchived(value)
                  setPage(0)
                }}
                className={`cursor-pointer rounded-md px-3 py-1.5 ${archived === value ? 'bg-brand/10 font-medium text-brand' : 'text-ink-soft'}`}
              >
                {label}
              </button>
            ))}
          </div>
        </div>

        {customers.isPending && <InlineLoader />}
        {customers.isError && <Alert tone="error">{customers.error.message}</Alert>}
        {customers.isSuccess && customers.data.items.length === 0 && (
          <EmptyState
            icon={Users}
            title={search ? 'No customers match your search' : archived ? 'No archived customers' : 'No customers yet'}
            action={!search && !archived && newCustomer}
          >
            {!search && !archived && 'Add the businesses and people you invoice.'}
          </EmptyState>
        )}
        {customers.isSuccess && customers.data.items.length > 0 && (
          <>
            <ul className="-mx-5 divide-y divide-line border-y border-line" aria-busy={customers.isFetching}>
              {customers.data.items.map((c) => (
                <li key={c.id}>
                  <Link
                    to={`/customers/${c.id}`}
                    className="grid gap-1 px-5 py-3 hover:bg-ground sm:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)_5rem_minmax(0,0.9fr)] sm:items-center sm:gap-4"
                  >
                    <span className="min-w-0">
                      <span className="flex items-center gap-2">
                        <span className="truncate font-medium">{c.displayName}</span>
                        {c.archived && <Badge>Archived</Badge>}
                      </span>
                      <span className="block truncate text-sm text-ink-soft">{c.email ?? 'No email'}</span>
                      {/* On narrow screens the other columns fold into one line. */}
                      <span className="block truncate text-sm text-ink-soft sm:hidden">
                        {[location(c), c.currency, managerName(c)].filter(Boolean).join(' · ')}
                      </span>
                    </span>
                    <span className="hidden truncate text-sm text-ink-soft sm:block">{location(c) || '—'}</span>
                    <span className="hidden text-sm tabular-nums sm:block">{c.currency}</span>
                    <span className="hidden truncate text-sm text-ink-soft sm:block">{managerName(c)}</span>
                  </Link>
                </li>
              ))}
            </ul>
            <Pagination
              page={page}
              totalPages={customers.data.totalPages}
              totalItems={customers.data.totalItems}
              onChange={setPage}
            />
          </>
        )}
      </Card>
    </>
  )
}

const location = (c) => [c.city, c.countryCode].filter(Boolean).join(', ')
const managerName = (c) => (c.accountManager ? c.accountManager.name : 'Unassigned')

function Pagination({ page, totalPages, totalItems, onChange }) {
  return (
    <nav aria-label="Pages" className="mt-4 flex flex-wrap items-center justify-between gap-3">
      <span className="text-sm text-ink-soft">
        {totalItems} {totalItems === 1 ? 'customer' : 'customers'}
      </span>
      {totalPages > 1 && (
        <div className="flex items-center gap-3">
          <Button variant="secondary" disabled={page === 0} onClick={() => onChange(page - 1)}>
            Previous
          </Button>
          <span className="text-sm text-ink-soft">
            Page {page + 1} of {totalPages}
          </span>
          <Button variant="secondary" disabled={page + 1 >= totalPages} onClick={() => onChange(page + 1)}>
            Next
          </Button>
        </div>
      )}
    </nav>
  )
}

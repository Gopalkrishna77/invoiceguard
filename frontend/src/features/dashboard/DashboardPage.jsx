import { useQuery } from '@tanstack/react-query'
import { ArrowRight, CircleCheck } from 'lucide-react'
import { Link } from 'react-router'

import { compact, GroupedColumns, HorizontalBars } from '../../components/charts.jsx'
import { Alert, Card, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { describeAuditEvent, formatDateTime, roleLabel } from '../../lib/labels.js'
import { formatMoney } from '../../lib/money.js'
import { useOrganization } from '../../lib/reference.js'
import { can, useMe } from '../auth/session.js'

export function DashboardPage() {
  const { data: me } = useMe()
  const firstName = me.user.fullName.split(' ')[0]

  return (
    <>
      <PageHeader title={`Welcome, ${firstName}`} description={`${me.organization.name} · ${roleLabel(me.role)}`} />
      <div className="space-y-6">
        <GettingStarted me={me} />
        {can(me, 'VIEW_REPORTS') && <Receivables />}
        {can(me, 'VIEW_AUDIT_LOG') && <RecentActivity />}
      </div>
    </>
  )
}

/** Amounts arrive as exact strings; charts need numbers only to size their bars. */
const num = (amount) => Number(amount)

function Receivables() {
  const organization = useOrganization()
  const summary = useQuery({ queryKey: ['reports', 'summary'], queryFn: () => api('/api/v1/reports/summary') })
  const trend = useQuery({ queryKey: ['reports', 'trend', 12], queryFn: () => api('/api/v1/reports/trend?months=12') })
  const aging = useQuery({ queryKey: ['reports', 'aging'], queryFn: () => api('/api/v1/reports/aging') })

  if (summary.isPending || organization.isPending) return <InlineLoader label="Loading your figures" />
  if (summary.isError) return <Alert tone="error">{summary.error.message}</Alert>
  if (summary.data.currencies.length === 0) {
    return (
      <Card>
        <p className="text-ink-soft">
          Your figures appear here once you’ve issued an invoice. <Link to="/invoices/new">Create one</Link>.
        </p>
      </Card>
    )
  }

  // The organisation's own currency comes first; other currencies are listed, never added in.
  const preferred = organization.data?.profile.defaultCurrency
  const main = summary.data.currencies.find((c) => c.currency === preferred) ?? summary.data.currencies[0]
  const others = summary.data.currencies.filter((c) => c !== main)
  const cur = main.currency
  const money = (v) => formatMoney(v, cur)
  const days = summary.data.averageDaysToPay

  return (
    <>
      <section aria-label="Key figures" className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Stat
          label="Owed to you"
          value={money(main.outstanding)}
          note={`${main.openInvoices} open ${main.openInvoices === 1 ? 'invoice' : 'invoices'}`}
          to="/invoices"
        />
        <Stat
          label="Overdue"
          value={money(main.overdue)}
          note={main.overdueInvoices ? `${main.overdueInvoices} past due` : 'Nothing past due'}
          bad={num(main.overdue) > 0}
          to="/follow-ups"
        />
        <Stat
          label="Collected this month"
          value={money(main.collectedThisMonth)}
          note={`${money(main.unusedCredit)} unused credit`}
          to="/payments"
        />
        <Stat
          label="Invoiced this month"
          value={money(main.invoicedThisMonth)}
          note={days === null ? 'No invoices fully paid in 90 days' : `Paid in ${days} days on average`}
        />
      </section>
      {others.length > 0 && (
        <p className="text-sm text-ink-soft">
          Also owed in other currencies: {others.map((o) => formatMoney(o.outstanding, o.currency)).join(' · ')}. Each
          currency is kept separate, never converted.
        </p>
      )}

      <div className="grid gap-6 lg:grid-cols-[minmax(0,1.6fr)_minmax(0,1fr)]">
        <Card>
          {trend.isPending ? (
            <InlineLoader />
          ) : trend.isError ? (
            <Alert tone="error">{trend.error.message}</Alert>
          ) : (
            <TrendChart trend={trend.data.currencies.find((c) => c.currency === cur)} currency={cur} />
          )}
        </Card>
        <Card>
          {aging.isPending ? (
            <InlineLoader />
          ) : aging.isError ? (
            <Alert tone="error">{aging.error.message}</Alert>
          ) : (
            <AgingSummary aging={aging.data.currencies.find((c) => c.currency === cur)} currency={cur} />
          )}
        </Card>
      </div>
    </>
  )
}

function Stat({ label, value, note, bad = false, to }) {
  const body = (
    <>
      <p className="text-sm text-ink-soft">{label}</p>
      <p className={`mt-1 text-2xl font-semibold tracking-tight tabular-nums ${bad ? 'text-bad' : ''}`}>{value}</p>
      <p className="mt-0.5 text-xs text-ink-soft">{note}</p>
    </>
  )
  const style = 'block rounded-xl border border-line bg-surface px-5 py-4'
  return to ? (
    <Link to={to} className={`${style} transition-colors hover:border-ink-soft`}>
      {body}
    </Link>
  ) : (
    <div className={style}>{body}</div>
  )
}

const monthLabel = (ym) =>
  new Intl.DateTimeFormat(undefined, { month: 'short' }).format(
    new Date(Number(ym.slice(0, 4)), Number(ym.slice(5)) - 1, 1),
  )

function TrendChart({ trend, currency }) {
  if (!trend) return <p className="text-ink-soft">Nothing invoiced or collected in the last 12 months.</p>
  const months = trend.months
  return (
    <GroupedColumns
      title="Invoiced and collected, last 12 months"
      categories={months.map((m) => monthLabel(m.month))}
      format={{ axis: (v) => compact(v) }}
      series={[
        {
          name: 'Invoiced',
          color: 'var(--series-1)',
          values: months.map((m) => num(m.invoiced)),
          labels: months.map((m) => formatMoney(m.invoiced, currency)),
        },
        {
          name: 'Collected',
          color: 'var(--series-2)',
          values: months.map((m) => num(m.collected)),
          labels: months.map((m) => formatMoney(m.collected, currency)),
        },
      ]}
    />
  )
}

const BUCKETS = [
  ['current', 'Not yet due'],
  ['days1to30', '1–30 days late'],
  ['days31to60', '31–60 days late'],
  ['days61to90', '61–90 days late'],
  ['over90', 'Over 90 days'],
]

function AgingSummary({ aging, currency }) {
  if (!aging) return <p className="text-ink-soft">Nothing is owed right now.</p>
  return (
    <div className="flex flex-col gap-6">
      <HorizontalBars
        title="What’s owed, by age"
        rows={BUCKETS.map(([key, label]) => ({
          label,
          value: num(aging.totals[key]),
          display: formatMoney(aging.totals[key], currency),
        }))}
      />
      <div>
        <p className="mb-2 font-semibold">Owing the most</p>
        <ol className="space-y-1.5 text-sm">
          {aging.customers.slice(0, 5).map((c) => (
            <li key={c.customerId} className="flex justify-between gap-3">
              <Link to={`/customers/${c.customerId}`} className="truncate underline">
                {c.customer}
              </Link>
              <span className="tabular-nums">{formatMoney(c.buckets.total, currency)}</span>
            </li>
          ))}
        </ol>
        <Link to="/reports" className="mt-3 inline-flex items-center gap-1.5 text-sm font-medium text-brand">
          Full aging report <ArrowRight aria-hidden="true" className="size-4" />
        </Link>
      </div>
    </div>
  )
}

/** Shown until the organisation is set up; it goes away once every step is done. */
function GettingStarted({ me }) {
  const organization = useOrganization()
  const members = useQuery({ queryKey: ['members'], queryFn: () => api('/api/v1/members') })
  const taxCodes = useQuery({ queryKey: ['tax-codes', false], queryFn: () => api('/api/v1/tax-codes') })
  const customers = useQuery({
    queryKey: ['customers', { search: '', archived: false, page: 0 }],
    queryFn: () => api('/api/v1/customers?q=&archived=false&page=0&size=25'),
  })
  const invoices = useQuery({
    queryKey: ['invoices', { search: '', status: 'ALL', page: 0 }],
    queryFn: () => api('/api/v1/invoices?q=&status=ALL&page=0&size=25'),
  })
  if ([organization, members, taxCodes, customers, invoices].some((q) => !q.isSuccess)) return null

  const settings = can(me, 'MANAGE_SETTINGS')
  const steps = [
    {
      done: Boolean(organization.data.profile.addressLine1),
      title: 'Add your company details',
      action: settings && { to: '/settings/organization', label: 'Add details' },
    },
    {
      done: taxCodes.data.length > 0,
      title: 'Set up your tax codes',
      action: settings && { to: '/settings/tax', label: 'Add a tax code' },
    },
    {
      done: members.data.totalItems > 1,
      title: 'Invite your team',
      action: can(me, 'MANAGE_TEAM') && { to: '/settings/team', label: 'Invite people' },
    },
    {
      done: customers.data.totalItems > 0,
      title: 'Add your first customer',
      action: can(me, 'EDIT_CUSTOMERS') && { to: '/customers/new', label: 'Add a customer' },
    },
    {
      done: invoices.data.items.some((i) => i.status !== 'DRAFT'),
      title: 'Issue your first invoice',
      action: can(me, 'EDIT_DRAFT_INVOICES') && { to: '/invoices/new', label: 'Create an invoice' },
    },
  ]
  if (steps.every((s) => s.done)) return null

  return (
    <Card title="Getting started" description={`${steps.filter((s) => s.done).length} of ${steps.length} done`}>
      <ol className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
        {steps.map((s) => (
          <li key={s.title} className="flex gap-3">
            <CircleCheck
              aria-hidden="true"
              className={`mt-0.5 size-5 shrink-0 ${s.done ? 'text-good' : 'text-line'}`}
            />
            <div>
              <p className={s.done ? 'text-ink-soft line-through' : 'font-medium'}>
                {s.title}
                <span className="sr-only">{s.done ? ' (done)' : ''}</span>
              </p>
              {!s.done && s.action && (
                <Link to={s.action.to} className="text-sm font-medium text-brand underline">
                  {s.action.label}
                </Link>
              )}
            </div>
          </li>
        ))}
      </ol>
    </Card>
  )
}

function RecentActivity() {
  const events = useQuery({ queryKey: ['audit', 0, 5], queryFn: () => api('/api/v1/audit-events?size=5') })
  return (
    <Card
      title="Recent activity"
      actions={
        <Link to="/settings/audit" className="text-sm font-medium text-brand">
          Full audit log
        </Link>
      }
    >
      {events.isPending && <InlineLoader />}
      {events.isError && <Alert tone="error">{events.error.message}</Alert>}
      {events.isSuccess && (
        <ul className="divide-y divide-line">
          {events.data.items.map((e) => (
            <li key={e.id} className="flex flex-wrap justify-between gap-x-4 gap-y-1 py-2.5 first:pt-0 last:pb-0">
              <span>
                <strong className="font-medium">{e.actorName ?? 'Someone'}</strong> {describeAuditEvent(e)}
              </span>
              <time dateTime={e.occurredAt} className="text-sm text-ink-soft">
                {formatDateTime(e.occurredAt)}
              </time>
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}

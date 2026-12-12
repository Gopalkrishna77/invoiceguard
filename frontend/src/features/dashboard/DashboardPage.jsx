import { useQuery } from '@tanstack/react-query'
import { ArrowRight, CircleCheck } from 'lucide-react'
import { Link } from 'react-router'

import { Alert, Card, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { useOrganization } from '../../lib/reference.js'
import { describeAuditEvent, formatDateTime, roleLabel } from '../../lib/labels.js'
import { can, useMe } from '../auth/session.js'

export function DashboardPage() {
  const { data: me } = useMe()
  const members = useQuery({ queryKey: ['members'], queryFn: () => api('/api/v1/members') })
  const organization = useOrganization()
  const taxCodes = useQuery({ queryKey: ['tax-codes', false], queryFn: () => api('/api/v1/tax-codes') })
  const customers = useQuery({
    queryKey: ['customers', { search: '', archived: false, page: 0 }],
    queryFn: () => api('/api/v1/customers?q=&archived=false&page=0&size=25'),
  })
  const issued = useQuery({
    queryKey: ['invoices', { search: '', status: 'OUTSTANDING', page: 0 }],
    queryFn: () => api('/api/v1/invoices?q=&status=OUTSTANDING&page=0&size=25'),
  })
  const settings = can(me, 'MANAGE_SETTINGS')
  const firstName = me.user.fullName.split(' ')[0]
  const teamSize = members.data?.totalItems

  return (
    <>
      <PageHeader title={`Welcome, ${firstName}`} description={`${me.organization.name} · ${roleLabel(me.role)}`} />

      <div className="grid gap-6 md:grid-cols-2">
        <Card title="Getting started">
          <ol className="space-y-4">
            <Step done title="Create your organisation" />
            <Step
              done={teamSize > 1}
              title="Invite your team"
              action={can(me, 'MANAGE_TEAM') && { to: '/settings/team', label: 'Invite people' }}
            />
            <Step
              done={Boolean(organization.data?.profile.addressLine1)}
              title="Add your company details"
              note="Your address and tax number appear on invoices"
              action={settings && { to: '/settings/organization', label: 'Add details' }}
            />
            <Step
              done={taxCodes.data?.length > 0}
              title="Set up your tax codes"
              action={settings && { to: '/settings/tax', label: 'Add a tax code' }}
            />
            <Step
              done={customers.data?.totalItems > 0}
              title="Add your first customer"
              action={can(me, 'EDIT_CUSTOMERS') && { to: '/customers/new', label: 'Add a customer' }}
            />
            <Step
              done={issued.data?.totalItems > 0}
              title="Issue your first invoice"
              action={can(me, 'EDIT_DRAFT_INVOICES') && { to: '/invoices/new', label: 'Create an invoice' }}
            />
          </ol>
        </Card>

        <Card title="Your team">
          {members.isPending && <InlineLoader />}
          {members.isError && <Alert tone="error">{members.error.message}</Alert>}
          {members.isSuccess && (
            <>
              <p className="text-4xl font-semibold tabular-nums">{teamSize}</p>
              <p className="text-ink-soft">
                {teamSize === 1 ? 'person' : 'people'} in {me.organization.name}
              </p>
              <Link
                to="/settings/team"
                className="mt-4 inline-flex items-center gap-1.5 text-sm font-medium text-brand"
              >
                See the team <ArrowRight aria-hidden="true" className="size-4" />
              </Link>
            </>
          )}
        </Card>

        {can(me, 'VIEW_AUDIT_LOG') && <RecentActivity />}
      </div>
    </>
  )
}

function Step({ done = false, title, note, action }) {
  return (
    <li className="flex gap-3">
      <CircleCheck aria-hidden="true" className={`mt-0.5 size-5 shrink-0 ${done ? 'text-good' : 'text-line'}`} />
      <div>
        <p className={done ? 'text-ink-soft line-through' : 'font-medium'}>
          {title}
          <span className="sr-only">{done ? ' (done)' : ''}</span>
        </p>
        {note && <p className="text-sm text-ink-soft">{note}</p>}
        {!done && action && (
          <Link to={action.to} className="text-sm font-medium text-brand underline">
            {action.label}
          </Link>
        )}
      </div>
    </li>
  )
}

function RecentActivity() {
  const events = useQuery({ queryKey: ['audit', 0, 5], queryFn: () => api('/api/v1/audit-events?size=5') })
  return (
    <Card
      title="Recent activity"
      className="md:col-span-2"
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

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { BellRing, CircleCheck } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router'

import { Alert, Button, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { formatIsoDate, formatMoney } from '../../lib/money.js'
import { can, useMe } from '../auth/session.js'

/** Who to chase today: reminders waiting for a decision, and every overdue invoice. */
export function WorkQueuePage() {
  const { data: me } = useMe()
  const queue = useQuery({ queryKey: ['work-queue'], queryFn: () => api('/api/v1/work-queue') })

  return (
    <>
      <PageHeader
        title="Follow-ups"
        description="Reminders waiting for your go-ahead, and invoices that are past due."
        actions={
          can(me, 'MANAGE_REMINDER_RULES') && (
            <Link to="/settings/reminders" className="text-sm font-medium text-brand underline">
              Reminder schedule
            </Link>
          )
        }
      />
      {queue.isPending && <InlineLoader />}
      {queue.isError && <Alert tone="error">{queue.error.message}</Alert>}
      {queue.isSuccess && (
        <div className="space-y-6">
          <Card
            title="Reminders to send"
            description="Created by the daily check on your reminder days. Read each one, then send or skip it."
          >
            {queue.data.pending.length === 0 ? (
              <EmptyState icon={CircleCheck} title="Nothing waiting">
                New reminders appear here on the days set in your reminder schedule.
              </EmptyState>
            ) : (
              <ul className="-my-3 divide-y divide-line">
                {queue.data.pending.map((r) => (
                  <PendingReminder key={r.id} reminder={r} canSend={queue.data.canSend} />
                ))}
              </ul>
            )}
          </Card>

          <Card title="Overdue invoices" description="Oldest first.">
            {queue.data.overdue.length === 0 ? (
              <EmptyState icon={CircleCheck} title="Nothing is overdue" />
            ) : (
              <ul className="-my-3 divide-y divide-line">
                {queue.data.overdue.map((o) => (
                  <li key={o.invoiceId} className="flex flex-wrap items-center justify-between gap-3 py-3">
                    <div className="min-w-0">
                      <p className="font-medium">
                        <Link to={`/invoices/${o.invoiceId}`} className="underline">
                          {o.number}
                        </Link>{' '}
                        · {o.customer}
                      </p>
                      <p className="text-sm text-ink-soft">
                        <span className="text-bad">
                          {o.daysOverdue} {o.daysOverdue === 1 ? 'day' : 'days'} overdue
                        </span>{' '}
                        · due {formatIsoDate(o.dueDate)} ·{' '}
                        {o.lastReminderAt ? `last reminded ${formatDateTime(o.lastReminderAt)}` : 'not reminded yet'}
                      </p>
                    </div>
                    <div className="flex items-center gap-3">
                      <span className="font-semibold tabular-nums">{formatMoney(o.balance, o.currency)}</span>
                      {can(me, 'RECORD_PAYMENTS') && (
                        <Link
                          to={`/payments/new?${new URLSearchParams({ customer: o.customerId, invoice: o.invoiceId, amount: o.balance })}`}
                          className="text-sm font-medium text-brand underline"
                        >
                          Record payment
                        </Link>
                      )}
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </div>
      )}
    </>
  )
}

function PendingReminder({ reminder: r, canSend }) {
  const queryClient = useQueryClient()
  const [open, setOpen] = useState(false)
  const refresh = () => {
    queryClient.invalidateQueries({ queryKey: ['work-queue'] })
    queryClient.invalidateQueries({ queryKey: ['invoice'] })
    queryClient.invalidateQueries({ queryKey: ['audit'] })
  }
  const send = useMutation({
    mutationFn: () => api(`/api/v1/reminders/${r.id}/send`, { method: 'POST' }),
    onSuccess: refresh,
  })
  const skip = useMutation({
    mutationFn: () => api(`/api/v1/reminders/${r.id}/skip`, { method: 'POST', body: {} }),
    onSuccess: refresh,
  })
  const error = send.error ?? skip.error

  return (
    <li className="py-3">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0">
          <p className="flex items-center gap-2 font-medium">
            <BellRing aria-hidden="true" className="size-4 text-wait" />
            <Link to={`/invoices/${r.invoiceId}`} className="underline">
              {r.number}
            </Link>{' '}
            · {r.customer} · {formatMoney(r.balance, r.currency)}
          </p>
          <p className="text-sm text-ink-soft">
            {r.offsetDays < 0
              ? `${-r.offsetDays} ${r.offsetDays === -1 ? 'day' : 'days'} before the due date`
              : r.offsetDays === 0
                ? 'On the due date'
                : `${r.offsetDays} ${r.offsetDays === 1 ? 'day' : 'days'} after the due date`}{' '}
            · to {r.email ?? <span className="text-bad">no email address</span>}
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button variant="ghost" onClick={() => setOpen(!open)} aria-expanded={open}>
            {open ? 'Hide email' : 'Read email'}
          </Button>
          {canSend && (
            <>
              <Button variant="secondary" loading={skip.isPending} onClick={() => skip.mutate()}>
                Skip
              </Button>
              <Button loading={send.isPending} disabled={!r.email} onClick={() => send.mutate()}>
                Send
              </Button>
            </>
          )}
        </div>
      </div>
      {error && (
        <Alert tone="error" className="mt-3">
          {error.message}
        </Alert>
      )}
      {open && (
        <div className="mt-3 rounded-lg border border-line bg-ground p-4 text-sm">
          <p className="font-semibold">{r.subject}</p>
          <p className="mt-2 whitespace-pre-wrap text-ink-soft">{r.body}</p>
        </div>
      )}
    </li>
  )
}

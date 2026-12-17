import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowLeft, Download, Link2, Mail, Pencil, Send, Trash2, Wallet } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'

import { Alert, Button, Card, InlineLoader, PageHeader, TextAreaField, TextField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { describeAuditEvent, formatDateTime, trimRate } from '../../lib/labels.js'
import { formatIsoDate, formatMoney, todayIso, trimNumber } from '../../lib/money.js'
import { can, useMe } from '../auth/session.js'
import { InvoiceStatus } from './status.jsx'

export function InvoicePage() {
  const { id } = useParams()
  const { data: me } = useMe()
  const invoice = useQuery({ queryKey: ['invoice', id], queryFn: () => api(`/api/v1/invoices/${id}`) })

  return (
    <>
      <Link to="/invoices" className="mb-4 inline-flex items-center gap-1.5 text-sm text-ink-soft hover:text-ink">
        <ArrowLeft aria-hidden="true" className="size-4" /> Invoices
      </Link>
      {invoice.isPending ? (
        <InlineLoader />
      ) : invoice.isError ? (
        <>
          <PageHeader title="Invoice" />
          <Alert tone="error">
            {invoice.error.status === 404 ? 'This invoice doesn’t exist, or you can’t see it.' : invoice.error.message}
          </Alert>
        </>
      ) : (
        <InvoiceDetail invoice={invoice.data} showHistory={can(me, 'VIEW_AUDIT_LOG')} />
      )}
    </>
  )
}

function InvoiceDetail({ invoice: i, showHistory }) {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const [panel, setPanel] = useState(null) // 'issue', 'void', 'write-off', 'credit' or 'delete'
  const draft = i.status === 'DRAFT'

  const refresh = (next) => {
    queryClient.setQueryData(['invoice', i.id], next)
    queryClient.invalidateQueries({ queryKey: ['invoices'] })
    queryClient.invalidateQueries({ queryKey: ['audit'] })
    setPanel(null)
  }
  const issue = useMutation({
    mutationFn: () => api(`/api/v1/invoices/${i.id}/issue`, { method: 'POST' }),
    onSuccess: refresh,
  })
  const remove = useMutation({
    mutationFn: () => api(`/api/v1/invoices/${i.id}`, { method: 'DELETE' }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['invoices'] })
      navigate('/invoices', { replace: true })
    },
  })

  const daysOverdue = i.displayStatus === 'OVERDUE' ? daysBetween(i.dueDate, todayIso()) : 0

  return (
    <>
      <PageHeader
        title={i.number ? `Invoice ${i.number}` : 'Draft invoice'}
        description={
          <span className="flex flex-wrap items-center gap-2">
            <Link to={`/customers/${i.customer.id}`} className="underline">
              {i.customer.name}
            </Link>
            · {formatMoney(i.total, i.currency)} · <InvoiceStatus status={i.displayStatus} />
          </span>
        }
        actions={
          <div className="flex flex-wrap gap-2">
            {i.actions.edit && (
              <Link
                to={`/invoices/${i.id}/edit`}
                className="inline-flex min-h-10 items-center gap-2 rounded-lg border border-line bg-surface px-4 text-sm font-medium hover:bg-ground"
              >
                <Pencil aria-hidden="true" className="size-4" /> Edit
              </Link>
            )}
            {i.actions.issue && (
              <Button onClick={() => setPanel('issue')}>
                <Send aria-hidden="true" className="size-4" /> Issue
              </Button>
            )}
            <a
              href={`/api/v1/invoices/${i.id}/pdf`}
              target="_blank"
              rel="noreferrer"
              className="inline-flex min-h-10 items-center gap-2 rounded-lg border border-line bg-surface px-4 text-sm font-medium hover:bg-ground"
            >
              <Download aria-hidden="true" className="size-4" /> PDF
            </a>
            {i.actions.send && (
              <Button variant="secondary" onClick={() => setPanel('send')}>
                <Mail aria-hidden="true" className="size-4" /> Send
              </Button>
            )}
            {i.actions.send && (
              <Button variant="secondary" onClick={() => setPanel('share')}>
                <Link2 aria-hidden="true" className="size-4" /> Share link
              </Button>
            )}
            {i.actions.recordPayment && (
              <Link
                to={`/payments/new?${new URLSearchParams({ customer: i.customer.id, invoice: i.id, amount: i.balance })}`}
                className="inline-flex min-h-10 items-center gap-2 rounded-lg bg-brand px-4 text-sm font-medium text-on-brand hover:opacity-90"
              >
                <Wallet aria-hidden="true" className="size-4" /> Record payment
              </Link>
            )}
            {i.actions.creditNote && (
              <Button variant="secondary" onClick={() => setPanel('credit')}>
                Credit note
              </Button>
            )}
            {i.actions.voidInvoice && (
              <Button variant="secondary" onClick={() => setPanel('void')}>
                Void
              </Button>
            )}
            {i.actions.writeOff && (
              <Button variant="secondary" onClick={() => setPanel('write-off')}>
                Write off
              </Button>
            )}
            {draft && i.actions.edit && (
              <Button variant="ghost" onClick={() => setPanel('delete')} aria-label="Delete this draft">
                <Trash2 aria-hidden="true" className="size-4" />
              </Button>
            )}
          </div>
        }
      />

      <div className="mb-6 space-y-3 empty:hidden">
        {panel === 'issue' && (
          <Confirm
            title="Issue this invoice?"
            text={`It will get the next number and be locked. The total is ${formatMoney(i.total, i.currency)}.`}
            action="Issue invoice"
            mutation={issue}
            onCancel={() => setPanel(null)}
          />
        )}
        {panel === 'delete' && (
          <Confirm
            title="Delete this draft?"
            text="Drafts have no number, so nothing is lost from your records. This can’t be undone."
            action="Delete draft"
            danger
            mutation={remove}
            onCancel={() => setPanel(null)}
          />
        )}
        {panel === 'credit' && <CreditNoteForm invoice={i} onDone={refresh} onCancel={() => setPanel(null)} />}
        {panel === 'send' && <SendForm invoice={i} onDone={refresh} onCancel={() => setPanel(null)} />}
        {panel === 'share' && <ShareLink invoice={i} onCancel={() => setPanel(null)} />}
        {(panel === 'void' || panel === 'write-off') && (
          <ReasonForm key={panel} kind={panel} invoice={i} onDone={refresh} onCancel={() => setPanel(null)} />
        )}
        {draft && (
          <Alert tone="info">
            This is a draft. Customers don’t see it, and its totals are recalculated when it is issued.
          </Alert>
        )}
        {daysOverdue > 0 && (
          <Alert tone="error">
            Overdue by {daysOverdue} {daysOverdue === 1 ? 'day' : 'days'}. It was due on {formatIsoDate(i.dueDate)}.
          </Alert>
        )}
        {i.status === 'VOID' && (
          <Alert tone="info">
            Voided on {formatDateTime(i.voidedAt)}: {i.voidReason}
          </Alert>
        )}
        {i.status === 'WRITTEN_OFF' && (
          <Alert tone="info">
            {formatMoney(i.writtenOffAmount, i.currency)} written off on {formatDateTime(i.writtenOffAt)}:{' '}
            {i.writeOffReason}
          </Alert>
        )}
      </div>

      <InvoiceDocument invoice={i} />
      {(i.payments.length > 0 || i.creditNotes.length > 0) && <Settlements invoice={i} />}
      {i.deliveries.length > 0 && <Deliveries invoice={i} />}
      {showHistory && !draft && <History invoiceId={i.id} />}
    </>
  )
}

const DELIVERY_STATUS = {
  CAPTURED: 'Not sent (kept in Sent emails)',
  PENDING: 'Waiting to send',
  SENT: 'Sent',
  FAILED: 'Failed to send',
}

function Deliveries({ invoice: i }) {
  return (
    <Card title="Emails" className="mt-6">
      <ul className="-my-2 divide-y divide-line text-sm">
        {i.deliveries.map((d, n) => (
          <li key={n} className="flex flex-wrap justify-between gap-x-4 gap-y-1 py-2.5">
            <span>
              {d.kind === 'reminder' ? 'Reminder' : 'Invoice'} to {d.to}
            </span>
            <span className={d.status === 'FAILED' ? 'text-bad' : 'text-ink-soft'}>
              {DELIVERY_STATUS[d.status] ?? d.status} · {formatDateTime(d.sentAt ?? d.queuedAt)}
            </span>
          </li>
        ))}
      </ul>
    </Card>
  )
}

function SendForm({ invoice, onDone, onCancel }) {
  const [to, setTo] = useState(invoice.buyer.email ?? '')
  const [message, setMessage] = useState('')
  const [errors, setErrors] = useState({})
  const send = useMutation({
    mutationFn: () => api(`/api/v1/invoices/${invoice.id}/send`, { method: 'POST', body: { to: to.trim(), message } }),
    onSuccess: onDone,
    onError: (e) => {
      const fields = Object.fromEntries((e.fieldErrors ?? []).map((f) => [f.field, f.message]))
      setErrors(Object.keys(fields).length ? fields : { to: e.message })
    },
  })
  return (
    <Card>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          if (!/^\S+@\S+\.\S+$/.test(to.trim())) setErrors({ to: 'Enter a valid email address.' })
          else send.mutate()
        }}
      >
        <p className="font-semibold">Email this invoice</p>
        <p className="mt-1 text-sm text-ink-soft">
          The email includes a private link where the customer can view and download the invoice. It works for 60 days.
        </p>
        <div className="mt-4 grid gap-4">
          <TextField label="To" type="email" value={to} error={errors.to} onChange={(e) => setTo(e.target.value)} />
          <TextAreaField
            label="Message"
            hint="Optional. Added above the standard text."
            rows={3}
            value={message}
            error={errors.message}
            onChange={(e) => setMessage(e.target.value)}
          />
        </div>
        <div className="mt-4 flex gap-3">
          <Button type="submit" loading={send.isPending}>
            Send invoice
          </Button>
          <Button variant="ghost" onClick={onCancel}>
            Cancel
          </Button>
        </div>
      </form>
    </Card>
  )
}

function ShareLink({ invoice, onCancel }) {
  const [copied, setCopied] = useState(false)
  const create = useMutation({
    mutationFn: () => api(`/api/v1/invoices/${invoice.id}/portal-links`, { method: 'POST' }),
  })
  const revoke = useMutation({
    mutationFn: () => api(`/api/v1/invoices/${invoice.id}/portal-links/revoke`, { method: 'POST' }),
  })
  return (
    <Card>
      <p className="font-semibold">Share a link</p>
      <p className="mt-1 text-sm text-ink-soft">
        Anyone with the link can see this invoice for 60 days, without signing in. Each new link is separate; turning
        links off ends all of them.
      </p>
      {create.isSuccess && (
        <div className="mt-4 flex flex-wrap items-center gap-2">
          <input
            readOnly
            aria-label="Invoice link"
            value={create.data.url}
            onFocus={(e) => e.target.select()}
            className="h-10 min-w-0 flex-1 rounded-lg border border-line bg-ground px-3 text-sm"
          />
          <Button
            variant="secondary"
            onClick={async () => {
              await navigator.clipboard?.writeText(create.data.url)
              setCopied(true)
            }}
          >
            {copied ? 'Copied' : 'Copy'}
          </Button>
        </div>
      )}
      {(create.isError || revoke.isError) && (
        <Alert tone="error" className="mt-3">
          {(create.error ?? revoke.error).message}
        </Alert>
      )}
      {revoke.isSuccess && (
        <Alert tone="success" className="mt-3">
          {revoke.data.revoked === 0 ? 'There were no active links.' : `Turned off ${revoke.data.revoked} link(s).`}
        </Alert>
      )}
      <div className="mt-4 flex flex-wrap gap-3">
        <Button loading={create.isPending} onClick={() => create.mutate()}>
          {create.isSuccess ? 'Make another link' : 'Make a link'}
        </Button>
        <Button variant="secondary" loading={revoke.isPending} onClick={() => revoke.mutate()}>
          Turn off all links
        </Button>
        <Button variant="ghost" onClick={onCancel}>
          Close
        </Button>
      </div>
    </Card>
  )
}

function Settlements({ invoice: i }) {
  return (
    <Card title="Payments and credit notes" className="mt-6">
      <ul className="-my-2 divide-y divide-line text-sm">
        {i.payments.map((p, n) => (
          <li key={`p${n}`} className="flex flex-wrap justify-between gap-x-4 gap-y-1 py-2.5">
            <span>
              <Link to={`/payments/${p.paymentId}`} className="font-medium underline">
                Payment
              </Link>{' '}
              received {formatIsoDate(p.receivedOn)}
              {p.reference && ` · ${p.reference}`}
              {p.reversed && <span className="text-bad"> · reversed</span>}
            </span>
            <span className={`tabular-nums ${p.reversed ? 'text-ink-soft line-through' : ''}`}>
              −{formatMoney(p.amount, i.currency)}
            </span>
          </li>
        ))}
        {i.creditNotes.map((c) => (
          <li key={c.id} className="flex flex-wrap justify-between gap-x-4 gap-y-1 py-2.5">
            <span>
              <span className="font-medium">Credit note {c.number}</span> · {c.reason}
            </span>
            <span className="tabular-nums">−{formatMoney(c.amount, i.currency)}</span>
          </li>
        ))}
      </ul>
    </Card>
  )
}

function CreditNoteForm({ invoice, onDone, onCancel }) {
  const [amount, setAmount] = useState(invoice.balance)
  const [reason, setReason] = useState('')
  const [errors, setErrors] = useState({})
  const submit = useMutation({
    mutationFn: () =>
      api(`/api/v1/invoices/${invoice.id}/credit-notes`, { method: 'POST', body: { amount: amount.trim(), reason } }),
    onSuccess: onDone,
    onError: (e) => {
      const fields = Object.fromEntries((e.fieldErrors ?? []).map((f) => [f.field, f.message]))
      setErrors(Object.keys(fields).length ? fields : { reason: e.message })
    },
  })
  return (
    <Card>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          if (!reason.trim()) setErrors({ reason: 'Give a reason. It is kept in the history.' })
          else submit.mutate()
        }}
      >
        <p className="font-semibold">Issue a credit note</p>
        <p className="mt-1 text-sm text-ink-soft">
          Reduces what the customer owes, for example after agreeing a discount. Up to{' '}
          {formatMoney(invoice.balance, invoice.currency)}.
        </p>
        <div className="mt-4 grid gap-4 sm:grid-cols-[12rem_minmax(0,1fr)]">
          <TextField
            label={`Amount (${invoice.currency})`}
            inputMode="decimal"
            value={amount}
            error={errors.amount}
            onChange={(e) => setAmount(e.target.value)}
          />
          <TextAreaField
            label="Reason"
            rows={2}
            value={reason}
            error={errors.reason}
            onChange={(e) => setReason(e.target.value)}
          />
        </div>
        <div className="mt-4 flex gap-3">
          <Button type="submit" loading={submit.isPending}>
            Issue credit note
          </Button>
          <Button variant="ghost" onClick={onCancel}>
            Cancel
          </Button>
        </div>
      </form>
    </Card>
  )
}

function Confirm({ title, text, action, danger = false, mutation, onCancel }) {
  return (
    <Card>
      <p className="font-semibold">{title}</p>
      <p className="mt-1 text-sm text-ink-soft">{text}</p>
      {mutation.isError && (
        <Alert tone="error" className="mt-3">
          {mutation.error.fieldErrors?.[0]?.message ?? mutation.error.message}
        </Alert>
      )}
      <div className="mt-4 flex gap-3">
        <Button variant={danger ? 'danger' : 'primary'} loading={mutation.isPending} onClick={() => mutation.mutate()}>
          {action}
        </Button>
        <Button variant="ghost" onClick={onCancel}>
          Cancel
        </Button>
      </div>
    </Card>
  )
}

function ReasonForm({ kind, invoice, onDone, onCancel }) {
  const [reason, setReason] = useState('')
  const [error, setError] = useState(null)
  const isVoid = kind === 'void'
  const submit = useMutation({
    mutationFn: () => api(`/api/v1/invoices/${invoice.id}/${kind}`, { method: 'POST', body: { reason } }),
    onSuccess: onDone,
    onError: (e) => setError(e.fieldErrors?.[0]?.message ?? e.message),
  })
  return (
    <Card>
      <form
        onSubmit={(e) => {
          e.preventDefault()
          if (!reason.trim()) setError('Give a reason. It is kept in the history.')
          else submit.mutate()
        }}
        noValidate
      >
        <p className="font-semibold">{isVoid ? 'Void this invoice?' : 'Write off what is owed?'}</p>
        <p className="mt-1 text-sm text-ink-soft">
          {isVoid
            ? 'Use this when the invoice should never have been sent. Its number stays used and it is kept for your records.'
            : `Use this when you won’t be paid. ${formatMoney(invoice.balance, invoice.currency)} will be recorded as written off.`}
        </p>
        <TextAreaField
          label="Reason"
          rows={2}
          className="mt-4"
          value={reason}
          error={error}
          onChange={(e) => setReason(e.target.value)}
        />
        <div className="mt-4 flex gap-3">
          <Button type="submit" variant="danger" loading={submit.isPending}>
            {isVoid ? 'Void invoice' : 'Write off'}
          </Button>
          <Button variant="ghost" onClick={onCancel}>
            Cancel
          </Button>
        </div>
      </form>
    </Card>
  )
}

/** The invoice laid out like the PDF the customer receives. */
export function InvoiceDocument({ invoice: i }) {
  return (
    <article aria-label="Invoice" className="rounded-xl border border-line bg-surface p-6 sm:p-10">
      <div className="grid gap-8 sm:grid-cols-2">
        <Party label="From" party={i.seller} />
        <Party label="Bill to" party={i.buyer} />
      </div>
      <dl className="mt-8 grid grid-cols-2 gap-4 text-sm sm:grid-cols-4">
        <Meta label="Number" value={i.number ?? 'Not issued yet'} />
        <Meta label="Issue date" value={formatIsoDate(i.issueDate)} />
        <Meta label="Due date" value={formatIsoDate(i.dueDate)} />
        <Meta label="Reference" value={i.reference ?? '—'} />
      </dl>

      <div className="mt-8 overflow-x-auto">
        <table className="w-full min-w-[36rem] text-sm">
          <thead>
            <tr className="border-b border-ink text-left text-xs tracking-wide text-ink-soft uppercase">
              <th scope="col" className="py-2 pr-3 font-medium">
                Description
              </th>
              <th scope="col" className="px-3 py-2 text-right font-medium">
                Qty
              </th>
              <th scope="col" className="px-3 py-2 text-right font-medium">
                Price
              </th>
              <th scope="col" className="px-3 py-2 text-right font-medium">
                Discount
              </th>
              <th scope="col" className="px-3 py-2 font-medium">
                Tax
              </th>
              <th scope="col" className="py-2 pl-3 text-right font-medium">
                Amount
              </th>
            </tr>
          </thead>
          <tbody>
            {i.lines.map((l, n) => (
              <tr key={n} className="border-b border-line align-top">
                <td className="py-2.5 pr-3">{l.description}</td>
                <td className="px-3 py-2.5 text-right tabular-nums">{trimNumber(l.quantity)}</td>
                <td className="px-3 py-2.5 text-right tabular-nums">{formatMoney(l.unitPrice, i.currency)}</td>
                <td className="px-3 py-2.5 text-right tabular-nums">
                  {Number(l.discountPercent) === 0 ? '' : `${trimNumber(l.discountPercent)}%`}
                </td>
                <td className="px-3 py-2.5">{l.taxCodeName ?? ''}</td>
                <td className="py-2.5 pl-3 text-right tabular-nums">{formatMoney(l.net, i.currency)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <dl className="mt-6 ml-auto w-full max-w-sm space-y-1.5 text-sm">
        <Total label="Subtotal" value={formatMoney(i.subtotal, i.currency)} />
        {Number(i.discountTotal) !== 0 && (
          <Total label="Discounts" value={`−${formatMoney(i.discountTotal, i.currency)}`} />
        )}
        {i.taxSummary.map((t) => (
          <Total
            key={`${t.name}-${t.rate}`}
            label={`${t.name} ${trimRate(t.rate)}% on ${formatMoney(t.taxableAmount, i.currency)}`}
            value={formatMoney(t.amount, i.currency)}
          />
        ))}
        <div className="flex justify-between border-t border-ink pt-2 text-base font-semibold">
          <dt>Total</dt>
          <dd className="tabular-nums">{formatMoney(i.total, i.currency)}</dd>
        </div>
        {Number(i.amountPaid) !== 0 && <Total label="Paid" value={`−${formatMoney(i.amountPaid, i.currency)}`} />}
        {Number(i.amountCredited) !== 0 && (
          <Total label="Credited" value={`−${formatMoney(i.amountCredited, i.currency)}`} />
        )}
        {i.status === 'ISSUED' && (
          <div className="flex justify-between font-medium">
            <dt>Still owed</dt>
            <dd className="tabular-nums">{formatMoney(i.balance, i.currency)}</dd>
          </div>
        )}
      </dl>

      {i.notes && (
        <div className="mt-8 border-t border-line pt-4 text-sm">
          <p className="text-xs font-medium tracking-wide text-ink-soft uppercase">Notes</p>
          <p className="mt-1 whitespace-pre-wrap">{i.notes}</p>
        </div>
      )}
    </article>
  )
}

function Party({ label, party }) {
  return (
    <div className="text-sm">
      <p className="text-xs font-medium tracking-wide text-ink-soft uppercase">{label}</p>
      <p className="mt-1 font-semibold">{party.legalName ?? party.name}</p>
      {party.address.map((line) => (
        <p key={line}>{line}</p>
      ))}
      {party.taxNumber && <p className="text-ink-soft">Tax number: {party.taxNumber}</p>}
      {party.email && <p className="text-ink-soft">{party.email}</p>}
    </div>
  )
}

function Meta({ label, value }) {
  return (
    <div>
      <dt className="text-xs font-medium tracking-wide text-ink-soft uppercase">{label}</dt>
      <dd className="mt-0.5 tabular-nums">{value}</dd>
    </div>
  )
}

function Total({ label, value }) {
  return (
    <div className="flex justify-between gap-4">
      <dt className="text-ink-soft">{label}</dt>
      <dd className="tabular-nums">{value}</dd>
    </div>
  )
}

function History({ invoiceId }) {
  const events = useQuery({
    queryKey: ['audit', 'invoice', invoiceId],
    queryFn: () => api(`/api/v1/audit-events?targetId=${invoiceId}&size=50`),
  })
  return (
    <Card title="History" className="mt-6">
      {events.isPending && <InlineLoader />}
      {events.isError && <Alert tone="error">{events.error.message}</Alert>}
      {events.isSuccess && (
        <ol className="space-y-2 text-sm">
          {events.data.items.map((e) => (
            <li key={e.id} className="flex flex-wrap justify-between gap-x-4">
              <span>
                <strong className="font-medium">{e.actorName ?? 'Someone'}</strong> {describeAuditEvent(e)}
              </span>
              <time dateTime={e.occurredAt} className="text-ink-soft">
                {formatDateTime(e.occurredAt)}
              </time>
            </li>
          ))}
        </ol>
      )}
    </Card>
  )
}

function daysBetween(fromIso, toIso) {
  const [a, b] = [fromIso, toIso].map((d) => {
    const [y, m, day] = d.split('-').map(Number)
    return Date.UTC(y, m - 1, day)
  })
  return Math.round((b - a) / 86_400_000)
}

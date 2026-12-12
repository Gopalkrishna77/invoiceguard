import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowLeft } from 'lucide-react'
import { useState } from 'react'
import { Link, useParams } from 'react-router'

import { Alert, Badge, Button, Card, InlineLoader, PageHeader, TextAreaField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { formatIsoDate, formatMoney } from '../../lib/money.js'
import { AllocationTable, allocationsToSend } from './AllocationTable.jsx'
import { METHODS } from './labels.js'

export function PaymentPage() {
  const { id } = useParams()
  const payment = useQuery({ queryKey: ['payment', id], queryFn: () => api(`/api/v1/payments/${id}`) })
  return (
    <>
      <Link to="/payments" className="mb-4 inline-flex items-center gap-1.5 text-sm text-ink-soft hover:text-ink">
        <ArrowLeft aria-hidden="true" className="size-4" /> Payments
      </Link>
      {payment.isPending ? (
        <InlineLoader />
      ) : payment.isError ? (
        <Alert tone="error">
          {payment.error.status === 404 ? 'This payment doesn’t exist, or you can’t see it.' : payment.error.message}
        </Alert>
      ) : (
        <PaymentDetail payment={payment.data} />
      )}
    </>
  )
}

function PaymentDetail({ payment: p }) {
  const queryClient = useQueryClient()
  const [panel, setPanel] = useState(null) // 'apply' or 'reverse'
  const refresh = (next) => {
    queryClient.setQueryData(['payment', p.id], next)
    for (const key of ['payments', 'invoices', 'invoice', 'customer', 'audit']) {
      queryClient.invalidateQueries({ queryKey: [key] })
    }
    setPanel(null)
  }
  const reversed = p.status === 'REVERSED'

  return (
    <>
      <PageHeader
        title={`${formatMoney(p.amount, p.currency)} from ${p.customer.name}`}
        description={`${METHODS[p.method]}${p.reference ? ` · ${p.reference}` : ''} · received ${formatIsoDate(p.receivedOn)}`}
        actions={
          <div className="flex flex-wrap gap-2">
            {p.canAllocate && <Button onClick={() => setPanel('apply')}>Apply credit</Button>}
            {p.canReverse && (
              <Button variant="secondary" onClick={() => setPanel('reverse')}>
                Reverse
              </Button>
            )}
          </div>
        }
      />

      <div className="space-y-6">
        {reversed && (
          <Alert tone="error">
            Reversed on {formatDateTime(p.reversedAt)}: {p.reversalReason}. Its invoices are owed again.
          </Alert>
        )}
        {panel === 'apply' && <ApplyCredit payment={p} onDone={refresh} onCancel={() => setPanel(null)} />}
        {panel === 'reverse' && <Reverse payment={p} onDone={refresh} onCancel={() => setPanel(null)} />}

        <Card title="Where the money went">
          {p.allocations.length === 0 ? (
            <p className="text-sm text-ink-soft">Not applied to any invoice yet.</p>
          ) : (
            <ul className="-my-2 divide-y divide-line">
              {p.allocations.map((a, n) => (
                <li key={n} className="flex justify-between gap-4 py-2.5">
                  <Link to={`/invoices/${a.invoiceId}`} className="font-medium underline">
                    {a.invoiceNumber}
                  </Link>
                  <span className={`tabular-nums ${reversed ? 'text-ink-soft line-through' : ''}`}>
                    {formatMoney(a.amount, p.currency)}
                  </span>
                </li>
              ))}
            </ul>
          )}
          <div className="mt-4 flex justify-between border-t border-line pt-3 text-sm">
            <span className="text-ink-soft">Left as credit</span>
            <span className="flex items-center gap-2 tabular-nums">
              {formatMoney(p.unallocated, p.currency)}
              {!reversed && Number(p.unallocated) > 0 && <Badge tone="wait">Unused</Badge>}
            </span>
          </div>
          {p.notes && <p className="mt-4 text-sm whitespace-pre-wrap text-ink-soft">{p.notes}</p>}
        </Card>
      </div>
    </>
  )
}

function ApplyCredit({ payment, onDone, onCancel }) {
  const [value, setValue] = useState({})
  const [error, setError] = useState(null)
  const apply = useMutation({
    mutationFn: () =>
      api(`/api/v1/payments/${payment.id}/allocations`, {
        method: 'POST',
        body: { allocations: allocationsToSend(value) },
      }),
    onSuccess: onDone,
    onError: (e) => setError(e.fieldErrors?.[0]?.message ?? e.message),
  })
  return (
    <Card title="Apply the unused credit">
      <AllocationTable
        customerId={payment.customer.id}
        currency={payment.currency}
        available={payment.unallocated}
        value={value}
        onChange={setValue}
        error={error}
      />
      <div className="mt-4 flex gap-3">
        <Button
          loading={apply.isPending}
          disabled={allocationsToSend(value).length === 0}
          onClick={() => apply.mutate()}
        >
          Apply
        </Button>
        <Button variant="ghost" onClick={onCancel}>
          Cancel
        </Button>
      </div>
    </Card>
  )
}

function Reverse({ payment, onDone, onCancel }) {
  const [reason, setReason] = useState('')
  const [error, setError] = useState(null)
  const reverse = useMutation({
    mutationFn: () => api(`/api/v1/payments/${payment.id}/reverse`, { method: 'POST', body: { reason } }),
    onSuccess: onDone,
    onError: (e) => setError(e.fieldErrors?.[0]?.message ?? e.message),
  })
  return (
    <Card>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault()
          if (!reason.trim()) setError('Give a reason. It is kept in the history.')
          else reverse.mutate()
        }}
      >
        <p className="font-semibold">Reverse this payment?</p>
        <p className="mt-1 text-sm text-ink-soft">
          Use this when the money didn’t arrive after all, such as a bounced cheque. The invoices it paid will be owed
          again.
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
          <Button type="submit" variant="danger" loading={reverse.isPending}>
            Reverse payment
          </Button>
          <Button variant="ghost" onClick={onCancel}>
            Cancel
          </Button>
        </div>
      </form>
    </Card>
  )
}

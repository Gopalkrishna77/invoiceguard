import { useQuery } from '@tanstack/react-query'

import { Alert, Button, InlineLoader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { fromUnits, minorUnits, spread, sum, toUnits } from '../../lib/decimal.js'
import { formatIsoDate, formatMoney } from '../../lib/money.js'

/**
 * The customer's open invoices, each with a box for how much of the money to apply to it.
 * `value` maps invoice IDs to amounts typed as text.
 */
export function AllocationTable({ customerId, currency, available, value, onChange, error }) {
  const open = useQuery({
    queryKey: ['invoices', 'open', customerId],
    queryFn: () => api(`/api/v1/invoices?${new URLSearchParams({ customerId, status: 'OUTSTANDING', size: 100 })}`),
    enabled: Boolean(customerId),
  })
  const places = minorUnits(currency)
  // Oldest due first; invoices due the same day go in number order.
  const invoices = [...(open.data?.items ?? [])].sort(
    (a, b) => a.dueDate.localeCompare(b.dueDate) || a.number.localeCompare(b.number),
  )
  const applied = sum(Object.values(value), places)
  const availableUnits = toUnits(available, places)
  const left = availableUnits === null ? null : availableUnits - applied

  function fillOldestFirst() {
    const parts = spread(
      available,
      invoices.map((i) => i.balance),
      places,
    )
    onChange(Object.fromEntries(invoices.map((i, n) => [i.id, parts[n]]).filter(([, amount]) => amount)))
  }

  if (!customerId) return <p className="text-sm text-ink-soft">Choose a customer to see what they owe.</p>
  if (open.isPending) return <InlineLoader label="Loading open invoices" />
  if (open.isError) return <Alert tone="error">{open.error.message}</Alert>
  if (invoices.length === 0) {
    return (
      <p className="text-sm text-ink-soft">This customer has no open invoices. The money will be kept as credit.</p>
    )
  }

  return (
    <div>
      <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
        <p className="text-sm text-ink-soft">Choose how much of the money goes to each invoice.</p>
        <Button
          variant="secondary"
          disabled={availableUnits === null || availableUnits <= 0n}
          onClick={fillOldestFirst}
        >
          Apply oldest first
        </Button>
      </div>
      {error && (
        <Alert tone="error" className="mb-3">
          {error}
        </Alert>
      )}
      <ul className="divide-y divide-line rounded-lg border border-line">
        {invoices.map((i) => (
          <li key={i.id} className="flex flex-wrap items-center justify-between gap-3 px-4 py-3">
            <div className="min-w-0">
              <p className="font-medium tabular-nums">{i.number}</p>
              <p className="text-sm text-ink-soft">
                Due {formatIsoDate(i.dueDate)} · {formatMoney(i.balance, i.currency)} owed
                {i.displayStatus === 'OVERDUE' && <span className="text-bad"> · overdue</span>}
              </p>
            </div>
            <input
              aria-label={`Amount for ${i.number}`}
              inputMode="decimal"
              placeholder="0.00"
              value={value[i.id] ?? ''}
              onChange={(e) => onChange({ ...value, [i.id]: e.target.value })}
              className="h-10 w-36 rounded-lg border border-line bg-surface px-2.5 text-right text-sm tabular-nums"
            />
          </li>
        ))}
      </ul>
      <p className="mt-3 text-right text-sm" aria-live="polite">
        Applied <strong className="tabular-nums">{formatMoney(fromUnits(applied, places), currency)}</strong>
        {left !== null && (
          <>
            {' · '}
            {left < 0n ? (
              <span className="text-bad">{formatMoney(fromUnits(-left, places), currency)} more than was paid</span>
            ) : (
              <span className="text-ink-soft">{formatMoney(fromUnits(left, places), currency)} left as credit</span>
            )}
          </>
        )}
      </p>
    </div>
  )
}

/** The amounts to send, skipping empty boxes. */
export function allocationsToSend(value) {
  return Object.entries(value)
    .filter(([, amount]) => amount && amount.trim() !== '')
    .map(([invoiceId, amount]) => ({ invoiceId, amount: amount.trim() }))
}

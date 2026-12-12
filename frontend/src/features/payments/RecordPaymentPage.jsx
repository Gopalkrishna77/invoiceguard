import { useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowLeft } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'

import {
  Alert,
  Button,
  Card,
  InlineLoader,
  PageHeader,
  SelectField,
  TextAreaField,
  TextField,
} from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { minorUnits, toUnits } from '../../lib/decimal.js'
import { todayIso } from '../../lib/money.js'
import { AllocationTable, allocationsToSend } from './AllocationTable.jsx'
import { METHODS } from './labels.js'

export function RecordPaymentPage() {
  const [params] = useSearchParams()
  const customers = useQuery({
    queryKey: ['customers', 'options'],
    queryFn: () => api('/api/v1/customers?size=100&sort=name'),
  })
  return (
    <>
      <Link to="/payments" className="mb-4 inline-flex items-center gap-1.5 text-sm text-ink-soft hover:text-ink">
        <ArrowLeft aria-hidden="true" className="size-4" /> Payments
      </Link>
      <PageHeader title="Record a payment" description="Money received from a customer, by any method." />
      {customers.isPending ? (
        <InlineLoader />
      ) : customers.isError ? (
        <Alert tone="error">{customers.error.message}</Alert>
      ) : (
        <PaymentForm
          customers={customers.data.items}
          initialCustomerId={params.get('customer') ?? ''}
          initialInvoiceId={params.get('invoice')}
          initialAmount={params.get('amount') ?? ''}
        />
      )}
    </>
  )
}

function PaymentForm({ customers, initialCustomerId, initialInvoiceId, initialAmount }) {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  // One key per form: a double click or a retry of this same payment is recorded once.
  const [idempotencyKey] = useState(() => crypto.randomUUID())
  const [form, setForm] = useState({
    customerId: initialCustomerId,
    amount: initialAmount,
    receivedOn: todayIso(),
    method: 'BANK_TRANSFER',
    reference: '',
    notes: '',
  })
  const [allocations, setAllocations] = useState(
    initialInvoiceId && initialAmount ? { [initialInvoiceId]: initialAmount } : {},
  )
  const [errors, setErrors] = useState({})
  const [formError, setFormError] = useState(null)
  const [saving, setSaving] = useState(false)

  const customer = customers.find((c) => c.id === form.customerId)
  const currency = customer?.currency ?? 'INR'
  const set = (field) => (e) => setForm({ ...form, [field]: e.target.value })

  function check() {
    const found = {}
    if (!form.customerId) found.customerId = 'Choose a customer.'
    const units = toUnits(form.amount, minorUnits(currency))
    if (units === null || units <= 0n)
      found.amount = `Enter the amount received, with at most ${minorUnits(currency)} decimals.`
    if (!form.receivedOn) found.receivedOn = 'Choose the date it arrived.'
    for (const a of allocationsToSend(allocations)) {
      const part = toUnits(a.amount, minorUnits(currency))
      if (part === null || part <= 0n) found.allocations = 'Each amount must be a positive number.'
    }
    return found
  }

  async function submit(e) {
    e.preventDefault()
    const found = check()
    setErrors(found)
    setFormError(null)
    if (Object.keys(found).length > 0) return
    setSaving(true)
    try {
      const saved = await api('/api/v1/payments', {
        method: 'POST',
        body: { ...form, idempotencyKey, allocations: allocationsToSend(allocations) },
      })
      for (const key of ['payments', 'invoices', 'invoice', 'customer', 'audit']) {
        queryClient.invalidateQueries({ queryKey: [key] })
      }
      navigate(`/payments/${saved.id}`, { replace: true })
    } catch (error) {
      const fields = {}
      for (const f of error.fieldErrors ?? [])
        fields[f.field.startsWith('allocations') ? 'allocations' : f.field] = f.message
      setErrors(fields)
      if (Object.keys(fields).length === 0) setFormError(error.message)
    } finally {
      setSaving(false)
    }
  }

  return (
    <form onSubmit={submit} noValidate className="space-y-6">
      {formError && <Alert tone="error">{formError}</Alert>}
      <Card>
        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField
            label="Customer"
            className="sm:col-span-2"
            value={form.customerId}
            error={errors.customerId}
            onChange={(e) => {
              setForm({ ...form, customerId: e.target.value })
              setAllocations({})
            }}
          >
            <option value="">Choose a customer</option>
            {customers.map((c) => (
              <option key={c.id} value={c.id}>
                {c.displayName} ({c.currency})
              </option>
            ))}
          </SelectField>
          <TextField
            label={`Amount received (${currency})`}
            inputMode="decimal"
            value={form.amount}
            error={errors.amount}
            onChange={set('amount')}
          />
          <TextField
            label="Date received"
            type="date"
            value={form.receivedOn}
            error={errors.receivedOn}
            onChange={set('receivedOn')}
          />
          <SelectField label="Method" value={form.method} onChange={set('method')}>
            {Object.entries(METHODS).map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </SelectField>
          <TextField
            label="Reference"
            hint="Such as a UTR, cheque or transaction number"
            value={form.reference}
            error={errors.reference}
            onChange={set('reference')}
          />
          <TextAreaField
            label="Notes"
            rows={2}
            className="sm:col-span-2"
            value={form.notes}
            error={errors.notes}
            onChange={set('notes')}
          />
        </div>
      </Card>

      <Card title="Apply to invoices" description="Anything not applied stays as the customer’s credit, to use later.">
        <AllocationTable
          customerId={form.customerId}
          currency={currency}
          available={form.amount}
          value={allocations}
          onChange={setAllocations}
          error={errors.allocations}
        />
      </Card>

      <Button type="submit" loading={saving}>
        Record payment
      </Button>
    </form>
  )
}

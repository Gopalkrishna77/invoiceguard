import { zodResolver } from '@hookform/resolvers/zod'
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowLeft, Plus, X } from 'lucide-react'
import { useEffect, useState } from 'react'
import { useFieldArray, useForm, useWatch } from 'react-hook-form'
import { Link, useNavigate, useParams, useSearchParams } from 'react-router'
import { z } from 'zod'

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
import { applyServerErrors } from '../../lib/forms.js'
import { trimRate } from '../../lib/labels.js'
import { addDays, formatMoney, todayIso, trimNumber } from '../../lib/money.js'
import { can, useMe } from '../auth/session.js'

const QUANTITY = /^\d{1,8}(\.\d{1,4})?$/
const PRICE = /^\d{1,15}(\.\d{1,4})?$/
const PERCENT = /^\d{1,3}(\.\d{1,4})?$/

const lineSchema = z.object({
  description: z.string().trim().min(1, 'Describe the work.').max(500, 'Use 500 characters or fewer.'),
  quantity: z
    .string()
    .trim()
    .regex(QUANTITY, 'Use a number, up to 4 decimals.')
    .refine((v) => Number(v) > 0, 'Use more than 0.'),
  unitPrice: z.string().trim().regex(PRICE, 'Use a price, up to 4 decimals.'),
  discountPercent: z
    .string()
    .trim()
    .refine((v) => v === '' || (PERCENT.test(v) && Number(v) <= 100), 'Use 0 to 100.'),
  taxCodeId: z.string(),
})

const schema = z
  .object({
    customerId: z.string().min(1, 'Choose a customer.'),
    issueDate: z.string().min(1, 'Choose the issue date.'),
    dueDate: z.string().min(1, 'Choose the due date.'),
    reference: z.string().trim().max(60, 'Use 60 characters or fewer.'),
    notes: z.string().trim().max(2000, 'Use 2000 characters or fewer.'),
    lines: z.array(lineSchema).max(200, 'Use at most 200 lines.'),
  })
  .refine((v) => !v.issueDate || !v.dueDate || v.dueDate >= v.issueDate, {
    path: ['dueDate'],
    message: 'The due date can’t be before the issue date.',
  })

const EMPTY_LINE = { description: '', quantity: '1', unitPrice: '', discountPercent: '', taxCodeId: '' }

function toForm(invoice, customerId) {
  if (!invoice) {
    const today = todayIso()
    return {
      customerId: customerId ?? '',
      issueDate: today,
      dueDate: today,
      reference: '',
      notes: '',
      lines: [EMPTY_LINE],
    }
  }
  return {
    customerId: invoice.customer.id,
    issueDate: invoice.issueDate,
    dueDate: invoice.dueDate,
    reference: invoice.reference ?? '',
    notes: invoice.notes ?? '',
    lines: invoice.lines.map((l) => ({
      description: l.description,
      quantity: trimNumber(l.quantity),
      unitPrice: trimNumber(l.unitPrice),
      discountPercent: Number(l.discountPercent) === 0 ? '' : trimNumber(l.discountPercent),
      taxCodeId: l.taxCodeId ?? '',
    })),
  }
}

function toRequest(values, version) {
  return {
    ...values,
    lines: values.lines.map((l) => ({
      ...l,
      discountPercent: l.discountPercent === '' ? null : l.discountPercent,
      taxCodeId: l.taxCodeId || null,
    })),
    version,
  }
}

export function InvoiceEditorPage() {
  const { id } = useParams()
  const [params] = useSearchParams()
  const invoice = useQuery({ queryKey: ['invoice', id], queryFn: () => api(`/api/v1/invoices/${id}`), enabled: !!id })
  const customers = useQuery({
    queryKey: ['customers', 'options'],
    queryFn: () => api('/api/v1/customers?size=100&sort=name'),
  })
  const taxCodes = useQuery({ queryKey: ['tax-codes', false], queryFn: () => api('/api/v1/tax-codes') })

  const loading = (id && invoice.isPending) || customers.isPending || taxCodes.isPending
  const error = invoice.error ?? customers.error ?? taxCodes.error

  return (
    <>
      <Link
        to={id ? `/invoices/${id}` : '/invoices'}
        className="mb-4 inline-flex items-center gap-1.5 text-sm text-ink-soft hover:text-ink"
      >
        <ArrowLeft aria-hidden="true" className="size-4" /> {id ? 'Back to the invoice' : 'Invoices'}
      </Link>
      {loading ? (
        <InlineLoader />
      ) : error ? (
        <Alert tone="error">{error.message}</Alert>
      ) : invoice.data && !invoice.data.actions.edit ? (
        <Alert tone="info">
          This invoice can’t be edited. <Link to={`/invoices/${id}`}>Go to the invoice</Link>.
        </Alert>
      ) : (
        <EditorForm
          invoice={invoice.data ?? null}
          initialCustomerId={params.get('customer')}
          customers={customers.data.items}
          taxCodes={taxCodes.data}
        />
      )}
    </>
  )
}

function EditorForm({ invoice, initialCustomerId, customers, taxCodes }) {
  const { data: me } = useMe()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [formError, setFormError] = useState(null)
  const [dueTouched, setDueTouched] = useState(Boolean(invoice))
  const {
    register,
    handleSubmit,
    setError,
    setValue,
    control,
    formState: { errors, isSubmitting },
  } = useForm({ resolver: zodResolver(schema), defaultValues: toForm(invoice, initialCustomerId) })
  const lines = useFieldArray({ control, name: 'lines' })
  const values = useWatch({ control })

  // Set the due date from the customer's payment terms, until someone picks a date themselves.
  const customer = useQuery({
    queryKey: ['customer', values.customerId],
    queryFn: () => api(`/api/v1/customers/${values.customerId}`),
    enabled: Boolean(values.customerId),
  })
  const terms = customer.data?.effectivePaymentTermsDays
  useEffect(() => {
    if (!dueTouched && terms !== undefined && values.issueDate) {
      setValue('dueDate', addDays(values.issueDate, terms))
    }
  }, [dueTouched, terms, values.issueDate, setValue])

  const preview = usePreview(values)
  const canIssue = can(me, 'ISSUE_INVOICES')
  const dueField = register('dueDate')

  async function save(formValues, { thenIssue }) {
    setFormError(null)
    let saved
    try {
      saved = await api(invoice ? `/api/v1/invoices/${invoice.id}` : '/api/v1/invoices', {
        method: invoice ? 'PUT' : 'POST',
        body: toRequest(formValues, invoice?.version),
      })
      queryClient.setQueryData(['invoice', saved.id], saved)
      queryClient.invalidateQueries({ queryKey: ['invoices'] })
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
      return
    }
    if (thenIssue) {
      try {
        const issued = await api(`/api/v1/invoices/${saved.id}/issue`, { method: 'POST' })
        queryClient.setQueryData(['invoice', saved.id], issued)
      } catch (error) {
        // The draft is saved; stay here so the problem can be fixed.
        setFormError(applyServerErrors(error, setError) ?? 'The draft was saved, but couldn’t be issued.')
        if (!invoice) navigate(`/invoices/${saved.id}/edit`, { replace: true })
        return
      }
    }
    navigate(`/invoices/${saved.id}`, { replace: !invoice })
  }

  return (
    <>
      <PageHeader
        title={invoice ? 'Edit draft invoice' : 'New invoice'}
        description="Totals are worked out on the server as you type."
      />
      <form noValidate onSubmit={handleSubmit((v) => save(v, { thenIssue: false }))} className="space-y-6">
        {formError && <Alert tone="error">{formError}</Alert>}

        <Card>
          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            <SelectField
              label="Customer"
              className="sm:col-span-2"
              error={errors.customerId?.message}
              {...register('customerId')}
            >
              <option value="">Choose a customer</option>
              {customers.map((c) => (
                <option key={c.id} value={c.id}>
                  {c.displayName} ({c.currency})
                </option>
              ))}
            </SelectField>
            <TextField
              label="Reference"
              hint="Such as a PO number"
              error={errors.reference?.message}
              {...register('reference')}
            />
            <div />
            <TextField label="Issue date" type="date" error={errors.issueDate?.message} {...register('issueDate')} />
            <TextField
              label="Due date"
              type="date"
              hint={!dueTouched && terms !== undefined ? `${terms} days after issue` : undefined}
              error={errors.dueDate?.message}
              {...dueField}
              onChange={(e) => {
                setDueTouched(true)
                dueField.onChange(e)
              }}
            />
          </div>
          {customers.length === 0 && (
            <Alert tone="info" className="mt-4">
              You have no customers yet. <Link to="/customers/new">Add one first</Link>.
            </Alert>
          )}
        </Card>

        <Card title="Lines">
          <LineHeader />
          <ol className="space-y-4 sm:space-y-2">
            {lines.fields.map((field, i) => (
              <LineRow
                key={field.id}
                index={i}
                register={register}
                errors={errors.lines?.[i]}
                taxCodes={taxCodes}
                amount={preview.lineAmount(i)}
                currency={preview.currency}
                canRemove={lines.fields.length > 1}
                onRemove={() => lines.remove(i)}
              />
            ))}
          </ol>
          {errors.lines?.message && <p className="mt-2 text-sm text-bad">{errors.lines.message}</p>}
          <Button variant="secondary" className="mt-4" onClick={() => lines.append(EMPTY_LINE)}>
            <Plus aria-hidden="true" className="size-4" />
            Add a line
          </Button>

          <Totals preview={preview} />
        </Card>

        <Card>
          <TextAreaField
            label="Notes"
            hint="Printed on the invoice, for example payment instructions"
            error={errors.notes?.message}
            {...register('notes')}
          />
        </Card>

        <div className="flex flex-wrap gap-3">
          <Button type="submit" variant={canIssue ? 'secondary' : 'primary'} loading={isSubmitting}>
            Save draft
          </Button>
          {canIssue && (
            <Button
              loading={isSubmitting}
              onClick={handleSubmit((v) => save(v, { thenIssue: true }))}
              disabled={values.lines?.length === 0}
            >
              Save and issue
            </Button>
          )}
        </div>
        {canIssue && (
          <p className="text-sm text-ink-soft">
            Issuing gives the invoice its number and locks it. After that it can only be voided or written off.
          </p>
        )}
      </form>
    </>
  )
}

const LINE_GRID = 'sm:grid-cols-[minmax(0,1fr)_5.5rem_7.5rem_5rem_9rem_7.5rem_2.5rem]'

function LineHeader() {
  return (
    <div
      aria-hidden="true"
      className={`mb-2 hidden gap-2 text-xs font-medium tracking-wide text-ink-soft uppercase sm:grid ${LINE_GRID}`}
    >
      <span>Description</span>
      <span>Qty</span>
      <span>Price</span>
      <span>Disc. %</span>
      <span>Tax</span>
      <span className="text-right">Amount</span>
      <span />
    </div>
  )
}

const INPUT = 'h-10 w-full rounded-lg border border-line bg-surface px-2.5 text-sm aria-invalid:border-bad'

function LineRow({ index, register, errors, taxCodes, amount, currency, canRemove, onRemove }) {
  const n = index + 1
  const field = (name, label, props = {}) => (
    <div className="min-w-0">
      <label className="mb-1 block text-xs text-ink-soft sm:sr-only" htmlFor={`line-${index}-${name}`}>
        {label}
      </label>
      <input
        id={`line-${index}-${name}`}
        aria-label={`Line ${n} ${label.toLowerCase()}`}
        aria-invalid={errors?.[name] ? true : undefined}
        className={INPUT}
        {...props}
        {...register(`lines.${index}.${name}`)}
      />
      {errors?.[name] && <p className="mt-1 text-xs text-bad">{errors[name].message}</p>}
    </div>
  )
  return (
    <li className={`grid grid-cols-2 gap-2 rounded-lg border border-line p-3 sm:border-0 sm:p-0 ${LINE_GRID}`}>
      <div className="col-span-2 sm:col-span-1">
        {field('description', 'Description', { placeholder: 'What is it for?' })}
      </div>
      {field('quantity', 'Quantity', { inputMode: 'decimal', className: `${INPUT} text-right` })}
      {field('unitPrice', 'Price', { inputMode: 'decimal', className: `${INPUT} text-right`, placeholder: '0.00' })}
      {field('discountPercent', 'Discount', {
        inputMode: 'decimal',
        className: `${INPUT} text-right`,
        placeholder: '0',
      })}
      <div className="min-w-0">
        <label className="mb-1 block text-xs text-ink-soft sm:sr-only" htmlFor={`line-${index}-taxCodeId`}>
          Tax
        </label>
        <select
          id={`line-${index}-taxCodeId`}
          aria-label={`Line ${n} tax`}
          aria-invalid={errors?.taxCodeId ? true : undefined}
          className={`${INPUT} cursor-pointer`}
          {...register(`lines.${index}.taxCodeId`)}
        >
          <option value="">No tax</option>
          {taxCodes.map((t) => (
            <option key={t.id} value={t.id}>
              {t.name}
            </option>
          ))}
        </select>
        {errors?.taxCodeId && <p className="mt-1 text-xs text-bad">{errors.taxCodeId.message}</p>}
      </div>
      <p
        className="flex h-10 items-center justify-end text-sm font-medium tabular-nums"
        aria-label={`Line ${n} amount`}
      >
        {amount === null ? '—' : formatMoney(amount, currency)}
      </p>
      <div className="flex items-start justify-end">
        <Button variant="ghost" disabled={!canRemove} onClick={onRemove} aria-label={`Remove line ${n}`}>
          <X aria-hidden="true" className="size-4" />
        </Button>
      </div>
    </li>
  )
}

function Totals({ preview }) {
  const p = preview.data
  return (
    <div aria-live="polite" className="mt-6 ml-auto w-full max-w-sm space-y-1.5 border-t border-line pt-4 text-sm">
      {!p ? (
        <p className="text-ink-soft">Add a price to see the total.</p>
      ) : (
        <dl className="space-y-1.5">
          <Row label="Subtotal" value={formatMoney(p.subtotal, p.currency)} />
          {Number(p.discountTotal) !== 0 && (
            <Row label="Discounts" value={`−${formatMoney(p.discountTotal, p.currency)}`} />
          )}
          {p.taxSummary.map((t) => (
            <Row
              key={`${t.name}-${t.rate}`}
              label={`${t.name} ${trimRate(t.rate)}%`}
              value={formatMoney(t.amount, p.currency)}
            />
          ))}
          <div className="flex justify-between border-t border-line pt-2 text-base font-semibold">
            <dt>Total</dt>
            <dd className="tabular-nums">{formatMoney(p.total, p.currency)}</dd>
          </div>
        </dl>
      )}
      {preview.isFetching && <p className="text-xs text-ink-soft">Updating…</p>}
    </div>
  )
}

function Row({ label, value }) {
  return (
    <div className="flex justify-between gap-4">
      <dt className="text-ink-soft">{label}</dt>
      <dd className="tabular-nums">{value}</dd>
    </div>
  )
}

/**
 * Asks the server for totals as the lines change, shortly after typing stops. Only lines with
 * valid numbers are sent; the others show no amount yet.
 */
function usePreview(values) {
  // Recomputed on every render on purpose: the form library reuses the same values object, so
  // memoising on it would miss changes. The work is tiny.
  const payload = (() => {
    const index = []
    const lines = []
    ;(values.lines ?? []).forEach((l, i) => {
      const ok =
        QUANTITY.test(l.quantity?.trim() ?? '') &&
        Number(l.quantity) > 0 &&
        PRICE.test(l.unitPrice?.trim() ?? '') &&
        (l.discountPercent?.trim() === '' ||
          (PERCENT.test(l.discountPercent?.trim() ?? '') && Number(l.discountPercent) <= 100))
      if (ok) {
        index.push(i)
        lines.push({
          quantity: l.quantity.trim(),
          unitPrice: l.unitPrice.trim(),
          discountPercent: l.discountPercent?.trim() || null,
          taxCodeId: l.taxCodeId || null,
        })
      }
    })
    return { body: { customerId: values.customerId || null, lines }, index }
  })()

  // The line mapping travels with the request, so a result is never shown against the wrong lines.
  const settled = JSON.parse(useDebounced(JSON.stringify(payload), 300))
  const query = useQuery({
    queryKey: ['invoice-preview', settled.body],
    queryFn: () => api('/api/v1/invoices/preview', { method: 'POST', body: settled.body }),
    enabled: settled.body.lines.length > 0,
    placeholderData: keepPreviousData,
  })
  const data = payload.body.lines.length > 0 ? query.data : null
  return {
    data,
    isFetching: query.isFetching,
    currency: data?.currency ?? 'INR',
    lineAmount: (i) => {
      if (!data || query.isPlaceholderData) return null
      const at = settled.index.indexOf(i)
      // Before tax, as on the invoice itself; tax is shown in the totals.
      return at === -1 || !data.lines[at] ? null : data.lines[at].net
    },
  }
}

function useDebounced(value, delay) {
  const [settled, setSettled] = useState(value)
  useEffect(() => {
    const timer = setTimeout(() => setSettled(value), delay)
    return () => clearTimeout(timer)
  }, [value, delay])
  return settled
}

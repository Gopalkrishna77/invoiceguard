import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Percent, Plus, X } from 'lucide-react'
import { useState } from 'react'
import { useFieldArray, useForm, useWatch } from 'react-hook-form'
import { z } from 'zod'

import { Alert, Badge, Button, Card, EmptyState, InlineLoader, PageHeader, TextField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { applyServerErrors } from '../../lib/forms.js'
import { trimRate } from '../../lib/labels.js'
import { can, useMe } from '../auth/session.js'

const RATE = /^\d{1,3}(\.\d{1,4})?$/

const schema = z.object({
  name: z.string().trim().min(1, 'Enter a name.').max(60, 'Use 60 characters or fewer.'),
  description: z.string().trim().max(200, 'Use 200 characters or fewer.'),
  components: z
    .array(
      z.object({
        name: z.string().trim().min(1, 'Name this part.').max(40, 'Use 40 characters or fewer.'),
        rate: z
          .string()
          .trim()
          .regex(RATE, 'Enter a percentage, such as 9 or 2.5.')
          .refine((v) => Number(v) <= 100, 'Use a rate from 0 to 100.'),
      }),
    )
    .min(1, 'Add at least one part.')
    .max(4, 'Use at most 4 parts.'),
})

/**
 * Adds rates as whole ten-thousandths, so 0.1 + 0.2 is exactly 0.3. This is only a preview;
 * the server's total is the one that counts.
 */
function addRates(rates) {
  const total = rates.reduce((sum, r) => (RATE.test(r ?? '') ? sum + Math.round(Number(r) * 10_000) : sum), 0)
  return trimRate((total / 10_000).toFixed(4))
}

export function TaxCodesPage() {
  const { data: me } = useMe()
  const editable = can(me, 'MANAGE_SETTINGS')
  const [showArchived, setShowArchived] = useState(false)
  const [editing, setEditing] = useState(null) // null, 'new', or a tax code
  const taxCodes = useQuery({
    queryKey: ['tax-codes', showArchived],
    queryFn: () => api(`/api/v1/tax-codes?includeArchived=${showArchived}`),
  })

  return (
    <>
      <PageHeader
        title="Tax codes"
        description="The taxes you charge. Each code can combine parts, such as CGST 9% and SGST 9%. Check your setup with an accountant."
        actions={
          editable &&
          editing === null && (
            <Button onClick={() => setEditing('new')}>
              <Plus aria-hidden="true" className="size-4" />
              New tax code
            </Button>
          )
        }
      />

      {editing !== null && (
        <TaxCodeEditor
          key={editing === 'new' ? 'new' : editing.id}
          taxCode={editing === 'new' ? null : editing}
          onDone={() => setEditing(null)}
        />
      )}

      <Card
        title="Your tax codes"
        actions={
          <label className="flex cursor-pointer items-center gap-2 text-sm text-ink-soft">
            <input type="checkbox" checked={showArchived} onChange={(e) => setShowArchived(e.target.checked)} />
            Show archived
          </label>
        }
      >
        {taxCodes.isPending && <InlineLoader />}
        {taxCodes.isError && <Alert tone="error">{taxCodes.error.message}</Alert>}
        {taxCodes.isSuccess && taxCodes.data.length === 0 && (
          <EmptyState icon={Percent} title="No tax codes yet">
            {editable
              ? 'Add the taxes you charge, so they can be picked on invoices.'
              : 'An owner or finance admin can add them.'}
          </EmptyState>
        )}
        {taxCodes.isSuccess && taxCodes.data.length > 0 && (
          <ul className="-my-3 divide-y divide-line">
            {taxCodes.data.map((t) => (
              <TaxCodeRow key={t.id} taxCode={t} editable={editable} onEdit={() => setEditing(t)} />
            ))}
          </ul>
        )}
      </Card>
    </>
  )
}

function TaxCodeRow({ taxCode, editable, onEdit }) {
  const queryClient = useQueryClient()
  const toggle = useMutation({
    mutationFn: () =>
      api(`/api/v1/tax-codes/${taxCode.id}/${taxCode.archived ? 'restore' : 'archive'}`, { method: 'POST' }),
    onSettled: () => queryClient.invalidateQueries({ queryKey: ['tax-codes'] }),
  })
  return (
    <li className="flex flex-wrap items-center justify-between gap-3 py-3">
      <div className="min-w-0">
        <p className="flex items-center gap-2 font-medium">
          {taxCode.name}
          {taxCode.archived && <Badge>Archived</Badge>}
        </p>
        <p className="text-sm text-ink-soft">
          {taxCode.components.map((c) => `${c.name} ${trimRate(c.rate)}%`).join(' + ')}
          {taxCode.components.length > 1 && ` = ${trimRate(taxCode.totalRate)}%`}
          {taxCode.description && ` · ${taxCode.description}`}
        </p>
      </div>
      {editable && (
        <div className="flex gap-2">
          {!taxCode.archived && (
            <Button variant="secondary" onClick={onEdit} aria-label={`Edit ${taxCode.name}`}>
              Edit
            </Button>
          )}
          <Button
            variant="ghost"
            loading={toggle.isPending}
            onClick={() => toggle.mutate()}
            aria-label={`${taxCode.archived ? 'Restore' : 'Archive'} ${taxCode.name}`}
          >
            {taxCode.archived ? 'Restore' : 'Archive'}
          </Button>
        </div>
      )}
    </li>
  )
}

function TaxCodeEditor({ taxCode, onDone }) {
  const queryClient = useQueryClient()
  const [formError, setFormError] = useState(null)
  const {
    register,
    handleSubmit,
    setError,
    control,
    formState: { errors, isSubmitting },
  } = useForm({
    resolver: zodResolver(schema),
    defaultValues: taxCode
      ? {
          name: taxCode.name,
          description: taxCode.description ?? '',
          components: taxCode.components.map((c) => ({ name: c.name, rate: trimRate(c.rate) })),
        }
      : { name: '', description: '', components: [{ name: '', rate: '' }] },
  })
  const { fields, append, remove } = useFieldArray({ control, name: 'components' })
  const rates = useWatch({ control, name: 'components' }).map((c) => c.rate)

  async function onSubmit(values) {
    setFormError(null)
    try {
      await api(taxCode ? `/api/v1/tax-codes/${taxCode.id}` : '/api/v1/tax-codes', {
        method: taxCode ? 'PUT' : 'POST',
        body: values,
      })
      queryClient.invalidateQueries({ queryKey: ['tax-codes'] })
      onDone()
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  return (
    <Card title={taxCode ? `Edit ${taxCode.name}` : 'New tax code'} className="mb-6">
      <form onSubmit={handleSubmit(onSubmit)} noValidate className="space-y-5">
        {formError && <Alert tone="error">{formError}</Alert>}
        {taxCode && <Alert tone="info">Invoices already issued keep the rates they were issued with.</Alert>}
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField label="Name" hint="For example GST 18%" error={errors.name?.message} {...register('name')} />
          <TextField
            label="Description"
            hint="Optional, for your team"
            error={errors.description?.message}
            {...register('description')}
          />
        </div>

        <fieldset>
          <legend className="text-sm font-medium">Parts</legend>
          {errors.components?.message && <p className="mt-1 text-sm text-bad">{errors.components.message}</p>}
          <ol className="mt-2 space-y-3">
            {fields.map((field, i) => (
              <li key={field.id} className="grid grid-cols-[minmax(0,1fr)_7rem_auto] items-start gap-3">
                <TextField
                  label={`Part ${i + 1} name`}
                  placeholder="CGST"
                  error={errors.components?.[i]?.name?.message}
                  {...register(`components.${i}.name`)}
                />
                <TextField
                  label="Rate %"
                  inputMode="decimal"
                  placeholder="9"
                  error={errors.components?.[i]?.rate?.message}
                  {...register(`components.${i}.rate`)}
                />
                <Button
                  variant="ghost"
                  className="mt-7"
                  disabled={fields.length === 1}
                  onClick={() => remove(i)}
                  aria-label={`Remove part ${i + 1}`}
                >
                  <X aria-hidden="true" className="size-4" />
                </Button>
              </li>
            ))}
          </ol>
          <div className="mt-3 flex flex-wrap items-center justify-between gap-3">
            <Button variant="secondary" disabled={fields.length >= 4} onClick={() => append({ name: '', rate: '' })}>
              <Plus aria-hidden="true" className="size-4" />
              Add a part
            </Button>
            <p className="text-sm">
              Total <strong className="tabular-nums">{addRates(rates)}%</strong>
            </p>
          </div>
        </fieldset>

        <div className="flex gap-3 border-t border-line pt-5">
          <Button type="submit" loading={isSubmitting}>
            {taxCode ? 'Save changes' : 'Add tax code'}
          </Button>
          <Button variant="ghost" onClick={onDone}>
            Cancel
          </Button>
        </div>
      </form>
    </Card>
  )
}

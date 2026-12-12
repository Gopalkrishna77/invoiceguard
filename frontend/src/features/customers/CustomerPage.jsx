import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowLeft, Plus, X } from 'lucide-react'
import { useState } from 'react'
import { useFieldArray, useForm } from 'react-hook-form'
import { Link, useNavigate, useParams } from 'react-router'
import { z } from 'zod'

import {
  Alert,
  Badge,
  Button,
  Card,
  FormSection,
  InlineLoader,
  PageHeader,
  SelectField,
  TextAreaField,
  TextField,
} from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { applyServerErrors, optionalDaysField, optionalEmailField } from '../../lib/forms.js'
import { formatMoney } from '../../lib/money.js'
import { useOrganization, useReference } from '../../lib/reference.js'
import { can, useMe } from '../auth/session.js'

const optional = (max) => z.string().trim().max(max, `Use ${max} characters or fewer.`)

const schema = z.object({
  displayName: z.string().trim().min(1, 'Enter the customer’s name.').max(120, 'Use 120 characters or fewer.'),
  legalName: optional(200),
  email: optionalEmailField,
  phone: optional(40),
  taxNumber: optional(50),
  addressLine1: optional(200),
  addressLine2: optional(200),
  city: optional(100),
  region: optional(100),
  postalCode: optional(20),
  countryCode: z.string(),
  currency: z.string().min(1, 'Choose a currency.'),
  paymentTermsDays: optionalDaysField,
  notes: optional(2000),
  accountManagerId: z.string(),
  billingContact: z.string(),
  contacts: z
    .array(
      z.object({
        name: z.string().trim().min(1, 'Enter the contact’s name.').max(100, 'Use 100 characters or fewer.'),
        email: optionalEmailField,
        phone: optional(40),
        jobTitle: optional(100),
      }),
    )
    .max(20, 'Add at most 20 contacts.'),
})

const EMPTY_CONTACT = { name: '', email: '', phone: '', jobTitle: '' }

function toForm(customer, organization) {
  if (!customer) {
    return {
      ...Object.fromEntries(Object.keys(schema.shape).map((k) => [k, ''])),
      currency: organization.profile.defaultCurrency,
      countryCode: organization.profile.countryCode ?? '',
      contacts: [],
    }
  }
  const text = (v) => (v === null || v === undefined ? '' : String(v))
  return {
    displayName: customer.displayName,
    legalName: text(customer.legalName),
    email: text(customer.email),
    phone: text(customer.phone),
    taxNumber: text(customer.taxNumber),
    addressLine1: text(customer.addressLine1),
    addressLine2: text(customer.addressLine2),
    city: text(customer.city),
    region: text(customer.region),
    postalCode: text(customer.postalCode),
    countryCode: text(customer.countryCode),
    currency: customer.currency,
    paymentTermsDays: text(customer.paymentTermsDays),
    notes: text(customer.notes),
    accountManagerId: customer.accountManager?.id ?? '',
    billingContact: String(customer.contacts.findIndex((c) => c.billing)),
    contacts: customer.contacts.map((c) => ({
      name: c.name,
      email: text(c.email),
      phone: text(c.phone),
      jobTitle: text(c.jobTitle),
    })),
  }
}

function toRequest({ billingContact, contacts, accountManagerId, ...rest }) {
  return {
    ...rest,
    accountManagerId: accountManagerId || null,
    contacts: contacts.map((c, i) => ({ ...c, billing: String(i) === billingContact })),
  }
}

/** Both "new customer" and an existing customer's page. */
export function CustomerPage() {
  const { id } = useParams()
  const isNew = id === undefined
  const customer = useQuery({
    queryKey: ['customer', id],
    queryFn: () => api(`/api/v1/customers/${id}`),
    enabled: !isNew,
  })
  const organization = useOrganization()
  const reference = useReference()

  const loading = (!isNew && customer.isPending) || organization.isPending || reference.isPending
  const error = customer.error ?? organization.error ?? reference.error

  return (
    <>
      <Link to="/customers" className="mb-4 inline-flex items-center gap-1.5 text-sm text-ink-soft hover:text-ink">
        <ArrowLeft aria-hidden="true" className="size-4" /> Customers
      </Link>
      {loading ? (
        <InlineLoader />
      ) : error ? (
        <>
          <PageHeader title="Customer" />
          <Alert tone="error">
            {error.status === 404 ? 'This customer doesn’t exist, or isn’t assigned to you.' : error.message}
          </Alert>
        </>
      ) : (
        <CustomerForm
          key={customer.data?.id ?? 'new'}
          customer={isNew ? null : customer.data}
          organization={organization.data}
          reference={reference.data}
        />
      )}
    </>
  )
}

function CustomerForm({ customer, organization, reference }) {
  const { data: me } = useMe()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [notice, setNotice] = useState(null)
  const [formError, setFormError] = useState(null)
  const editable = customer ? customer.editable : can(me, 'EDIT_CUSTOMERS')
  const canAssign = can(me, 'VIEW_ALL_CUSTOMERS') && editable

  const members = useQuery({
    queryKey: ['members', 'all'],
    queryFn: () => api('/api/v1/members?size=100'),
    enabled: canAssign,
  })

  const {
    register,
    handleSubmit,
    setError,
    control,
    reset,
    getValues,
    setValue,
    formState: { errors, isSubmitting, isDirty },
  } = useForm({ resolver: zodResolver(schema), defaultValues: toForm(customer, organization) })
  const contacts = useFieldArray({ control, name: 'contacts' })

  async function onSubmit(values) {
    setNotice(null)
    setFormError(null)
    try {
      const saved = await api(customer ? `/api/v1/customers/${customer.id}` : '/api/v1/customers', {
        method: customer ? 'PUT' : 'POST',
        body: toRequest(values),
      })
      queryClient.invalidateQueries({ queryKey: ['customers'] })
      queryClient.setQueryData(['customer', saved.id], saved)
      if (customer) {
        reset(toForm(saved, organization))
        setNotice('Saved.')
      } else navigate(`/customers/${saved.id}`, { replace: true })
    } catch (error) {
      setFormError(applyServerErrors(error, setError))
    }
  }

  const archive = useMutation({
    mutationFn: () =>
      api(`/api/v1/customers/${customer.id}/${customer.archived ? 'restore' : 'archive'}`, { method: 'POST' }),
    onSuccess: (saved) => {
      queryClient.setQueryData(['customer', saved.id], saved)
      queryClient.invalidateQueries({ queryKey: ['customers'] })
    },
  })

  const terms = organization.profile.paymentTermsDays
  const activeMembers = members.data?.items.filter((m) => m.status === 'ACTIVE') ?? []

  return (
    <>
      <PageHeader
        title={customer ? customer.displayName : 'New customer'}
        description={
          customer
            ? customer.accountManager
              ? `Account manager: ${customer.accountManager.name}`
              : 'No account manager'
            : 'Only the name and currency are required. You can add the rest later.'
        }
        actions={
          customer && (
            <div className="flex flex-wrap items-center gap-3">
              {customer.archived && <Badge>Archived</Badge>}
              {can(me, 'RECORD_PAYMENTS') && (
                <Link
                  to={`/payments/new?customer=${customer.id}`}
                  className="inline-flex min-h-10 items-center gap-2 rounded-lg border border-line bg-surface px-4 text-sm font-medium hover:bg-ground"
                >
                  Record payment
                </Link>
              )}
              {!customer.archived && can(me, 'EDIT_DRAFT_INVOICES') && (
                <Link
                  to={`/invoices/new?customer=${customer.id}`}
                  className="inline-flex min-h-10 items-center gap-2 rounded-lg bg-brand px-4 text-sm font-medium text-on-brand hover:opacity-90"
                >
                  <Plus aria-hidden="true" className="size-4" /> New invoice
                </Link>
              )}
              {editable && (
                <Button variant="secondary" loading={archive.isPending} onClick={() => archive.mutate()}>
                  {customer.archived ? 'Restore' : 'Archive'}
                </Button>
              )}
            </div>
          )
        }
      />
      {archive.isError && (
        <Alert tone="error" className="mb-4">
          {archive.error.message}
        </Alert>
      )}
      {customer && <AccountSummary customer={customer} />}
      {customer?.archived && (
        <Alert tone="info" className="mb-4">
          Archived customers are hidden from lists and can’t be chosen for new invoices. Their history is kept.
        </Alert>
      )}

      <Card>
        <form onSubmit={handleSubmit(onSubmit)} noValidate>
          <fieldset disabled={!editable} className="min-w-0">
            <legend className="sr-only">Customer details</legend>
            <FormSection title="Customer">
              <TextField
                label="Name"
                hint="As you refer to them"
                className="sm:col-span-2"
                error={errors.displayName?.message}
                {...register('displayName')}
              />
              <TextField
                label="Legal name"
                hint="For invoices, if different"
                error={errors.legalName?.message}
                {...register('legalName')}
              />
              <TextField label="Tax registration number" error={errors.taxNumber?.message} {...register('taxNumber')} />
              <TextField label="Email" type="email" error={errors.email?.message} {...register('email')} />
              <TextField label="Phone" type="tel" error={errors.phone?.message} {...register('phone')} />
            </FormSection>

            <FormSection title="Billing address">
              <TextField
                label="Address line 1"
                className="sm:col-span-2"
                error={errors.addressLine1?.message}
                {...register('addressLine1')}
              />
              <TextField
                label="Address line 2"
                className="sm:col-span-2"
                error={errors.addressLine2?.message}
                {...register('addressLine2')}
              />
              <TextField label="City" error={errors.city?.message} {...register('city')} />
              <TextField label="State or region" error={errors.region?.message} {...register('region')} />
              <TextField label="Postal code" error={errors.postalCode?.message} {...register('postalCode')} />
              <SelectField label="Country" error={errors.countryCode?.message} {...register('countryCode')}>
                <option value="">Not set</option>
                {reference.countries.map((c) => (
                  <option key={c.code} value={c.code}>
                    {c.name}
                  </option>
                ))}
              </SelectField>
            </FormSection>

            <FormSection title="Invoicing">
              <SelectField label="Currency" error={errors.currency?.message} {...register('currency')}>
                {reference.currencies.map((c) => (
                  <option key={c.code} value={c.code}>
                    {c.code} · {c.name}
                  </option>
                ))}
              </SelectField>
              <TextField
                label="Payment terms (days)"
                hint={`Leave empty to use your default of ${terms} days`}
                inputMode="numeric"
                error={errors.paymentTermsDays?.message}
                {...register('paymentTermsDays')}
              />
              {canAssign ? (
                <SelectField
                  label="Account manager"
                  hint="Sales managers only see customers assigned to them"
                  className="sm:col-span-2"
                  error={errors.accountManagerId?.message}
                  {...register('accountManagerId')}
                >
                  <option value="">Nobody</option>
                  {activeMembers.map((m) => (
                    <option key={m.id} value={m.id}>
                      {m.fullName}
                    </option>
                  ))}
                </SelectField>
              ) : null}
            </FormSection>

            <ContactsSection
              contacts={contacts}
              register={register}
              errors={errors}
              editable={editable}
              onRemove={(i) => {
                // Keep the billing choice on the same person when an earlier contact is removed.
                const billing = getValues('billingContact')
                if (billing !== '') {
                  const b = Number(billing)
                  setValue('billingContact', b === i ? '' : String(b > i ? b - 1 : b), { shouldDirty: true })
                }
                contacts.remove(i)
              }}
            />

            <FormSection title="Notes" description="Only your team sees these.">
              <TextAreaField
                label="Notes"
                className="sm:col-span-2"
                error={errors.notes?.message}
                {...register('notes')}
              />
            </FormSection>
          </fieldset>

          {editable && (
            <div className="flex flex-wrap items-center gap-4 border-t border-line pt-5">
              <Button type="submit" loading={isSubmitting} disabled={customer && !isDirty}>
                {customer ? 'Save changes' : 'Add customer'}
              </Button>
              {notice && !isDirty && (
                <span role="status" className="text-sm text-good">
                  {notice}
                </span>
              )}
              {formError && <Alert tone="error">{formError}</Alert>}
            </div>
          )}
        </form>
      </Card>
    </>
  )
}

function AccountSummary({ customer }) {
  const { account, currency } = customer
  const figures = [
    [
      'Owed',
      formatMoney(account.outstanding, currency),
      `${account.openInvoices} open ${account.openInvoices === 1 ? 'invoice' : 'invoices'}`,
    ],
    [
      'Overdue',
      formatMoney(account.overdue, currency),
      Number(account.overdue) > 0 ? 'Needs chasing' : 'Nothing overdue',
    ],
    ['Unused credit', formatMoney(account.credit, currency), 'From overpayments'],
  ]
  return (
    <dl className="mb-6 grid gap-4 sm:grid-cols-3">
      {figures.map(([label, value, note]) => (
        <div key={label} className="rounded-xl border border-line bg-surface px-5 py-4">
          <dt className="text-sm text-ink-soft">{label}</dt>
          <dd
            className={`mt-1 text-2xl font-semibold tabular-nums ${label === 'Overdue' && Number(account.overdue) > 0 ? 'text-bad' : ''}`}
          >
            {value}
          </dd>
          <dd className="text-xs text-ink-soft">{note}</dd>
        </div>
      ))}
    </dl>
  )
}

function ContactsSection({ contacts, register, errors, editable, onRemove }) {
  const { fields, append } = contacts
  return (
    <section className="border-t border-line py-8">
      <div className="mb-4 flex flex-wrap items-end justify-between gap-3">
        <div>
          <h2 className="font-semibold">Contacts</h2>
          <p className="mt-1 text-sm text-ink-soft">The billing contact receives invoices and reminders.</p>
        </div>
        {editable && (
          <Button variant="secondary" disabled={fields.length >= 20} onClick={() => append(EMPTY_CONTACT)}>
            <Plus aria-hidden="true" className="size-4" />
            Add a contact
          </Button>
        )}
      </div>
      {errors.contacts?.message && (
        <Alert tone="error" className="mb-3">
          {errors.contacts.message}
        </Alert>
      )}
      {fields.length === 0 ? (
        <p className="text-sm text-ink-soft">No contacts yet. Invoices will go to the customer’s own email.</p>
      ) : (
        <ol className="space-y-4">
          {fields.map((field, i) => (
            <li key={field.id} className="rounded-lg border border-line p-4">
              <div className="mb-3 flex items-center justify-between gap-3">
                <label className="flex cursor-pointer items-center gap-2 text-sm font-medium">
                  <input
                    type="radio"
                    value={String(i)}
                    aria-label={`Contact ${i + 1} is the billing contact`}
                    {...register('billingContact')}
                  />
                  Billing contact
                </label>
                {editable && (
                  <Button variant="ghost" onClick={() => onRemove(i)} aria-label={`Remove contact ${i + 1}`}>
                    <X aria-hidden="true" className="size-4" />
                  </Button>
                )}
              </div>
              <div className="grid gap-4 sm:grid-cols-2">
                <TextField
                  label="Name"
                  error={errors.contacts?.[i]?.name?.message}
                  {...register(`contacts.${i}.name`)}
                />
                <TextField
                  label="Job title"
                  error={errors.contacts?.[i]?.jobTitle?.message}
                  {...register(`contacts.${i}.jobTitle`)}
                />
                <TextField
                  label="Email"
                  type="email"
                  error={errors.contacts?.[i]?.email?.message}
                  {...register(`contacts.${i}.email`)}
                />
                <TextField
                  label="Phone"
                  type="tel"
                  error={errors.contacts?.[i]?.phone?.message}
                  {...register(`contacts.${i}.phone`)}
                />
              </div>
            </li>
          ))}
        </ol>
      )}
    </section>
  )
}

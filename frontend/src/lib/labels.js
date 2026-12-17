import { formatMoney } from './money.js'

export const ROLES = [
  { value: 'OWNER', label: 'Owner', description: 'Everything, including the team and settings.' },
  { value: 'FINANCE_ADMIN', label: 'Finance admin', description: 'All finance work and settings, but not the team.' },
  { value: 'AR_SPECIALIST', label: 'AR specialist', description: 'Day-to-day invoices, payments and reminders.' },
  { value: 'SALES_MANAGER', label: 'Sales manager', description: 'Prepares invoices for their own customers.' },
  { value: 'ACCOUNTANT', label: 'Accountant', description: 'Read-only access to figures and history.' },
]

export function roleLabel(role) {
  return ROLES.find((r) => r.value === role)?.label ?? role
}

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' })
const date = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' })

export function formatDateTime(iso) {
  return dateTime.format(new Date(iso))
}

export function formatDate(iso) {
  return date.format(new Date(iso))
}

/** A plain-English description of an audit event, without the actor's name. */
export function describeAuditEvent({ action, details = {} }) {
  switch (action) {
    case 'organization.created':
      return `created the organisation ${details.name}`
    case 'member.joined':
      return `joined as ${article(details.role)}`
    case 'member.invited':
      return `invited ${details.email} as ${article(details.role)}`
    case 'member.role_changed':
      return `changed ${details.member}’s role from ${roleLabel(details.from)} to ${roleLabel(details.to)}`
    case 'member.deactivated':
      return `removed ${details.member}’s access`
    case 'member.reactivated':
      return `restored ${details.member}’s access`
    case 'invitation.revoked':
      return `cancelled the invitation for ${details.email}`
    case 'organization.updated':
      return `updated the organisation’s ${listFields(details.fields)}`
    case 'organization.logo_changed':
      return 'changed the logo'
    case 'organization.logo_removed':
      return 'removed the logo'
    case 'tax_code.created':
      return `added the tax code ${details.name} (${trimRate(details.rate)}%)`
    case 'tax_code.updated':
      return `changed the tax code ${details.name} (${trimRate(details.rate)}%)`
    case 'tax_code.archived':
      return `archived the tax code ${details.name}`
    case 'tax_code.restored':
      return `restored the tax code ${details.name}`
    case 'customer.created':
      return `added the customer ${details.name}`
    case 'customer.updated':
      return `changed ${details.name}’s ${listFields(details.fields)}`
    case 'customer.archived':
      return `archived the customer ${details.name}`
    case 'customer.restored':
      return `restored the customer ${details.name}`
    case 'invoice.drafted':
      return `started a draft invoice for ${details.customer}`
    case 'invoice.draft_deleted':
      return `deleted a draft invoice for ${details.customer}`
    case 'invoice.issued':
      return `issued invoice ${details.number} to ${details.customer} for ${formatMoney(details.total, details.currency)}`
    case 'invoice.voided':
      return `voided invoice ${details.number}: ${details.reason}`
    case 'invoice.written_off':
      return `wrote off ${formatMoney(details.amount, details.currency)} on invoice ${details.number}: ${details.reason}`
    case 'invoice.credited':
      return `issued credit note ${details.creditNote} for ${formatMoney(details.amount, details.currency)} on invoice ${details.number}: ${details.reason}`
    case 'payment.recorded':
      return `recorded a payment of ${formatMoney(details.amount, details.currency)} from ${details.customer}${details.invoices?.length ? ` for ${details.invoices.join(', ')}` : ''}`
    case 'payment.applied':
      return `applied credit to ${details.invoices?.join(', ')}`
    case 'payment.reversed':
      return `reversed a payment of ${formatMoney(details.amount, details.currency)}: ${details.reason}`
    case 'invoice.sent':
      return `emailed invoice ${details.number} to ${details.to}`
    case 'invoice.link_created':
      return `made a link to share invoice ${details.number}`
    case 'invoice.links_revoked':
      return `turned off the shared links to invoice ${details.number}`
    case 'invoice.viewed_by_customer':
      return 'opened the invoice from their link'
    case 'reminder.sent':
      return `${details.automatic ? 'automatically sent' : 'sent'} a reminder for invoice ${details.number} to ${details.to}`
    case 'reminder.skipped':
      return `skipped a reminder for invoice ${details.number}`
    case 'reminders.updated':
      return 'changed the reminder schedule'
    case 'report.exported':
      return `downloaded the ${details.report} report (${details.rows} rows)`
    case 'auth.signed_in':
      return 'signed in'
    case 'auth.password_reset':
      return 'reset their password'
    default:
      return action
  }
}

const FIELD_LABELS = {
  displayName: 'name',
  legalName: 'legal name',
  taxNumber: 'tax number',
  addressLine1: 'address',
  addressLine2: 'address',
  postalCode: 'postal code',
  countryCode: 'country',
  defaultCurrency: 'currency',
  timeZone: 'time zone',
  paymentTermsDays: 'payment terms',
  accountManagerId: 'account manager',
  invoicePrefix: 'invoice number prefix',
}

function listFields(fields = []) {
  const names = [...new Set(fields.map((f) => FIELD_LABELS[f] ?? f))]
  if (names.length <= 1) return `${names[0] ?? 'details'}`
  return `${names.slice(0, -1).join(', ')} and ${names.at(-1)}`
}

/** "9.0000" becomes "9", "2.5000" becomes "2.5". */
export function trimRate(rate) {
  return String(rate)
    .replace(/(\.\d*?)0+$/, '$1')
    .replace(/\.$/, '')
}

function article(role) {
  const label = roleLabel(role)
  return `${/^[AEIOU]/.test(label) ? 'an' : 'a'} ${label}`
}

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
    case 'auth.signed_in':
      return 'signed in'
    case 'auth.password_reset':
      return 'reset their password'
    default:
      return action
  }
}

function article(role) {
  const label = roleLabel(role)
  return `${/^[AEIOU]/.test(label) ? 'an' : 'a'} ${label}`
}

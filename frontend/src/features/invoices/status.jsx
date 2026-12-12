import { Badge } from '../../components/ui.jsx'

const STATUS = {
  DRAFT: { label: 'Draft', tone: 'neutral' },
  ISSUED: { label: 'Awaiting payment', tone: 'wait' },
  PARTIALLY_PAID: { label: 'Partly paid', tone: 'wait' },
  OVERDUE: { label: 'Overdue', tone: 'bad' },
  PAID: { label: 'Paid', tone: 'good' },
  VOID: { label: 'Void', tone: 'neutral' },
  WRITTEN_OFF: { label: 'Written off', tone: 'neutral' },
}

export function InvoiceStatus({ status }) {
  const s = STATUS[status] ?? { label: status, tone: 'neutral' }
  return <Badge tone={s.tone}>{s.label}</Badge>
}

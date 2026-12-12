import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Plus, X } from 'lucide-react'
import { useState } from 'react'

import { Alert, Button, Card, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { can, useMe } from '../auth/session.js'

export function ReminderSettingsPage() {
  const settings = useQuery({ queryKey: ['reminder-settings'], queryFn: () => api('/api/v1/reminder-settings') })
  return (
    <>
      <PageHeader
        title="Reminders"
        description="When customers are reminded about invoices they haven’t paid. Paid, credited and voided invoices are never chased."
      />
      {settings.isPending && <InlineLoader />}
      {settings.isError && <Alert tone="error">{settings.error.message}</Alert>}
      {settings.isSuccess && <ScheduleForm initial={settings.data} />}
    </>
  )
}

/** A day as the form shows it: how many days, and before or after the due date. */
const toRow = (offsetDays, enabled = true) => ({
  days: String(Math.abs(offsetDays)),
  when: offsetDays < 0 ? 'before' : 'after',
  enabled,
})
const toOffset = (row) => (row.when === 'before' ? -1 : 1) * Number(row.days)

function ScheduleForm({ initial }) {
  const { data: me } = useMe()
  const queryClient = useQueryClient()
  const editable = can(me, 'MANAGE_REMINDER_RULES')
  const [autoSend, setAutoSend] = useState(initial.autoSend)
  const [rows, setRows] = useState(initial.rules.map((r) => toRow(r.offsetDays, r.enabled)))
  const [error, setError] = useState(null)
  const [saved, setSaved] = useState(false)

  const save = useMutation({
    mutationFn: (rules) => api('/api/v1/reminder-settings', { method: 'PUT', body: { autoSend, rules } }),
    onSuccess: (next) => {
      queryClient.setQueryData(['reminder-settings'], next)
      setRows(next.rules.map((r) => toRow(r.offsetDays, r.enabled)))
      setSaved(true)
    },
    onError: (e) => setError(e.fieldErrors?.[0]?.message ?? e.message),
  })

  function submit(e) {
    e.preventDefault()
    setError(null)
    setSaved(false)
    const bad = rows.find(
      (r) => !/^\d{1,2}$/.test(r.days) || (r.when === 'before' ? Number(r.days) > 30 : Number(r.days) > 90),
    )
    if (bad) {
      setError('Use whole days: up to 30 before the due date, or up to 90 after.')
      return
    }
    const rules = rows.map((r) => ({ offsetDays: toOffset(r), enabled: r.enabled }))
    if (new Set(rules.map((r) => r.offsetDays)).size !== rules.length) {
      setError('Each reminder day can appear only once.')
      return
    }
    save.mutate(rules)
  }

  const update = (i, change) => setRows(rows.map((r, n) => (n === i ? { ...r, ...change } : r)))

  return (
    <form onSubmit={submit} noValidate className="space-y-6">
      <Card title="Reminder days">
        <fieldset disabled={!editable} className="min-w-0">
          <legend className="sr-only">Reminder days</legend>
          {rows.length === 0 ? (
            <p className="text-sm text-ink-soft">
              No reminders are set up.{' '}
              {editable && (
                <button
                  type="button"
                  className="cursor-pointer font-medium text-brand underline"
                  onClick={() => setRows(initial.suggested.map((d) => toRow(d)))}
                >
                  Use a suggested schedule
                </button>
              )}
            </p>
          ) : (
            <ol className="space-y-3">
              {rows.map((row, i) => (
                <li key={i} className="flex flex-wrap items-center gap-3">
                  <input
                    aria-label={`Reminder ${i + 1}: number of days`}
                    inputMode="numeric"
                    value={row.days}
                    onChange={(e) => update(i, { days: e.target.value })}
                    className="h-10 w-20 rounded-lg border border-line bg-surface px-2.5 text-right"
                  />
                  <span>days</span>
                  <select
                    aria-label={`Reminder ${i + 1}: before or after`}
                    value={row.when}
                    onChange={(e) => update(i, { when: e.target.value })}
                    className="h-10 cursor-pointer rounded-lg border border-line bg-surface px-2.5"
                  >
                    <option value="before">before the due date</option>
                    <option value="after">after the due date</option>
                  </select>
                  <label className="flex cursor-pointer items-center gap-2 text-sm">
                    <input
                      type="checkbox"
                      checked={row.enabled}
                      onChange={(e) => update(i, { enabled: e.target.checked })}
                    />
                    On
                  </label>
                  <Button
                    variant="ghost"
                    onClick={() => setRows(rows.filter((_, n) => n !== i))}
                    aria-label={`Remove reminder ${i + 1}`}
                  >
                    <X aria-hidden="true" className="size-4" />
                  </Button>
                </li>
              ))}
            </ol>
          )}
          {editable && rows.length > 0 && rows.length < 10 && (
            <Button variant="secondary" className="mt-4" onClick={() => setRows([...rows, toRow(7)])}>
              <Plus aria-hidden="true" className="size-4" /> Add a reminder day
            </Button>
          )}
        </fieldset>
      </Card>

      <Card title="Sending">
        <fieldset disabled={!editable} className="space-y-3 text-sm">
          <legend className="sr-only">Sending</legend>
          <label className="flex cursor-pointer items-start gap-3">
            <input type="radio" name="mode" className="mt-1" checked={!autoSend} onChange={() => setAutoSend(false)} />
            <span>
              <strong className="font-medium">Ask first</strong>
              <span className="block text-ink-soft">
                Due reminders wait under Follow-ups until someone sends or skips them.
              </span>
            </span>
          </label>
          <label className="flex cursor-pointer items-start gap-3">
            <input type="radio" name="mode" className="mt-1" checked={autoSend} onChange={() => setAutoSend(true)} />
            <span>
              <strong className="font-medium">Send automatically</strong>
              <span className="block text-ink-soft">
                Due reminders are emailed as soon as the daily check finds them.
              </span>
            </span>
          </label>
        </fieldset>
      </Card>

      {error && <Alert tone="error">{error}</Alert>}
      {editable && (
        <div className="flex items-center gap-4">
          <Button type="submit" loading={save.isPending}>
            Save schedule
          </Button>
          {saved && (
            <span role="status" className="text-sm text-good">
              Saved.
            </span>
          )}
        </div>
      )}
    </form>
  )
}

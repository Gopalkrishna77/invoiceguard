import { useQuery } from '@tanstack/react-query'
import { Download } from 'lucide-react'
import { useState } from 'react'

import { Alert, Button, InlineLoader, useDocumentTitle } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatIsoDate, formatMoney } from '../../lib/money.js'
import { useHashToken } from '../auth/PasswordResetPages.jsx'
import { InvoiceDocument } from '../invoices/InvoicePage.jsx'
import { InvoiceStatus } from '../invoices/status.jsx'

/** What a customer sees when they open the link in their email. No sign-in, no app menu. */
export function CustomerInvoicePage() {
  const token = useHashToken()
  const invoice = useQuery({
    queryKey: ['portal', token],
    queryFn: () => api('/api/v1/portal/invoice', { method: 'POST', body: { token } }),
    enabled: Boolean(token),
    retry: false,
  })
  useDocumentTitle(invoice.data ? `Invoice ${invoice.data.number}` : 'Invoice')

  return (
    <div className="mx-auto max-w-4xl px-5 py-8 sm:px-8 sm:py-12">
      {!token || invoice.isError ? (
        <Alert tone="error">
          {invoice.error?.status === 429
            ? invoice.error.message
            : 'This link doesn’t work. It may have expired or been replaced. Please ask the sender for a new one.'}
        </Alert>
      ) : invoice.isPending ? (
        <InlineLoader label="Opening the invoice" />
      ) : (
        <View invoice={invoice.data} token={token} />
      )}
      <p className="mt-10 text-center text-xs text-ink-soft">Sent with InvoiceGuard</p>
    </div>
  )
}

function View({ invoice: i, token }) {
  const [downloading, setDownloading] = useState(false)
  const [error, setError] = useState(null)

  async function download() {
    setDownloading(true)
    setError(null)
    try {
      // The token travels in the request body, never in a URL, so it isn't logged anywhere.
      const csrf = document.cookie.match(/XSRF-TOKEN=([^;]+)/)?.[1]
      const response = await fetch('/api/v1/portal/invoice/pdf', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', ...(csrf ? { 'X-XSRF-TOKEN': decodeURIComponent(csrf) } : {}) },
        body: JSON.stringify({ token }),
        credentials: 'same-origin',
      })
      if (!response.ok) throw new ApiError(response.status, null)
      const url = URL.createObjectURL(await response.blob())
      const a = Object.assign(document.createElement('a'), { href: url, download: `${i.number}.pdf` })
      a.click()
      URL.revokeObjectURL(url)
    } catch (e) {
      setError(e.message)
    } finally {
      setDownloading(false)
    }
  }

  const owed = i.status === 'ISSUED' && Number(i.balance) > 0
  return (
    <>
      <header className="mb-6 flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="text-sm text-ink-soft">Invoice from {i.seller.name}</p>
          <h1 className="mt-1 text-3xl font-semibold tracking-tight">{i.number}</h1>
          <p className="mt-2 flex flex-wrap items-center gap-2 text-ink-soft">
            {owed ? (
              <>
                <strong className="text-ink">{formatMoney(i.balance, i.currency)}</strong> due{' '}
                {formatIsoDate(i.dueDate)}
              </>
            ) : (
              'Nothing is owed on this invoice.'
            )}
            <InvoiceStatus status={i.displayStatus} />
          </p>
        </div>
        <Button onClick={download} loading={downloading}>
          <Download aria-hidden="true" className="size-4" /> Download PDF
        </Button>
      </header>
      {error && (
        <Alert tone="error" className="mb-4">
          {error}
        </Alert>
      )}
      <InvoiceDocument invoice={i} />
    </>
  )
}

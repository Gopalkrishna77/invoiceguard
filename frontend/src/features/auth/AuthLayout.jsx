import { CircleCheck } from 'lucide-react'
import { Navigate, Outlet, useLocation } from 'react-router'

import { FullPageLoader, useDocumentTitle } from '../../components/ui.jsx'
import { useMe } from './session.js'

const POINTS = ['Invoices with totals you can trust', 'Partial payments and balances', 'Reminders that stop once paid']

export function AuthLayout({ title, description, children, footer }) {
  useDocumentTitle(title)
  return (
    <div className="grid min-h-dvh lg:grid-cols-[minmax(0,1fr)_minmax(0,1.1fr)]">
      <aside className="hidden flex-col justify-between bg-brand p-12 text-on-brand lg:flex">
        <Brand inverted />
        <div>
          <p className="max-w-md text-4xl leading-tight font-semibold tracking-tight text-balance">
            Know who owes you, and what to do about it today.
          </p>
          <ul className="mt-8 space-y-3">
            {POINTS.map((point) => (
              <li key={point} className="flex items-center gap-2.5 opacity-90">
                <CircleCheck aria-hidden="true" className="size-5" />
                {point}
              </li>
            ))}
          </ul>
        </div>
        <p className="text-sm opacity-75">A portfolio project. Any data shown is fictional.</p>
      </aside>

      <main className="flex items-center justify-center px-5 py-12 sm:px-8">
        <div className="w-full max-w-sm">
          <div className="mb-10 lg:hidden">
            <Brand />
          </div>
          <h1 className="text-2xl font-semibold tracking-tight">{title}</h1>
          {description && <p className="mt-2 text-ink-soft">{description}</p>}
          <div className="mt-8">{children}</div>
          {footer && <div className="mt-8 border-t border-line pt-6 text-sm text-ink-soft">{footer}</div>}
        </div>
      </main>
    </div>
  )
}

export function Brand({ inverted = false }) {
  return (
    <span className="flex items-center gap-2.5">
      <svg aria-hidden="true" viewBox="0 0 32 32" className="size-7">
        <rect width="32" height="32" rx="7" fill={inverted ? 'var(--on-brand)' : 'var(--brand)'} />
        <path d="M9 8h14v17l-3.5-2.4L16 25l-3.5-2.4L9 25z" fill={inverted ? 'var(--brand)' : 'var(--on-brand)'} />
        <path
          d="M12.5 14.5l2.6 2.6 4.6-4.8"
          fill="none"
          stroke={inverted ? 'var(--on-brand)' : 'var(--brand)'}
          strokeWidth="2"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
      <span className="text-lg font-semibold tracking-tight">InvoiceGuard</span>
    </span>
  )
}

/** Sign-in pages make no sense once signed in, so send the person into the app. */
export function RedirectIfSignedIn() {
  const { data: me, isPending } = useMe()
  const location = useLocation()
  if (isPending) return <FullPageLoader />
  // Keep the page the person was heading to before they had to sign in.
  if (me) return <Navigate to={location.state?.from ?? '/'} replace />
  return <Outlet />
}

import { StatusPanel } from '../features/status/StatusPanel.jsx'

export function App() {
  return (
    <div className="mx-auto flex min-h-dvh max-w-5xl flex-col px-5 sm:px-8">
      <header className="flex items-center gap-3 border-b border-line py-5">
        <img src="/favicon.svg" alt="" width="28" height="28" />
        <span className="text-lg font-semibold tracking-tight">InvoiceGuard</span>
      </header>

      <main className="grid flex-1 content-center gap-10 py-12 md:grid-cols-[1.15fr_1fr] md:items-center md:gap-16">
        <div>
          <h1 className="text-4xl leading-[1.08] font-semibold tracking-tight text-balance sm:text-5xl">
            Know who owes you, and what to do about it today.
          </h1>
          <p className="mt-5 max-w-[46ch] text-lg leading-relaxed text-ink-soft">
            Send invoices, record payments and follow up on overdue accounts. Built for freelancers, agencies and small
            businesses.
          </p>
          <p className="mt-6 text-ink-soft">
            InvoiceGuard is still being built. Sign-in is the next part to arrive.
          </p>
        </div>
        <StatusPanel />
      </main>

      <footer className="border-t border-line py-5 text-sm text-ink-soft">
        A portfolio project. Any data shown is fictional.
      </footer>
    </div>
  )
}

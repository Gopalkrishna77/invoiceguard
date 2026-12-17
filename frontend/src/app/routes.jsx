import { Link, useRouteError } from 'react-router'

import { AuditPage } from '../features/audit/AuditPage.jsx'
import { AcceptInvitePage } from '../features/auth/AcceptInvitePage.jsx'
import { RedirectIfSignedIn } from '../features/auth/AuthLayout.jsx'
import { LoginPage } from '../features/auth/LoginPage.jsx'
import { ForgotPasswordPage, ResetPasswordPage } from '../features/auth/PasswordResetPages.jsx'
import { RegisterPage } from '../features/auth/RegisterPage.jsx'
import { DashboardPage } from '../features/dashboard/DashboardPage.jsx'
import { EmailsPage } from '../features/emails/EmailsPage.jsx'
import { MailboxPage } from '../features/dev/MailboxPage.jsx'
import { RequireAuth } from '../features/shell/AppShell.jsx'
import { TeamPage } from '../features/team/TeamPage.jsx'
import { ReportsPage } from '../features/reports/ReportsPage.jsx'
import { CustomerInvoicePage } from '../features/portal/CustomerInvoicePage.jsx'
import { ReminderSettingsPage } from '../features/reminders/ReminderSettingsPage.jsx'
import { WorkQueuePage } from '../features/reminders/WorkQueuePage.jsx'
import { PaymentPage } from '../features/payments/PaymentPage.jsx'
import { PaymentsPage } from '../features/payments/PaymentsPage.jsx'
import { RecordPaymentPage } from '../features/payments/RecordPaymentPage.jsx'
import { InvoiceEditorPage } from '../features/invoices/InvoiceEditorPage.jsx'
import { InvoicePage } from '../features/invoices/InvoicePage.jsx'
import { InvoicesPage } from '../features/invoices/InvoicesPage.jsx'
import { CustomerPage } from '../features/customers/CustomerPage.jsx'
import { CustomersPage } from '../features/customers/CustomersPage.jsx'
import { OrganizationPage } from '../features/settings/OrganizationPage.jsx'
import { TaxCodesPage } from '../features/settings/TaxCodesPage.jsx'
import { PageHeader } from '../components/ui.jsx'

const pages = [
  {
    element: <RedirectIfSignedIn />,
    children: [
      { path: '/login', element: <LoginPage /> },
      { path: '/register', element: <RegisterPage /> },
      { path: '/forgot-password', element: <ForgotPasswordPage /> },
    ],
  },
  { path: '/reset-password', element: <ResetPasswordPage /> },
  { path: '/invite', element: <AcceptInvitePage /> },
  { path: '/dev/mailbox', element: <MailboxPage /> },
  { path: '/view', element: <CustomerInvoicePage /> },
  {
    path: '/',
    element: <RequireAuth />,
    children: [
      { index: true, element: <DashboardPage /> },
      { path: 'customers', element: <CustomersPage /> },
      { path: 'customers/new', element: <CustomerPage /> },
      { path: 'customers/:id', element: <CustomerPage /> },
      { path: 'invoices', element: <InvoicesPage /> },
      { path: 'invoices/new', element: <InvoiceEditorPage /> },
      { path: 'invoices/:id', element: <InvoicePage /> },
      { path: 'invoices/:id/edit', element: <InvoiceEditorPage /> },
      { path: 'payments', element: <PaymentsPage /> },
      { path: 'payments/new', element: <RecordPaymentPage /> },
      { path: 'payments/:id', element: <PaymentPage /> },
      { path: 'follow-ups', element: <WorkQueuePage /> },
      { path: 'reports', element: <ReportsPage /> },
      { path: 'settings/reminders', element: <ReminderSettingsPage /> },
      { path: 'settings/organization', element: <OrganizationPage /> },
      { path: 'settings/tax', element: <TaxCodesPage /> },
      { path: 'settings/team', element: <TeamPage /> },
      { path: 'settings/audit', element: <AuditPage /> },
      { path: 'settings/emails', element: <EmailsPage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]

/** Every page sits under one error boundary, so a crash shows a way out rather than a blank screen. */
export const routes = [{ errorElement: <RouteError />, children: pages }]

function RouteError() {
  const error = useRouteError()
  console.error(error)
  return (
    <div className="grid min-h-dvh place-items-center px-5 text-center">
      <div>
        <h1 className="text-2xl font-semibold">Something went wrong</h1>
        <p className="mt-2 text-ink-soft">Reload the page to try again. If it keeps happening, sign out and back in.</p>
        <a href="/" className="mt-6 inline-block font-medium text-brand underline">
          Go to the dashboard
        </a>
      </div>
    </div>
  )
}

function NotFoundPage() {
  return (
    <>
      <PageHeader title="Page not found" description="That page doesn’t exist, or it hasn’t been built yet." />
      <Link to="/" className="font-medium text-brand underline">
        Go to the dashboard
      </Link>
    </>
  )
}

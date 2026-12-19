# InvoiceGuard: Page by page

Live demo: <https://invoiceguard-demo.netlify.app> → **Try the live demo**. The examples below use its sample company, Lotus Lane Studio.

**The idea in one line:** send an invoice → record the money → chase what is late → see where you stand.

## Getting in

| Page | What it does | Worth knowing |
|---|---|---|
| **Wake-up screen** | Appears only if the free server was asleep. | The free host stops the server after about 15 minutes without visitors. |
| **Sign in** (`/login`) | Sign in, or start a private demo. | Five wrong passwords lock that account for 15 minutes. |
| **Create an account** (`/register`) | Starts a new company with you as its owner. | Switched off on the public demo. |
| **Reset password** | Emails a link that works once, for 30 minutes. | It never reveals whether an email address has an account. |
| **Join a team** (`/invite`) | Opens from an invitation email; works for 7 days. | The invited role is fixed by the link. |

## Daily work

### Dashboard (`/`)
Four headline figures: owed, overdue, collected this month, invoiced this month. Below them: 12 months of invoiced against collected, what is owed by age, the customers owing the most, and recent activity. Every chart can be shown as a table. Rupees and dollars are never added together. A new company sees a "Getting started" checklist instead.

### Invoices (`/invoices`)
A searchable list with status filters. **New invoice** opens the editor: choose a customer, dates and lines; the server works out discounts, tax and totals as you type.

- **Draft:** can be changed or deleted. It has no number yet.
- **Issued:** gets the next number with no gaps, and can never be edited: the database itself refuses.

An issued invoice offers **PDF**, **Send** (email), **Share link**, **Record payment**, **Credit note** (reduce what is owed), **Void** (issued by mistake) and **Write off** (will never be paid). The last three ask for a reason. The page also shows payments, emails and full history.

*Try:* open LL-00008. It has a part payment and a credit note, and still owes ₹77,800.

### Customer's invoice page (`/view`)
What your customer sees from the emailed link, without an account: the invoice, what they still owe, and the PDF. The link is secret, shows one invoice only, works for 60 days and can be switched off.

### Payments (`/payments`)
**Record payment** takes the amount, date and method, then splits it across the customer's open invoices; "Apply oldest first" does it for you. Money left over becomes the customer's credit, to use later. A mistake is **reversed**, not deleted, so the history stays honest. Pressing the button twice never records a payment twice.

*Try:* Saffron Table has ₹20,000 unused credit. Apply it to LL-00011.

### Follow-ups (`/follow-ups`)
The to-do list for getting paid. The top shows reminders ready to send: read, send or skip each one. Below are all overdue invoices, oldest first. A reminder disappears by itself once the invoice is paid.

### Customers (`/customers`)
Contact and billing details, currency, payment terms, notes and an account manager. Each customer's page shows what they owe, what is overdue and any unused credit. Customers are archived rather than deleted, because their invoices must stay.

### Reports (`/reports`)
Who owes what and for how long, customer by customer, with a plain definition of every figure. Invoices, payments and aging can be downloaded as CSV for Excel.

## Settings

| Page | What it does |
|---|---|
| **Organisation** | Name, address, tax number, logo, default currency, payment terms and invoice number prefix. Invoices already issued keep the details they were issued with, except the logo. |
| **Tax codes** | The taxes you charge. One code can have parts, such as CGST 9% + SGST 9%. |
| **Reminders** | Which days to remind customers, such as 3 days before and 7 days after the due date, and whether to ask you first or send automatically. |
| **Team** | Invite people, change roles, remove access. |
| **Sent emails** | Every email with its delivery status. In the demo nothing is really sent; read it here. |
| **Audit log** | Who did what and when. Nobody can edit or delete it. |

## Roles

| Role | Can do |
|---|---|
| Owner | Everything |
| Finance admin | All finance work and settings, but not the team |
| AR specialist | Daily invoices, payments and reminders |
| Sales manager | Prepares drafts, for their own customers only |
| Accountant | Reads figures and history, changes nothing |

# InvoiceGuard: Product Requirements

Status: **approved** · 9 December 2026

## 1. What it is

InvoiceGuard helps freelancers, agencies and small businesses send invoices, record payments and chase overdue money. It answers three questions: who owes me, how much, and what should I do about it today?

It is **not** accounting software, a tax-filing tool or a payment processor.

**Why we are building it**
1. A live demo that freelance clients can click through.
2. A foundation (login, organisations, roles, audit log, email, PDF) that later projects can reuse.

## 2. Scope

### Version 1: what we build now

| Area | Included |
|---|---|
| Organisation | Sign-up, company profile, logo, time zone, default currency, payment terms |
| Team | Invite, change role, deactivate |
| Customers | Details, one or more contacts, billing address, payment terms, currency, archive |
| Tax | Tax codes the organisation sets up itself, each with one or more components (for example, two 9% components) |
| Invoices | Draft, preview, issue, PDF, send, void, write off |
| Credit notes | Full or partial credit against an issued invoice |
| Payments | Manual entry, partial payments, one payment split across invoices, reversal |
| Reminders | Schedule relative to due date, preview, automatic stop, history |
| Dashboard | Outstanding, overdue, aging buckets, collections by month, overdue work queue, CSV export |
| Customer link | Expiring link where a customer sees one invoice, its status and its PDF |
| Audit | Append-only history of every sensitive action |

### Version 1.1: after launch
- Payment provider interface with a simulated provider and signed webhooks
- Customer portal with its own login, showing all of that customer's invoices
- Cash receipt projection, clearly labelled as an estimate
- Recurring invoices

### Out of scope
Tax filing or e-invoicing, currency conversion, storing card details, bank feeds, inventory.

## 3. Roles and permissions

| Action | Owner | Finance admin | AR specialist | Sales manager | Accountant |
|---|:-:|:-:|:-:|:-:|:-:|
| Manage team and roles | ✓ | | | | |
| Company and tax settings | ✓ | ✓ | | | |
| View customers and invoices | ✓ | ✓ | ✓ | Assigned only | ✓ |
| Create and edit customers | ✓ | ✓ | ✓ | Assigned only | |
| Create and edit draft invoices | ✓ | ✓ | ✓ | Assigned only | |
| Issue and send invoices | ✓ | ✓ | ✓ | | |
| Void, write off, credit note | ✓ | ✓ | | | |
| Record and allocate payments | ✓ | ✓ | ✓ | | |
| Reverse a payment | ✓ | ✓ | | | |
| Reminder rules | ✓ | ✓ | | | |
| Send or skip one reminder | ✓ | ✓ | ✓ | | |
| Dashboard and exports | ✓ | ✓ | ✓ | Assigned only | ✓ |
| View audit log | ✓ | ✓ | | | ✓ |

- "Assigned" means the customer's account manager is that user. A customer a sales manager creates is assigned to them.
- An organisation must always have at least one active owner.
- The server enforces every rule. Hiding a button in the UI is only a convenience.
- A record in another organisation, or one the user is not assigned, returns **404**, so its existence is not revealed.

## 4. Invoice lifecycle

```mermaid
stateDiagram-v2
    [*] --> Draft
    Draft --> [*]: delete
    Draft --> Issued: issue (gets a number, then locked)
    Issued --> Void: void (no payments or credits)
    Issued --> WrittenOff: write off the balance
```

Only `DRAFT`, `ISSUED`, `VOID` and `WRITTEN_OFF` are stored. The other labels are worked out for issued invoices, so they can never be out of date. The first match wins:

| Label | Rule |
|---|---|
| Paid | Balance is 0 |
| Overdue | Balance above 0 and due date before today in the organisation's time zone |
| Partially paid | Balance above 0 and some payment or credit applied |
| Issued | Anything else |

## 5. Money rules

1. Amounts are `BigDecimal` in Java and `NUMERIC` in PostgreSQL. The API sends them as **strings**, so JavaScript never does invoice arithmetic.
2. The server calculates all totals and ignores any sent by the browser. The editor's live preview calls the server.
3. Each currency uses its own number of decimals (INR 2, JPY 0). Rounding is `HALF_UP`.
4. Prices exclude tax in version 1.

Each line is calculated as:

```
gross     = round(quantity × unit price)
discount  = round(gross × discount %)
net       = gross − discount
tax       = sum of round(net × component rate), one per tax component
total     = net + tax
```

Invoice totals are the sum of the rounded lines, so the printed figures always add up.

```
balance = total − payments allocated − credit notes
```

**Worked example:** 3 × 333.33 with a 10% discount and two 9% tax components
gross 999.99 · discount 100.00 · net 899.99 · tax 81.00 + 81.00 · **total 1,061.99**

> Tax and rounding rules differ by country. An accountant must review the setup before real use.

## 6. Acceptance criteria

| # | Must be true | Proven by |
|---|---|---|
| A1 | Organisation A cannot read or change organisation B's data, even with a known ID | Isolation test on every endpoint |
| A2 | A user cannot do anything outside the permission table by calling the API directly | Role × action test matrix |
| A3 | Totals match the money rules | Unit tests, including the example above |
| A4 | 50 invoices issued at once get 50 different numbers with no gaps | Concurrency test on real PostgreSQL |
| A5 | An issued invoice cannot be edited through the API or by direct SQL update | API and database tests |
| A6 | Partial payments update the balance; simultaneous payments cannot over-allocate an invoice | Integration and concurrency tests |
| A7 | Submitting the same payment twice records it once | Idempotency test |
| A8 | Paid, void or written-off invoices get no reminders; running the job twice sends nothing twice | Job tests |
| A9 | PDFs and customer links need valid access; expired or revoked links fail | Security tests |
| A10 | Every sensitive action writes an audit event in the same transaction | Integration tests |

## 7. Edge cases already decided

| Case | Decision |
|---|---|
| Mistake on an issued invoice | Credit note, or void and reissue. Never edit |
| Invoice with payments needs voiding | Reverse the payments first, or issue a credit note |
| Customer pays too much | The extra stays as unallocated money on the customer |
| Payment in a different currency | Rejected in version 1 |
| Customer's address changes later | Issued invoices keep the old address |
| Customer has invoices | Can be archived, not deleted |
| Voided invoice number | Kept and never reused |
| Totals in several currencies | Shown separately, never added together |
| Reminder email fails | Up to 3 retries, then shown as failed in the work queue |

## 8. Other requirements

- Works from 360 px wide upwards and targets WCAG 2.1 AA.
- Dates are stored in UTC; due dates and "today" follow the organisation's time zone.
- Lists are paginated, filterable and sortable.
- Target: 95% of API calls under 500 ms when the server is awake. To be measured on the free host, not assumed.
- Demo data is fictional and labelled as such.

## 9. Before real customers use it

Independent security review, accountant review of tax and rounding, privacy policy and terms, paid hosting with backups, a tested restore, and monitoring with alerts.

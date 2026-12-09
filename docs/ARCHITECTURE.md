# InvoiceGuard: Architecture

Status: **approved** · 9 December 2026

## 1. Overview

One Spring Boot application (a modular monolith), one PostgreSQL database and a separate React front end.

```mermaid
flowchart LR
    U[Browser] --> N[Netlify<br/>React app]
    N -->|/api proxied| R[Render<br/>Spring Boot]
    U -.->|wake-up check only| R
    G[GitHub Actions<br/>daily schedule] -->|signed job call| R
    R --> D[(Neon<br/>PostgreSQL)]
    R -->|HTTPS| E[Email provider<br/>off in the demo]
```

## 2. Stack

| Layer | Choice | Reason |
|---|---|---|
| Back end | Java 21, Spring Boot 4.1.x, Maven wrapper | 4.2.0 is the newest release; 4.1 gives other libraries time to catch up. Upgrade later |
| Data | PostgreSQL, Spring Data JPA, Flyway | Locks, constraints and exact decimals |
| Security | Spring Security, Spring Session JDBC | Sessions can be revoked and survive restarts |
| PDF | HTML template to PDF (OpenHTMLtoPDF) | Same styling skills as the web UI |
| API docs | springdoc OpenAPI | Generated from the code |
| Front end | React, **JavaScript**, Vite, Tailwind CSS | As agreed |
| Front-end data | React Router, TanStack Query, React Hook Form, Zod | Zod checks matter more without TypeScript |
| Tests | JUnit 5, Vitest, Playwright | Unit, integration and end-to-end |

Exact versions, and whether each library works with Spring Boot 4.1, are confirmed in milestone 1.

## 3. Free hosting: limits and how we handle them

| Limit (checked December 2026) | Effect | Answer |
|---|---|---|
| Render sleeps after 15 idle minutes; waking takes about a minute, and Spring Boot may take longer on 0.1 CPU | Slow first visit | The React app loads at once from Netlify and shows a "waking the demo" screen. We measure this in milestone 1 |
| 512 MB RAM | Java is memory-hungry | Capped heap, small connection pool, streamed exports |
| No SMTP ports | Normal email sending fails | Email provider's HTTPS API |
| Files are lost on restart | No uploads on disk | Logos (max 256 KB) in the database; PDFs generated on request |
| Render's free database expires after 30 days | Data loss | Neon instead: 1 GB free, sleeps after 5 minutes |
| App may be asleep at reminder time | Missed reminders | GitHub Actions wakes it daily; the job catches up on missed days |

If the wake-up time proves too slow, the first paid step is the Render instance. No code changes are needed.

Sources: [Render free tier](https://render.com/docs/free), [Neon plans](https://neon.com/docs/introduction/free-plan), [Spring Boot requirements](https://docs.spring.io/spring-boot/system-requirements.html)

## 4. Code layout

```
invoiceguard/
  backend/src/main/java/com/invoiceguard/
    shared/         errors, money, pagination, tenant context
    identity/       users, sessions, organisations, invitations, roles
    customer/
    tax/
    invoice/        drafts, issuing, numbering, credit notes, PDF
    payment/
    reminder/       rules, daily job, email outbox
    reporting/
    portal/         customer links
    audit/
  backend/src/main/resources/db/migration/
  frontend/src/
    app/            router, layout, providers
    components/     shared UI
    features/       one folder per area, matching the back end
    lib/            API client, formatting
  docs/
  .github/workflows/
```

Modules call each other through service classes, never through another module's repositories.

## 5. Data model

```mermaid
erDiagram
    ORGANIZATION ||--o{ MEMBERSHIP : has
    APP_USER ||--o{ MEMBERSHIP : has
    ORGANIZATION ||--o{ INVITATION : sends
    ORGANIZATION ||--o{ CUSTOMER : owns
    ORGANIZATION ||--o{ TAX_CODE : defines
    ORGANIZATION ||--o{ NUMBER_SEQUENCE : uses
    ORGANIZATION ||--o{ REMINDER_RULE : sets
    ORGANIZATION ||--o{ AUDIT_EVENT : records
    TAX_CODE ||--|{ TAX_COMPONENT : contains
    CUSTOMER ||--o{ CUSTOMER_CONTACT : has
    CUSTOMER ||--o{ INVOICE : billed
    CUSTOMER ||--o{ PAYMENT : pays
    INVOICE ||--|{ INVOICE_LINE : contains
    INVOICE_LINE ||--o{ INVOICE_LINE_TAX : taxed
    INVOICE ||--o{ CREDIT_NOTE : corrected_by
    INVOICE ||--o{ PAYMENT_ALLOCATION : settled_by
    PAYMENT ||--o{ PAYMENT_ALLOCATION : split_into
    INVOICE ||--o{ REMINDER_ATTEMPT : chased_by
    INVOICE ||--o{ PORTAL_LINK : shared_by
    REMINDER_ATTEMPT ||--o| EMAIL_MESSAGE : sends
```

**Rules the database enforces**
- Every tenant table has `organization_id`. Foreign keys include it, so a row cannot point at another organisation's record.
- Unique: `(organization_id, invoice_number)`, `(organization_id, idempotency_key)` on payments, `(invoice_id, rule_id, scheduled_for)` on reminders.
- Triggers block changes to issued invoice content and to any audit event.
- Checks: positive quantities and payments, valid percentages.

## 6. Main design decisions

**Tenant isolation.** The organisation comes from the session, never from the request. Every query is scoped by it, composite foreign keys back that up, and tests attempt cross-tenant access on every endpoint. PostgreSQL row-level security is a later hardening option.

**Login.** Server-side sessions in a `Secure`, `HttpOnly`, `SameSite=Lax` cookie with CSRF protection, instead of JWTs in browser storage. Netlify proxies `/api`, so the cookie is first-party. Passwords use Argon2id, with settings tuned to the host's memory.

**Issuing an invoice**, in one transaction: lock the draft, recalculate totals, copy company and customer details onto it, lock the number sequence and take the next number, save as issued, write the audit event. If anything fails, no number is used.

**Payments.** The browser sends an idempotency key, so a double click records one payment. Affected invoices are locked in ID order, which prevents over-allocation and deadlocks. Reversals are new records; nothing is deleted.

**Email.** Messages are saved to an outbox in the same transaction as the action, then sent and retried. A crash after the provider accepts a message but before we record it could still cause a duplicate, so we pass a provider idempotency key where supported.

**Demo safety.** The public demo never sends real email; messages appear in an in-app outbox. Public sign-up is off, visitors enter through one-click demo accounts, and data resets daily.

## 7. API outline

Base path `/api/v1`. Errors use the standard problem format (RFC 9457) with field-level details.

| Area | Endpoints |
|---|---|
| Auth | `POST /auth/register` `/login` `/logout` `/forgot-password` `/reset-password` · `GET /auth/me` |
| Organisation | `GET, PATCH /organization` · `PUT /organization/logo` |
| Team | `GET /members` · `PATCH /members/{id}` · `POST /invitations` · `POST /invitations/accept` |
| Customers | `GET, POST /customers` · `GET, PATCH /customers/{id}` · `POST /customers/{id}/archive` |
| Tax | `GET, POST /tax-codes` · `PATCH /tax-codes/{id}` |
| Invoices | `GET, POST /invoices` · `GET, PUT, DELETE /invoices/{id}` · `POST /invoices/preview` |
| Invoice actions | `POST /invoices/{id}/issue` `/send` `/void` `/write-off` `/credit-notes` `/portal-links` · `GET /invoices/{id}/pdf` |
| Payments | `GET, POST /payments` · `POST /payments/{id}/allocations` `/reverse` |
| Reminders | `GET, PUT /reminder-rules` · `GET /reminders` · `POST /reminders/{id}/send` `/skip` |
| Reports | `GET /analytics/summary` `/aging` `/collections` · `GET /exports/invoices.csv` |
| Customer link | `GET /portal/invoice` `/portal/invoice/pdf`, token in a header |
| Audit | `GET /audit-events` |
| Internal | `POST /internal/jobs/daily`, signed · `GET /health` |

## 8. Screens

| Route | Screen |
|---|---|
| `/login` `/register` `/forgot-password` `/invite` | Account access |
| `/` | Dashboard: outstanding, overdue, aging, collections |
| `/work-queue` | Overdue invoices, most urgent first |
| `/customers` `/customers/:id` | List; profile with balance and history |
| `/invoices` `/invoices/new` `/invoices/:id` | List; editor with live preview; detail with timeline |
| `/payments` `/payments/new` | List; entry and allocation |
| `/reminders` | Upcoming, sent and failed |
| `/reports/aging` | Aging by customer, with export |
| `/settings/*` | Company, team, tax, reminders, audit log |
| `/view#token` | Customer's invoice page |

The portal token sits after `#`, so browsers do not send it in the page request or referrer.

**Design direction:** calm and figure-led, with tabular numbers, clear status labels that don't rely on colour alone, and light and dark themes. It gets its own identity rather than copying the portfolio.

## 9. Threat model

| Threat | Defence |
|---|---|
| Guessing another organisation's IDs | Scoped queries, composite keys, 404 responses, tests |
| Password guessing | Rate limits, slow hashing, same message for unknown user and wrong password |
| Stolen session | HttpOnly cookie, idle and absolute expiry, sessions revoked on password change or deactivation |
| Forged requests | CSRF token, SameSite cookie |
| Script injection in notes or PDFs | Escaped output, Content Security Policy, no external resources in the PDF renderer |
| Malicious logo | PNG or JPEG only, checked by content, size-limited, re-encoded |
| Leaked customer link | Random token stored as a hash, expiry, revocation, single invoice only |
| Formula injection in CSV | Risky leading characters escaped |
| Fake daily-job call | HMAC signature with timestamp |
| Secrets in Git or logs | `.env.example` only, secret scanning in CI, log masking |

## 10. Local development without Docker

PostgreSQL 16 runs directly on Windows, with separate development and test databases. GitHub Actions runs the same tests against PostgreSQL and builds the Docker image Render uses. A `compose.yaml` is included for other developers, but **it can only be tested in CI, not on this laptop**.

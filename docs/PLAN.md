# InvoiceGuard: Build Plan and Progress

Update this file at the end of every session. It is the place to resume from.

## Now

- **Stage:** live at https://invoiceguard-demo.netlify.app (milestone 8 done apart from the items below)
- **Next action:** publish the portfolio entry once approved; connect Render's GitHub app so deploys follow checks automatically; then project 2, StockPilot

## Milestones

Estimates assume 2–4 hours a day and are rough. Each milestone ends with the app running and its tests passing.

| # | Milestone | Finished when | Days |
|---|---|---|---|
| 1 | **Skeleton** | React page shows live health from Spring Boot and PostgreSQL, CI green | 2–3 |
| 2 | **Accounts and organisations** | Register, log in, reset password, invite, roles, audit log, isolation tests | 6–8 |
| 3 | **Customers and settings** | Customers, company profile, logo, tax codes | 3–4 |
| 4 | **Invoices** | Drafts, live preview, issue, numbering, PDF, void, write-off | 7–9 |
| 5 | **Payments and credit notes** | Partial and split payments, reversals, credit notes, concurrency tests | 4–5 |
| 6 | **Email, reminders, customer link** | Outbox, daily job, work queue, expiring links | 4–6 |
| 7 | **Dashboard and reports** | Summary, aging, collections, CSV export | 3–4 |
| 8 | **Launch** | Deploy to Render, Neon and Netlify, measure cold start, security pass, accessibility, restore test, demo data, portfolio case study | 6–7 |

**Total: 35–46 working days**, about 7–9 weeks at 5 days a week.

Each feature follows the same order: migration → back end → tests → screen → end-to-end test.

## Definition of done

- Validated on both sides, authorised on the server, audited where sensitive
- Tests for success, failure, wrong role and wrong organisation
- Loading, empty and error states; works on a phone and by keyboard
- Test results recorded below from an actual run

## Decisions

| Date | Decision |
|---|---|
| 2026-12-09 | InvoiceGuard is the first of the seven projects |
| 2026-12-09 | Spring Boot with React in JavaScript, not TypeScript |
| 2026-12-09 | Free hosting: Netlify, Render and Neon |
| 2026-12-09 | No Docker on the laptop (6 GB RAM); Docker builds run in CI |
| 2026-12-09 | Use the PostgreSQL 16 already on the laptop, and version 16 in CI and on Neon to match |
| 2026-12-09 | Local web app runs on port 5180, because the portfolio uses 5173 |
| 2026-12-09 | The Docker image includes a class cache, which cut start-up CPU time by about 40% in local tests |
| 2026-12-09 | Playwright end-to-end tests start in milestone 2, with the first real user journey |
| 2026-12-12 | Build everything locally first; deploy in milestone 8. CI still runs on every push |
| 2026-12-12 | GitHub repo is public: github.com/Gopalkrishna77/invoiceguard |
| 2026-12-12 | Sessions live in PostgreSQL (Spring Session). The session cookie is configured in code, because Spring Boot 4 ignored the `server.servlet.session.cookie` settings |
| 2026-12-12 | Roles and permissions are checked on the server on every request, from the database, so changes apply immediately |
| 2026-12-12 | Emails are captured in an outbox and shown in a local-only mailbox until milestone 6. **Milestone 8 must keep `APP_DEV_MAILBOX` off and turn `APP_REGISTRATION_ENABLED` off for the public demo** |
| 2026-12-12 | Rate limits live in memory: fine for one server, but several servers would need a shared store |
| 2026-12-12 | Browser tests run against the production build on ports 8081/5181 and the test database, so they work while the dev servers run |
| 2026-12-12 | Logos are checked by content, size-limited before decoding, shrunk to at most 800×400 and re-drawn as PNG |
| 2026-12-12 | Sales managers only see customers assigned to them; anything else answers "not found" |
| 2026-12-12 | Tax rates are percentages with up to 4 decimals, sent as strings; invoices will copy them when issued |
| 2026-12-12 | Front-end code is formatted with Prettier (`npm run format`) |
| 2026-12-12 | PDFs use openhtmltopdf 1.1.99 (the 1.2 line was under two weeks old) with bundled Noto Sans fonts (OFL) |
| 2026-12-12 | Invoice numbers are `prefix + 5 digits`, from a per-organisation counter locked during issue; a failed issue gives its number back |
| 2026-12-12 | Issued invoices are protected by a database trigger as well as the application |
| 2026-12-12 | All decimals go to the browser as strings; the browser only formats them and never calculates money |
| 2026-12-12 | Line amounts are shown before tax on screen and in PDFs; tax appears per part in the totals |
| 2026-12-12 | Docker build no longer runs `dependency:go-offline`, which failed on a password-protected repository listed by Flyway |
| 2026-12-12 | Invoices keep running `amount_paid` and `amount_credited` totals, changed only under the invoice lock; a database check stops anything settling more than the total |
| 2026-12-12 | Payments carry a browser-made idempotency key; repeats return the first payment, and a reused key for a different payment is refused |
| 2026-12-12 | Allocations and credit notes are permanent rows; mistakes are undone by reversing the payment |
| 2026-12-12 | Credit notes are a single amount against an invoice, without their own tax breakdown or PDF yet |
| 2026-12-12 | The browser spreads payments with exact BigInt arithmetic in minor units; the server re-checks every figure |
| 2026-12-12 | Invoices and payments are locked before their access is checked; checking first left a stale copy in memory under concurrency (found by CI) |
| 2026-12-12 | Email goes through an outbox: captured locally by default, or sent through Brevo's HTTPS API (`APP_MAIL_PROVIDER=brevo`), with 3 attempts then FAILED |
| 2026-12-12 | Reminders: days relative to the due date; the daily job creates only the latest due reminder per invoice, once, and cancels waiting ones when an invoice is settled; "ask first" by default |
| 2026-12-12 | The daily job runs hourly while the server is awake, and once a day from GitHub Actions through an HMAC-signed endpoint that also wakes the free server |
| 2026-12-12 | Customer links: random token, hash stored, 60 days, revocable, one invoice; a new link per email because hashes can't be turned back into links |
| 2026-12-17 | Report definitions live in docs/REPORTS.md; all figures are per currency, never converted |
| 2026-12-17 | Charts are hand-built SVG (no chart library), following the data-viz rules: validated blue/orange series colours for both themes, legend, hover tooltip, table view, drawn at real width |
| 2026-12-17 | CSV exports guard against spreadsheet formula injection and are recorded in the audit log |
| 2026-12-17 | Local Maven runs can hang on Flyway's password-protected repository; use `mvnw -o` (offline) once dependencies are downloaded |
| 2026-12-17 | Public demo: each visitor gets a private sandbox organisation, seeded through the normal services and deleted after 24 hours. The immutability triggers allow deletion only for the one demo organisation a clean-up transaction names; demo organisations never send real email |
| 2026-12-17 | Rate limits key on the hosts' own visitor headers (Netlify's, else Render's edge), with a second per-connection allowance; X-Forwarded-For can be faked |
| 2026-12-17 | Deploys are run from this PC (scripts/deploy-api.ps1, deploy-web.ps1), because Render can't see GitHub's checks without its GitHub app |
| 2026-12-17 | The CSP allows Netlify's required free-plan badge: its script by hash, and inline styles, which it changes too often to pin |
| 2026-12-17 | Backups are plain SQL with Neon's pg_attver lines removed, so any PostgreSQL 16 can restore them |

## Accounts needed

| Service | When | Purpose |
|---|---|---|
| GitHub (have) | Milestone 1 | Code, CI, daily job |
| Netlify (have) | Milestone 8 | Front end |
| Render (have) | Milestone 8 | Back end |
| Neon (have) | Milestone 8 | Database |
| Email provider | Milestone 6, optional | Only for real email; the demo does not need it |

## Progress log

| Date | Done | Tested | Known issues |
|---|---|---|---|
| 2026-12-09 | Requirements, architecture and plan drafted | Nothing to test yet | None |
| 2026-12-09 | Milestone 1 code: API, status page, migrations, database script, CI, Docker and hosting config | 6 back-end and 7 front-end tests passed locally; app checked in a browser | CI, the Docker image and hosting have not run yet. Cold start on the free host is not measured |
| 2026-12-12 | Local databases created; code pushed to GitHub | 6 back-end tests passed against local PostgreSQL 16 | Hosting moved to milestone 8 |
| 2026-12-12 | Milestone 1 finished: all 4 GitHub checks green; Docker image ready in 30 s with 0.1 CPU and 512 MB | CI run 48959692253 | Real free-host wake-up time still to be measured in milestone 8 |
| 2026-12-12 | Milestone 2: registration, sign-in, password reset, invitations, roles, team management, audit log, local mailbox, sign-in screens, app layout, dashboard, team and audit pages | 50 back-end, 20 front-end and 2 browser tests passed locally; screens checked on desktop and phone, light and dark | Invitation and reset emails are not really sent yet (milestone 6). Organisation settings page comes in milestone 3 |
| 2026-12-12 | Fixed flaky browser tests: screens stuck after sign-in (cached data was removed while in use), a late sign-out redirect, and tests typing before the next page appeared | All 5 GitHub checks green | None known |
| 2026-12-12 | Milestone 3: company profile and defaults, logo upload, tax codes with parts, customers with contacts, search, archive, account managers; new settings and customer screens | 74 back-end, 28 front-end and 3 browser tests passed locally; screens checked on desktop and phone | Customers can't be deleted, only archived (by design). Organisation time zone is stored but first used in milestone 4 |
| 2026-12-12 | Milestone 4: invoice drafts with server-calculated live totals, issuing with gapless numbers and frozen details, PDF, void and write-off with reasons, invoice history, number prefix setting | 97 back-end (incl. 20 concurrent issues), 33 front-end and 4 browser tests passed locally; PDF checked by eye | PDFs group thousands the Western way (112,264.00) while the screen follows the browser (₹1,12,264.00). An issued PDF uses the current logo. "Still owed" equals the total until payments arrive in milestone 5 |
| 2026-12-12 | Milestone 5: payments split across invoices, leftover credit applied later, reversals, numbered credit notes, partly-paid and paid statuses, customer account summary, payment screens | 110 back-end (incl. racing and duplicate payments), 41 front-end and 5 browser tests passed locally; all 5 GitHub checks green on the previous push | Credit notes have no tax split or PDF of their own. A payment can't be moved from one invoice to another except by reversing it and recording it again |
| 2026-12-12 | Milestone 6: email outbox with delivery and retries, sending invoices, customer links with a public invoice page and PDF, reminder schedule, daily job, Follow-ups work queue, signed job endpoint and GitHub schedule | 125 back-end, 47 front-end and 6 browser tests passed locally | Real email needs a Brevo account and a verified sender (milestone 8). If the provider accepts a message and the server crashes before recording it, it may be sent twice. Reminder text isn't customisable yet |
| 2026-12-17 | Milestone 7: report API (summary, aging, 12-month trend), CSV exports, new dashboard with headline figures and charts, reports page with definitions | 131 back-end, 50 front-end and 7 browser tests passed locally; charts checked in light, dark and phone width | Collection forecasts are left for version 1.1 |
| 2026-12-17 | Milestone 8, part 1: demo sandboxes with sample data and clean-up, Sent emails page, sign-up switch respected by the web app | 137 back-end, 50 front-end and 8 browser tests passed locally; demo screens checked on desktop | Not deployed yet. Still to do: security and accessibility pass, restore test, cold-start measurement, case study. Per-address limits trust forwarded headers, so check them behind the real proxies |
| 2026-12-17 | Milestone 8 launched: Neon, Render and Netlify set up; demo checked live (PDF, customer link, exports, secure cookies, sign-up refused, dev mailbox off); faked-address limits fixed and re-tested live; accessibility checks on every page; backup restored and figures matched; deploy and backup scripts; guide and case study | 140 back-end, 50 front-end and 10 browser tests; all 5 GitHub checks green | Render won't deploy on its own until its GitHub app is connected. Real email not set up (not needed for the demo) |

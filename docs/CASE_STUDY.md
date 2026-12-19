# Case study: InvoiceGuard

**Live:** <https://invoiceguard-demo.netlify.app> · **Code:** <https://github.com/Gopalkrishna77/invoiceguard>

## The problem
Small businesses often track invoices in spreadsheets. Part payments, credits and different currencies make "who owes us what?" hard to answer, and late invoices go unchased.

This is an independent portfolio project, not client work. All data in it is fictional.

## The result
One place to issue invoices, record payments and follow up. The dashboard answers what is owed, what is late and who to chase today.

## Decisions that matter

| Risk | What InvoiceGuard does |
|---|---|
| Totals that don't add up | All money is exact decimal arithmetic on the server, rounded per line. The browser only displays it. |
| Two people acting at once | Invoices are locked while they change. 20 simultaneous issues still give numbers with no gaps or repeats, and this is tested. |
| A payment recorded twice | Each payment form carries a one-time key, so a repeat returns the first payment. |
| History being rewritten | The database itself refuses edits to issued invoices and the audit log. |
| One company seeing another's data | Every record belongs to a company, checked by the code and by database keys, with tests that try to cross over. |
| A public demo being misused | Every visitor gets a separate company that is deleted after 24 hours and can't send real email. |

## Found by testing the real deployment
- **Rate limits could be dodged** by faking an address header. Fixed to rely on the hosts' own headers, with a second limit that faking can't avoid.
- **Database backups didn't restore** on standard PostgreSQL because of a setting the host adds. The backup script removes it, and a full restore was checked against the live figures.

## Quality
140 back-end, 50 front-end and 10 browser tests run on every push, including automated accessibility checks on every main page in light and dark mode. Those tools find many problems but don't replace testing with real users.

## Built with
Java 21, Spring Boot, PostgreSQL, React, Tailwind CSS, Docker, GitHub Actions. Hosted free on Netlify, Render and Neon.

## Limits
- The free server sleeps when idle, so the first visit can be slow.
- Email is kept inside the app in the public demo. Real delivery through Brevo is built but has not been used with a live account.
- No card payments, recurring invoices or revenue forecasts yet.

# InvoiceGuard

Invoicing and accounts receivable for freelancers, agencies and small businesses.

**Status: milestone 7 of 8.** The product features are complete: organisations and teams, customers and tax codes, invoices with PDFs and customer links, payments and credit notes, reminders, and a dashboard with reports and CSV exports. Launch (deployment and hardening) comes next. It goes online in milestone 8. See [the plan](docs/PLAN.md).

**Stack:** Java 21, Spring Boot 4.1, PostgreSQL 16, React 19 (JavaScript), Vite, Tailwind CSS

## Run it locally (Windows)

You need JDK 21 (with `JAVA_HOME` set), Node 22.22 or newer, and PostgreSQL 16.

**Once**, from this folder:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\setup-local-db.ps1
cd frontend
npm ci
```

The script asks for your PostgreSQL admin password, creates InvoiceGuard's own user and databases, and writes `backend/.env`.

**Each time**, from this folder:

```powershell
powershell -ExecutionPolicy Bypass -File scripts\dev.ps1
```

This opens the API and the web app in two windows and then opens http://localhost:5180. Close the windows to stop them. The database tables are created and updated when the API starts.

### Email in local development

No email is sent yet. Invitations and password-reset emails are saved instead, and you can read them at http://localhost:5180/dev/mailbox to open their links. Open an invitation link in a private window, so you stay signed in as yourself in the normal one.

The mailbox shows every saved email to anyone who can reach it, so it is switched on only by `APP_DEV_MAILBOX=true` in `backend/.env`. It must never be on for a public site.

## Test it

```powershell
cd backend
.\mvnw.cmd verify
```

```powershell
cd frontend
npm run lint
npm test
```

Back-end tests use the separate `invoiceguard_test` database.

**Browser tests** drive Microsoft Edge through whole journeys. They start their own copies of the API (port 8081) and web app (port 5181) on the test database:

```powershell
cd backend
.\mvnw.cmd package -DskipTests
cd ..\frontend
npm run e2e
```

## Documentation

- [Requirements](docs/PRD.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Plan and progress](docs/PLAN.md)
- [Reports: how figures are calculated](docs/REPORTS.md)
- [Deployment](docs/DEPLOYMENT.md)

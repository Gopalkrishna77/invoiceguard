# InvoiceGuard

Invoicing and accounts receivable for freelancers, agencies and small businesses.

**Status: milestone 1 of 8.** The app runs locally end to end but only shows a system status page. It goes online in milestone 8. See [the plan](docs/PLAN.md).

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

**Each time**, in two terminals:

```powershell
cd backend
.\mvnw.cmd spring-boot:run
```

```powershell
cd frontend
npm run dev
```

Open http://localhost:5180. The database tables are created and updated when the back end starts.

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

## Documentation

- [Requirements](docs/PRD.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Plan and progress](docs/PLAN.md)
- [Deployment](docs/DEPLOYMENT.md)

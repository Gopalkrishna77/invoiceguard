# Deploying InvoiceGuard (free hosting)

Status: **in progress (milestone 8); nothing is online yet.** Correct this guide as you go through it the first time.

Type secrets only into the Neon, Render and Netlify dashboards. Never put them in Git, chat or screenshots.

## 1. Database: Neon
1. Create a project with **PostgreSQL 16**, in Singapore if it is offered.
2. Copy the **direct** connection details (turn connection pooling off). You need the host, database, user and password.

## 2. API: Render
1. Choose **New → Blueprint** and select the GitHub repository. Render reads `render.yaml`.
2. Enter these values:

| Key | Value |
|---|---|
| `DB_URL` | `jdbc:postgresql://HOST/DATABASE?sslmode=require` |
| `DB_USERNAME` | Neon user |
| `DB_PASSWORD` | Neon password |
| `APP_WEB_ORIGIN` | The Netlify address, for example `https://YOUR-SITE.netlify.app`, with no trailing slash |

Neon shows an address starting with `postgresql://user:password@`. Java needs the `jdbc:` form above, without the user and password.

`render.yaml` already turns sign-ups off, the demo on, and real email off. Render also asks for `APP_JOBS_SECRET` (see below).

3. When it is live, open `https://YOUR-API.onrender.com/health`. It should show `{"status":"UP"}`.

### Email and the daily job (optional at first)

| Key | Value |
|---|---|
| `APP_MAIL_PROVIDER` | `brevo` to send real email; leave unset to keep capturing it |
| `BREVO_API_KEY` | From Brevo → SMTP & API → API keys |
| `APP_MAIL_FROM_EMAIL` | A sender address verified in Brevo |
| `APP_MAIL_FROM_NAME` | The name shown on emails |
| `APP_JOBS_SECRET` | A long random value, also saved as the GitHub secret `APP_JOBS_SECRET` |

**Never set `APP_DEV_MAILBOX=true` on a public server.** It shows every email, including password-reset links, to anyone.

In GitHub → Settings → Secrets and variables → Actions, add `API_ORIGIN` (the Render address) and `APP_JOBS_SECRET`. The **Daily reminders** workflow then wakes the server each morning and runs the reminder check.

### The public demo
"Try the live demo" gives each visitor their own organisation with sample data. Email in a demo is never sent, whatever the mail provider.

| Key | Default | Meaning |
|---|---|---|
| `APP_DEMO_ENABLED` | `true` | Turns the demo on or off |
| `APP_DEMO_LIFETIME_HOURS` | `24` | Age at which a sandbox is deleted |
| `APP_DEMO_MAX_LIVE` | `300` | Most sandboxes at one time |
| `APP_DEMO_PER_ADDRESS_PER_HOUR` | `10` | New sandboxes per network address |

Expired sandboxes are deleted every 20 minutes while the server is awake, and before each new demo starts.

## 3. Web app: Netlify
1. Add a new site from the same repository. Netlify reads `netlify.toml`.
2. Set `VITE_API_ORIGIN` to the Render address, with no trailing slash. The build stops if it is missing.
3. If the site's address differs from the one given to Render, update `APP_WEB_ORIGIN` there.

## 4. Check it
- The site shows "Everything is running", and the version matches the latest commit.
- The browser console shows no Content Security Policy or CORS errors.
- Leave it for 20 minutes, reload, and record the wake-up time in `PLAN.md`.

## Rollback
- **Web app or API:** redeploy an earlier version from the Netlify or Render dashboard.
- **Database:** migrations only go forwards. Fix a bad one with a new migration. Backup and restore are covered in milestone 8.

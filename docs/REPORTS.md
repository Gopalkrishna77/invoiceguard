# InvoiceGuard: How the reports are calculated

Every figure is per currency; amounts in different currencies are never converted or added together. "Today" is the organisation's date in its own time zone (Organisation settings). Sales managers see figures for their own customers only. The code is in `backend/src/main/java/com/invoiceguard/reporting/ReportService.java`; each definition below is repeated next to its query there.

| Figure | Definition |
|---|---|
| Owed (outstanding) | Sum of what is still owed on issued invoices: total − payments applied − credit notes. Voided and written-off invoices owe nothing. |
| Overdue | The part of "owed" on invoices whose due date is before today. |
| Due soon | The part of "owed" on invoices due from today up to 30 days ahead. |
| Collected this month | Payments received this calendar month that weren't reversed, including money not yet applied to an invoice. |
| Unused credit | Money received but not yet applied to any invoice. |
| Invoiced this month | Totals of invoices issued this calendar month, except voided ones. Written-off invoices still count: they were invoiced. |
| Average days to pay | For invoices fully paid by payments in the last 90 days: the average number of days from the issue date to the payment that settled them. Invoices settled by credit notes aren't counted. |
| Aging buckets | What is owed, grouped by days past the due date: not yet due, 1–30, 31–60, 61–90, over 90. |
| Monthly trend | For each of the last 12 months: invoiced (as above) and collected (as above). Months with nothing show zero. |

## CSV exports

- **Aging**, **invoices** (optionally limited to an issue-date range) and **payments**.
- UTF-8 with a byte-order mark, so Excel shows ₹ and non-English names correctly; every field is quoted.
- Text that a spreadsheet would treat as a formula (starting with `=`, `+`, `-`, `@`, a tab or a carriage return) gets a leading apostrophe, so a customer named `=HYPERLINK(...)` can't run anything when the file is opened.
- Each download is recorded in the audit log with the report name and row count.

## Known limits

- Collection forecasts are not included (planned for version 1.1).
- The PDF and CSV group thousands the Western way (112,264.00); the screen follows the browser's locale.

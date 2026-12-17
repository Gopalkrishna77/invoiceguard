package com.invoiceguard.reporting;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.invoiceguard.audit.AuditLog;
import com.invoiceguard.customer.Customers;
import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.identity.Permission;

@RestController
class ReportController {

	private final ReportService reports;
	private final JdbcClient jdbc;
	private final AuditLog audit;

	ReportController(ReportService reports, JdbcClient jdbc, AuditLog audit) {
		this.reports = reports;
		this.jdbc = jdbc;
		this.audit = audit;
	}

	@GetMapping("/api/v1/reports/summary")
	ReportService.Summary summary(CurrentMember member) {
		return reports.summary(member);
	}

	@GetMapping("/api/v1/reports/aging")
	ReportService.Aging aging(CurrentMember member) {
		return reports.aging(member);
	}

	@GetMapping("/api/v1/reports/trend")
	ReportService.Trend trend(CurrentMember member, @RequestParam(defaultValue = "12") int months) {
		return reports.trend(member, months);
	}

	// ---- CSV exports ----

	@GetMapping("/api/v1/exports/aging.csv")
	@Transactional
	ResponseEntity<byte[]> agingCsv(CurrentMember member) {
		ReportService.Aging aging = reports.aging(member);
		Csv csv = new Csv("Customer", "Currency", "Not yet due", "1-30 days", "31-60 days", "61-90 days",
				"Over 90 days", "Total owed");
		for (var currency : aging.currencies()) {
			for (var row : currency.customers()) {
				var b = row.buckets();
				csv.row(row.customer(), currency.currency(), b.current(), b.days1to30(), b.days31to60(),
						b.days61to90(), b.over90(), b.total());
			}
		}
		return file(member, csv, "aging-" + aging.asOf() + ".csv", "aging");
	}

	@GetMapping("/api/v1/exports/invoices.csv")
	@Transactional
	ResponseEntity<byte[]> invoicesCsv(CurrentMember member,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		member.require(Permission.VIEW_REPORTS);
		Csv csv = new Csv("Number", "Status", "Customer", "Issue date", "Due date", "Currency", "Total", "Paid",
				"Credited", "Written off", "Owed");
		jdbc.sql("""
				SELECT i.number, i.status, c.display_name, i.issue_date, i.due_date, i.currency, i.total,
				       i.amount_paid, i.amount_credited, coalesce(i.written_off_amount, 0) AS written_off,
				       CASE WHEN i.status = 'ISSUED' THEN i.total - i.amount_paid - i.amount_credited ELSE 0 END AS owed
				FROM invoice i JOIN customer c ON c.id = i.customer_id
				WHERE i.organization_id = :org AND i.status <> 'DRAFT'
				  AND (:onlyMine = false OR c.account_manager_id = :manager)
				  AND (CAST(:from AS date) IS NULL OR i.issue_date >= :from)
				  AND (CAST(:to AS date) IS NULL OR i.issue_date <= :to)
				ORDER BY i.issue_date, i.number
				""")
			.param("org", member.organizationId())
			.param("onlyMine", !Customers.seesAll(member))
			.param("manager", member.membershipId())
			.param("from", from)
			.param("to", to)
			.query((rs, n) -> {
				int places = com.invoiceguard.invoice.InvoiceCalculator.minorUnits(rs.getString("currency"));
				csv.row(rs.getString("number"), rs.getString("status"), rs.getString("display_name"),
						rs.getObject("issue_date", LocalDate.class), rs.getObject("due_date", LocalDate.class),
						rs.getString("currency"), scale(rs.getBigDecimal("total"), places),
						scale(rs.getBigDecimal("amount_paid"), places), scale(rs.getBigDecimal("amount_credited"), places),
						scale(rs.getBigDecimal("written_off"), places), scale(rs.getBigDecimal("owed"), places));
				return null;
			})
			.list();
		return file(member, csv, "invoices.csv", "invoices");
	}

	@GetMapping("/api/v1/exports/payments.csv")
	@Transactional
	ResponseEntity<byte[]> paymentsCsv(CurrentMember member) {
		member.require(Permission.VIEW_REPORTS);
		Csv csv = new Csv("Received on", "Customer", "Method", "Reference", "Currency", "Amount", "Not yet applied",
				"Status");
		jdbc.sql("""
				SELECT p.received_on, c.display_name, p.method, p.reference, p.currency, p.amount, p.unallocated, p.status
				FROM payment p JOIN customer c ON c.id = p.customer_id
				WHERE p.organization_id = :org AND (:onlyMine = false OR c.account_manager_id = :manager)
				ORDER BY p.received_on, p.created_at
				""")
			.param("org", member.organizationId())
			.param("onlyMine", !Customers.seesAll(member))
			.param("manager", member.membershipId())
			.query((rs, n) -> {
				int places = com.invoiceguard.invoice.InvoiceCalculator.minorUnits(rs.getString("currency"));
				csv.row(rs.getObject("received_on", LocalDate.class), rs.getString("display_name"), rs.getString("method"),
						rs.getString("reference"), rs.getString("currency"), scale(rs.getBigDecimal("amount"), places),
						scale(rs.getBigDecimal("unallocated"), places), rs.getString("status"));
				return null;
			})
			.list();
		return file(member, csv, "payments.csv", "payments");
	}

	/** Exports contain customer data, so each one is recorded. */
	private ResponseEntity<byte[]> file(CurrentMember member, Csv csv, String name, String report) {
		member.require(Permission.VIEW_REPORTS);
		audit.record(member.organizationId(), member.userId(), "report.exported", "organization",
				member.organizationId(), Map.of("report", report, "rows", csv.rows()));
		return ResponseEntity.ok()
			.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
			.header(HttpHeaders.CACHE_CONTROL, "private, no-store")
			.body(csv.bytes());
	}

	private static BigDecimal scale(BigDecimal value, int places) {
		return value.setScale(places, java.math.RoundingMode.UNNECESSARY);
	}
}

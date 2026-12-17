package com.invoiceguard.reporting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.invoiceguard.customer.Customers;
import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.identity.Organizations;
import com.invoiceguard.identity.Permission;
import com.invoiceguard.invoice.InvoiceCalculator;

/**
 * Receivables reports. Definitions are in docs/REPORTS.md and repeated beside each query.
 * Amounts in different currencies are never added together: every figure is per currency.
 * "Today" is the organisation's date in its own time zone. Sales managers see only the
 * customers assigned to them.
 */
@Service
class ReportService {

	record Summary(LocalDate asOf, List<CurrencySummary> currencies, Double averageDaysToPay, int paidInvoicesMeasured) {
	}

	record CurrencySummary(String currency, BigDecimal outstanding, BigDecimal overdue, BigDecimal dueSoon,
			BigDecimal collectedThisMonth, BigDecimal invoicedThisMonth, BigDecimal unusedCredit, int openInvoices,
			int overdueInvoices) {
	}

	record Buckets(BigDecimal current, BigDecimal days1to30, BigDecimal days31to60, BigDecimal days61to90,
			BigDecimal over90, BigDecimal total) {
	}

	record CustomerAging(UUID customerId, String customer, Buckets buckets) {
	}

	record CurrencyAging(String currency, Buckets totals, List<CustomerAging> customers) {
	}

	record Aging(LocalDate asOf, List<CurrencyAging> currencies) {
	}

	record Month(String month, BigDecimal invoiced, BigDecimal collected) {
	}

	record CurrencyTrend(String currency, List<Month> months) {
	}

	record Trend(LocalDate asOf, List<CurrencyTrend> currencies) {
	}

	private final JdbcClient jdbc;
	private final Organizations organizations;

	ReportService(JdbcClient jdbc, Organizations organizations) {
		this.jdbc = jdbc;
		this.organizations = organizations;
	}

	/** The rows a member may see: sales managers only their own customers'. */
	private static final String VISIBLE = "(:onlyMine = false OR c.account_manager_id = :manager)";

	private JdbcClient.StatementSpec scoped(CurrentMember member, String sql) {
		return jdbc.sql(sql)
			.param("org", member.organizationId())
			.param("onlyMine", !Customers.seesAll(member))
			.param("manager", member.membershipId());
	}

	@Transactional(readOnly = true)
	Summary summary(CurrentMember member) {
		member.require(Permission.VIEW_REPORTS);
		LocalDate today = organizations.today(member.organizationId());
		LocalDate monthStart = today.withDayOfMonth(1);
		Map<String, Map<String, Object>> rows = new TreeMap<>();

		// Outstanding: what is still owed on issued invoices. Overdue: the part past its due date.
		// Due soon: owed and due within the next 30 days.
		scoped(member, """
				SELECT i.currency,
				       sum(i.total - i.amount_paid - i.amount_credited) AS outstanding,
				       coalesce(sum(i.total - i.amount_paid - i.amount_credited) FILTER (WHERE i.due_date < :today), 0) AS overdue,
				       coalesce(sum(i.total - i.amount_paid - i.amount_credited)
				                FILTER (WHERE i.due_date >= :today AND i.due_date < :soon), 0) AS due_soon,
				       count(*) AS open_invoices,
				       count(*) FILTER (WHERE i.due_date < :today) AS overdue_invoices
				FROM invoice i JOIN customer c ON c.id = i.customer_id
				WHERE i.organization_id = :org AND i.status = 'ISSUED'
				  AND i.total - i.amount_paid - i.amount_credited > 0 AND %s
				GROUP BY i.currency
				""".formatted(VISIBLE))
			.param("today", today)
			.param("soon", today.plusDays(30))
			.query((rs, n) -> {
				Map<String, Object> r = row(rows, rs.getString("currency"));
				r.put("outstanding", rs.getBigDecimal("outstanding"));
				r.put("overdue", rs.getBigDecimal("overdue"));
				r.put("dueSoon", rs.getBigDecimal("due_soon"));
				r.put("open", rs.getInt("open_invoices"));
				r.put("overdueCount", rs.getInt("overdue_invoices"));
				return null;
			})
			.list();

		// Collected: money received this calendar month (payments not reversed), applied or not.
		// Unused credit: received but not yet applied to any invoice.
		scoped(member, """
				SELECT p.currency,
				       coalesce(sum(p.amount) FILTER (WHERE p.received_on >= :monthStart AND p.received_on <= :today), 0) AS collected,
				       sum(p.unallocated) AS credit
				FROM payment p JOIN customer c ON c.id = p.customer_id
				WHERE p.organization_id = :org AND p.status = 'RECORDED' AND %s
				GROUP BY p.currency
				""".formatted(VISIBLE))
			.param("monthStart", monthStart)
			.param("today", today)
			.query((rs, n) -> {
				Map<String, Object> r = row(rows, rs.getString("currency"));
				r.put("collected", rs.getBigDecimal("collected"));
				r.put("credit", rs.getBigDecimal("credit"));
				return null;
			})
			.list();

		// Invoiced: totals of invoices issued this month, except voided ones.
		scoped(member, """
				SELECT i.currency, sum(i.total) AS invoiced
				FROM invoice i JOIN customer c ON c.id = i.customer_id
				WHERE i.organization_id = :org AND i.status IN ('ISSUED', 'WRITTEN_OFF')
				  AND i.issue_date >= :monthStart AND i.issue_date <= :today AND %s
				GROUP BY i.currency
				""".formatted(VISIBLE))
			.param("monthStart", monthStart)
			.param("today", today)
			.query((rs, n) -> row(rows, rs.getString("currency")).put("invoiced", rs.getBigDecimal("invoiced")))
			.list();

		List<CurrencySummary> currencies = rows.entrySet().stream().map(e -> {
			String cur = e.getKey();
			Map<String, Object> r = e.getValue();
			return new CurrencySummary(cur, money(r.get("outstanding"), cur), money(r.get("overdue"), cur),
					money(r.get("dueSoon"), cur), money(r.get("collected"), cur), money(r.get("invoiced"), cur),
					money(r.get("credit"), cur), (int) r.getOrDefault("open", 0), (int) r.getOrDefault("overdueCount", 0));
		}).toList();

		// Average days to pay: for invoices fully paid by payments in the last 90 days, the days
		// from issue to the payment that settled them. Credit notes don't count as paying.
		var speed = scoped(member, """
				SELECT avg(settled - issue_date) AS days, count(*) AS invoices FROM (
				    SELECT i.issue_date, max(p.received_on) AS settled
				    FROM invoice i
				    JOIN customer c ON c.id = i.customer_id
				    JOIN payment_allocation a ON a.invoice_id = i.id
				    JOIN payment p ON p.id = a.payment_id AND p.status = 'RECORDED'
				    WHERE i.organization_id = :org AND i.status = 'ISSUED' AND i.amount_paid > 0
				      AND i.total - i.amount_paid - i.amount_credited = 0 AND %s
				    GROUP BY i.id, i.issue_date
				) paid
				WHERE settled >= :since
				""".formatted(VISIBLE))
			.param("since", today.minusDays(90))
			.query((rs, n) -> new Object[] { rs.getObject("days") == null ? null : rs.getDouble("days"),
					rs.getInt("invoices") })
			.single();
		Double days = speed[0] == null ? null : Math.round((Double) speed[0] * 10) / 10.0;
		return new Summary(today, currencies, days, (int) speed[1]);
	}

	/**
	 * Aging: what is owed, by how long past due. "Current" is not yet due; then 1–30, 31–60,
	 * 61–90 and over 90 days past the due date.
	 */
	@Transactional(readOnly = true)
	Aging aging(CurrentMember member) {
		member.require(Permission.VIEW_REPORTS);
		LocalDate today = organizations.today(member.organizationId());
		Map<String, Map<UUID, Object[]>> byCurrency = new TreeMap<>();
		scoped(member, """
				SELECT i.currency, c.id AS customer_id, c.display_name,
				       sum(i.total - i.amount_paid - i.amount_credited) FILTER (WHERE i.due_date >= :today) AS b0,
				       sum(i.total - i.amount_paid - i.amount_credited) FILTER (WHERE :today - i.due_date BETWEEN 1 AND 30) AS b1,
				       sum(i.total - i.amount_paid - i.amount_credited) FILTER (WHERE :today - i.due_date BETWEEN 31 AND 60) AS b2,
				       sum(i.total - i.amount_paid - i.amount_credited) FILTER (WHERE :today - i.due_date BETWEEN 61 AND 90) AS b3,
				       sum(i.total - i.amount_paid - i.amount_credited) FILTER (WHERE :today - i.due_date > 90) AS b4
				FROM invoice i JOIN customer c ON c.id = i.customer_id
				WHERE i.organization_id = :org AND i.status = 'ISSUED'
				  AND i.total - i.amount_paid - i.amount_credited > 0 AND %s
				GROUP BY i.currency, c.id, c.display_name
				""".formatted(VISIBLE))
			.param("today", today)
			.query((rs, n) -> byCurrency.computeIfAbsent(rs.getString("currency"), k -> new LinkedHashMap<>())
				.put(rs.getObject("customer_id", UUID.class), new Object[] { rs.getString("display_name"),
						rs.getBigDecimal("b0"), rs.getBigDecimal("b1"), rs.getBigDecimal("b2"), rs.getBigDecimal("b3"),
						rs.getBigDecimal("b4") }))
			.list();

		List<CurrencyAging> currencies = new ArrayList<>();
		byCurrency.forEach((cur, customers) -> {
			BigDecimal[] totals = new BigDecimal[5];
			List<CustomerAging> rows = new ArrayList<>();
			customers.forEach((id, r) -> {
				BigDecimal[] values = new BigDecimal[5];
				for (int b = 0; b < 5; b++) {
					values[b] = money(r[b + 1], cur);
					totals[b] = totals[b] == null ? values[b] : totals[b].add(values[b]);
				}
				rows.add(new CustomerAging(id, (String) r[0], buckets(values)));
			});
			rows.sort((a, b) -> b.buckets().total().compareTo(a.buckets().total()));
			currencies.add(new CurrencyAging(cur, buckets(totals), rows));
		});
		return new Aging(today, currencies);
	}

	/**
	 * Month by month: invoiced (totals of invoices issued that month, except voided) and
	 * collected (payments received that month, not reversed). Months with nothing show zero.
	 */
	@Transactional(readOnly = true)
	Trend trend(CurrentMember member, int months) {
		member.require(Permission.VIEW_REPORTS);
		LocalDate today = organizations.today(member.organizationId());
		YearMonth last = YearMonth.from(today);
		YearMonth first = last.minusMonths(Math.clamp(months, 1, 24) - 1L);
		Map<String, Map<YearMonth, BigDecimal[]>> data = new TreeMap<>();

		scoped(member, """
				SELECT i.currency, date_trunc('month', i.issue_date)::date AS m, sum(i.total) AS amount
				FROM invoice i JOIN customer c ON c.id = i.customer_id
				WHERE i.organization_id = :org AND i.status IN ('ISSUED', 'WRITTEN_OFF')
				  AND i.issue_date >= :from AND i.issue_date <= :today AND %s
				GROUP BY i.currency, m
				""".formatted(VISIBLE))
			.param("from", first.atDay(1))
			.param("today", today)
			.query((rs, n) -> cell(data, rs.getString(1), rs.getObject(2, LocalDate.class))[0] = rs.getBigDecimal(3))
			.list();
		scoped(member, """
				SELECT p.currency, date_trunc('month', p.received_on)::date AS m, sum(p.amount) AS amount
				FROM payment p JOIN customer c ON c.id = p.customer_id
				WHERE p.organization_id = :org AND p.status = 'RECORDED'
				  AND p.received_on >= :from AND p.received_on <= :today AND %s
				GROUP BY p.currency, m
				""".formatted(VISIBLE))
			.param("from", first.atDay(1))
			.param("today", today)
			.query((rs, n) -> cell(data, rs.getString(1), rs.getObject(2, LocalDate.class))[1] = rs.getBigDecimal(3))
			.list();

		List<CurrencyTrend> currencies = new ArrayList<>();
		data.forEach((cur, byMonth) -> {
			List<Month> series = new ArrayList<>();
			for (YearMonth m = first; !m.isAfter(last); m = m.plusMonths(1)) {
				BigDecimal[] v = byMonth.getOrDefault(m, new BigDecimal[2]);
				series.add(new Month(m.toString(), money(v[0], cur), money(v[1], cur)));
			}
			currencies.add(new CurrencyTrend(cur, series));
		});
		return new Trend(today, currencies);
	}

	private static BigDecimal[] cell(Map<String, Map<YearMonth, BigDecimal[]>> data, String currency, LocalDate month) {
		return data.computeIfAbsent(currency, k -> new TreeMap<>())
			.computeIfAbsent(YearMonth.from(month), k -> new BigDecimal[2]);
	}

	private static Buckets buckets(BigDecimal[] v) {
		BigDecimal total = v[0].add(v[1]).add(v[2]).add(v[3]).add(v[4]);
		return new Buckets(v[0], v[1], v[2], v[3], v[4], total);
	}

	private static Map<String, Object> row(Map<String, Map<String, Object>> rows, String currency) {
		return rows.computeIfAbsent(currency, k -> new LinkedHashMap<>());
	}

	private static BigDecimal money(Object value, String currency) {
		BigDecimal amount = value == null ? BigDecimal.ZERO : (BigDecimal) value;
		return amount.setScale(InvoiceCalculator.minorUnits(currency), java.math.RoundingMode.UNNECESSARY);
	}
}

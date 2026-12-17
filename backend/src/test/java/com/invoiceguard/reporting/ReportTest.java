package com.invoiceguard.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.invoiceguard.IntegrationTest;

import jakarta.servlet.http.Cookie;

/**
 * Builds a known book of invoices and payments, then checks every report figure against
 * numbers worked out by hand. Dates use the organisation's time zone (Asia/Kolkata), as the
 * reports do, so the test can't fail around midnight on a machine set to another zone.
 */
class ReportTest extends IntegrationTest {

	static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

	Cookie owner;
	String inr;
	String usd;

	@BeforeEach
	void setUp() throws Exception {
		owner = register("Acme", "Ada Owner", "ada@example.test");
		inr = customer("Northwind Traders", "INR");
		usd = customer("Fabrikam Inc", "USD");

		invoice(inr, TODAY.minusDays(75), TODAY.minusDays(45), "1000"); // 31–60 days late
		String partPaid = invoice(inr, TODAY.minusDays(35), TODAY.minusDays(5), "500"); // 1–30 days late
		invoice(inr, TODAY, TODAY.plusDays(10), "800"); // not yet due, due within 30 days
		String voided = invoice(inr, TODAY, TODAY.plusDays(10), "999");
		postAs(owner, "/api/v1/invoices/" + voided + "/void", "{\"reason\": \"Mistake\"}").andExpect(status().isOk());
		invoice(usd, TODAY.minusDays(100), TODAY.minusDays(95), "100"); // over 90 days late
		String paidInFull = invoice(inr, TODAY.minusDays(12), TODAY.plusDays(18), "400");

		pay(inr, "250", partPaid, "200"); // 50 left as credit
		pay(inr, "400", paidInFull, "400"); // settles an invoice issued 12 days ago
	}

	String customer(String name, String currency) throws Exception {
		return json(postAs(owner, "/api/v1/customers", """
				{"displayName": "%s", "currency": "%s"}
				""".formatted(name, currency)).andReturn(), "$.id");
	}

	String invoice(String customer, LocalDate issued, LocalDate due, String amount) throws Exception {
		String id = json(postAs(owner, "/api/v1/invoices", """
				{"customerId": "%s", "issueDate": "%s", "dueDate": "%s",
				 "lines": [{"description": "Work", "quantity": "1", "unitPrice": "%s"}]}
				""".formatted(customer, issued, due, amount)).andReturn(), "$.id");
		postAs(owner, "/api/v1/invoices/" + id + "/issue", "{}").andExpect(status().isOk());
		return id;
	}

	void pay(String customer, String amount, String invoice, String applied) throws Exception {
		postAs(owner, "/api/v1/payments", """
				{"customerId": "%s", "amount": "%s", "receivedOn": "%s", "method": "UPI",
				 "idempotencyKey": "%s", "allocations": [{"invoiceId": "%s", "amount": "%s"}]}
				""".formatted(customer, amount, TODAY, UUID.randomUUID(), invoice, applied))
			.andExpect(status().isCreated());
	}

	@Test
	void theSummaryMatchesFiguresWorkedOutByHand() throws Exception {
		getAs(owner, "/api/v1/reports/summary").andExpect(status().isOk())
			.andExpect(jsonPath("$.currencies.length()").value(2))
			.andExpect(jsonPath("$.currencies[0].currency").value("INR"))
			// 1000 + (500 − 200) + 800; the voided and fully paid invoices owe nothing.
			.andExpect(jsonPath("$.currencies[0].outstanding").value("2100.00"))
			.andExpect(jsonPath("$.currencies[0].overdue").value("1300.00"))
			.andExpect(jsonPath("$.currencies[0].dueSoon").value("800.00"))
			.andExpect(jsonPath("$.currencies[0].openInvoices").value(3))
			.andExpect(jsonPath("$.currencies[0].overdueInvoices").value(2))
			// Both payments arrived today: 250 + 400, including the 50 not yet applied.
			.andExpect(jsonPath("$.currencies[0].collectedThisMonth").value("650.00"))
			.andExpect(jsonPath("$.currencies[0].unusedCredit").value("50.00"))
			// Only the 800 invoice was issued this month that wasn't voided (the 400 one
			// was issued 12 days ago, which may be last month).
			.andExpect(jsonPath("$.currencies[0].invoicedThisMonth")
				.value(TODAY.minusDays(12).getMonth() == TODAY.getMonth() ? "1200.00" : "800.00"))
			// Different currencies are never added together.
			.andExpect(jsonPath("$.currencies[1].currency").value("USD"))
			.andExpect(jsonPath("$.currencies[1].outstanding").value("100.00"))
			// The one invoice paid in full was paid 12 days after it was issued.
			.andExpect(jsonPath("$.averageDaysToPay").value(12.0))
			.andExpect(jsonPath("$.paidInvoicesMeasured").value(1));
	}

	@Test
	void agingSortsWhatIsOwedByHowLate() throws Exception {
		getAs(owner, "/api/v1/reports/aging").andExpect(status().isOk())
			.andExpect(jsonPath("$.currencies[0].currency").value("INR"))
			.andExpect(jsonPath("$.currencies[0].totals.current").value("800.00"))
			.andExpect(jsonPath("$.currencies[0].totals.days1to30").value("300.00"))
			.andExpect(jsonPath("$.currencies[0].totals.days31to60").value("1000.00"))
			.andExpect(jsonPath("$.currencies[0].totals.days61to90").value("0.00"))
			.andExpect(jsonPath("$.currencies[0].totals.total").value("2100.00"))
			.andExpect(jsonPath("$.currencies[0].customers[0].customer").value("Northwind Traders"))
			.andExpect(jsonPath("$.currencies[1].totals.over90").value("100.00"));
	}

	@Test
	void theTrendCoversEveryMonthIncludingEmptyOnes() throws Exception {
		String thisMonth = YearMonth.from(TODAY).toString();
		getAs(owner, "/api/v1/reports/trend?months=6").andExpect(status().isOk())
			.andExpect(jsonPath("$.currencies[0].months.length()").value(6))
			.andExpect(jsonPath("$.currencies[0].months[5].month").value(thisMonth))
			.andExpect(jsonPath("$.currencies[0].months[5].collected").value("650.00"))
			.andExpect(jsonPath("$.currencies[0].months[0].collected").value("0.00"));
	}

	@Test
	void salesManagersSeeOnlyTheirOwnCustomers() throws Exception {
		Cookie sales = addMember(owner, "Sam Sales", "sam@example.test", "SALES_MANAGER");
		getAs(sales, "/api/v1/reports/summary").andExpect(jsonPath("$.currencies.length()").value(0));
		getAs(sales, "/api/v1/reports/aging").andExpect(jsonPath("$.currencies.length()").value(0));
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/reports/summary").andExpect(jsonPath("$.currencies.length()").value(0));
	}

	@Test
	void csvExportsAreCompleteSafeForSpreadsheetsAndAudited() throws Exception {
		String sneaky = customer("=2+5*cmd|calc", "INR");
		invoice(sneaky, TODAY, TODAY.plusDays(5), "10");

		String aging = mvc.perform(get("/api/v1/exports/aging.csv").cookie(owner))
			.andExpect(status().isOk())
			.andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("attachment")))
			.andReturn()
			.getResponse()
			.getContentAsString(StandardCharsets.UTF_8);
		assertThat(aging).startsWith("﻿\"Customer\",\"Currency\"")
			.contains("\"Northwind Traders\",\"INR\",\"800.00\",\"300.00\",\"1000.00\",\"0.00\",\"0.00\",\"2100.00\"")
			.contains("\"'=2+5*cmd|calc\"");

		String invoices = mvc.perform(get("/api/v1/exports/invoices.csv").cookie(owner))
			.andReturn()
			.getResponse()
			.getContentAsString(StandardCharsets.UTF_8);
		assertThat(invoices.lines().count()).isEqualTo(1 + 7);
		assertThat(invoices).contains("\"VOID\"").doesNotContain("\"DRAFT\"");

		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("report.exported"))
			.andExpect(jsonPath("$.items[0].details.report").value("invoices"))
			.andExpect(jsonPath("$.items[0].details.rows").value(7));
	}

	@Test
	void csvFieldsEscapeFormulasButNotNumbers() {
		assertThat(Csv.field("=1+1")).isEqualTo("\"'=1+1\"");
		assertThat(Csv.field("@SUM(A1)")).isEqualTo("\"'@SUM(A1)\"");
		assertThat(Csv.field("Plain \"quoted\" text")).isEqualTo("\"Plain \"\"quoted\"\" text\"");
		assertThat(Csv.field(new java.math.BigDecimal("-5.00"))).isEqualTo("\"-5.00\"");
		assertThat(Csv.field(null)).isEqualTo("\"\"");
	}
}

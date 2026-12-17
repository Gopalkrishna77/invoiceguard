package com.invoiceguard.demo;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.invoiceguard.customer.DemoCustomers;
import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.identity.DemoAccounts;
import com.invoiceguard.identity.OrganizationProfile;
import com.invoiceguard.identity.Role;
import com.invoiceguard.invoice.DemoInvoices;
import com.invoiceguard.invoice.DemoInvoices.Line;
import com.invoiceguard.payment.DemoPayments;
import com.invoiceguard.reminder.DemoReminders;
import com.invoiceguard.tax.DemoTaxCodes;

/**
 * Fills a new demo sandbox with six months of a fictional design studio's invoicing. Everything
 * goes through the normal services, so totals, numbering, the audit log and the reports are exactly
 * what real use would produce. Dates are relative to today, so the dashboard always looks current.
 * All names, addresses and tax numbers are made up; email addresses use the reserved
 * {@code .example} domain.
 */
@Component
class DemoSeeder {

	static final String OWNER_NAME = "Demo Visitor";

	private static final String PRIYA = "Priya Nair";

	private static final String ARJUN = "Arjun Mehta";

	private static final String KAVYA = "Kavya Iyer";

	private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

	private record Planned(String key, String customer, int issuedDaysAgo, String reference, List<Line> lines) {
	}

	private final DemoAccounts accounts;
	private final DemoCustomers customers;
	private final DemoTaxCodes taxCodes;
	private final DemoInvoices invoices;
	private final DemoPayments payments;
	private final DemoReminders reminders;

	DemoSeeder(DemoAccounts accounts, DemoCustomers customers, DemoTaxCodes taxCodes, DemoInvoices invoices,
			DemoPayments payments, DemoReminders reminders) {
		this.accounts = accounts;
		this.customers = customers;
		this.taxCodes = taxCodes;
		this.invoices = invoices;
		this.payments = payments;
		this.reminders = reminders;
	}

	/** Creates and fills a sandbox in one transaction, and returns its owner. */
	@Transactional
	CurrentMember create(Duration lifetime) {
		LocalDate today = LocalDate.now(ZONE);
		DemoAccounts.Sandbox sandbox = accounts.create(
				new OrganizationProfile("Lotus Lane Studio", "Lotus Lane Creative Private Limited",
						"billing@lotuslane.example", "+91 80 4000 1234", "https://lotuslane.example", "29AAACL0000A1Z5",
						"4th Floor, 12 Residency Road", "Ashok Nagar", "Bengaluru", "Karnataka", "560025", "IN",
						"INR", "Asia/Kolkata", 30, "LL-"),
				OWNER_NAME,
				List.of(new DemoAccounts.Teammate(PRIYA, Role.FINANCE_ADMIN),
						new DemoAccounts.Teammate(ARJUN, Role.SALES_MANAGER),
						new DemoAccounts.Teammate(KAVYA, Role.ACCOUNTANT)),
				lifetime);
		CurrentMember owner = sandbox.owner();
		CurrentMember finance = sandbox.teammates().get(PRIYA);
		CurrentMember sales = sandbox.teammates().get(ARJUN);

		// ---- Tax codes ----
		UUID gst18 = taxCodes.create(owner, "GST 18%", "Within Karnataka",
				List.of(part("CGST", "9"), part("SGST", "9")));
		UUID igst18 = taxCodes.create(owner, "IGST 18%", "Other Indian states",
				List.of(part("IGST", "18")));
		taxCodes.create(owner, "GST 5%", "Printed material, within Karnataka",
				List.of(part("CGST", "2.5"), part("SGST", "2.5")));
		UUID export = taxCodes.create(owner, "Export (zero-rated)", "Services to clients outside India",
				List.of(part("IGST", "0")));

		// ---- Customers ----
		Map<String, UUID> c = new HashMap<>();
		c.put("bluepeak", customers.create(owner, new DemoCustomers.Sample("Bluepeak Logistics",
				"Bluepeak Logistics Private Limited", "accounts@bluepeak.example", "+91 22 4000 2001",
				"27AABCB0000B1Z2", "Unit 7, Andheri Industrial Estate", "Mumbai", "Maharashtra", "400053", "IN", "INR",
				30, "Rohan Desai", "Accounts payable", null)));
		c.put("saffron", customers.create(owner, new DemoCustomers.Sample("Saffron Table Restaurants",
				"Saffron Table Hospitality LLP", "finance@saffrontable.example", "+91 20 4000 3002", "27AAFFS0000C1Z8",
				"21 FC Road", "Pune", "Maharashtra", "411004", "IN", "INR", 15, "Meera Kulkarni", "Finance manager",
				sales.membershipId())));
		c.put("kestrel", customers.create(owner, new DemoCustomers.Sample("Kestrel Health Clinics",
				"Kestrel Healthcare Private Limited", "payables@kestrelhealth.example", "+91 80 4000 4003",
				"29AABCK0000D1Z4", "88 Indiranagar 100 Feet Road", "Bengaluru", "Karnataka", "560038", "IN", "INR",
				45, "Dr Sanjay Raman", "Operations head", null)));
		c.put("monsoon", customers.create(owner, new DemoCustomers.Sample("Monsoon Outdoor Gear",
				"Monsoon Outdoor Gear Private Limited", "hello@monsoongear.example", "+91 484 400 5004",
				"32AAECM0000E1Z6", "Marine Drive Shopping Arcade", "Kochi", "Kerala", "682031", "IN", "INR", 30,
				"Anita Thomas", "Founder", sales.membershipId())));
		c.put("cedar", customers.create(owner, new DemoCustomers.Sample("Cedar & Pine Analytics", "Cedar & Pine Analytics Inc.",
				"ap@cedarpine.example", "+1 512 555 0142", null, "500 Congress Avenue", "Austin", "Texas", "78701",
				"US", "USD", 30, "Jordan Ellis", "Controller", null)));
		c.put("tealeaf", customers.create(owner, new DemoCustomers.Sample("Tealeaf Education Trust",
				"Tealeaf Education Trust", "admin@tealeaf.example", "+91 141 400 6006", "08AAATT0000F1Z1",
				"14 Civil Lines", "Jaipur", "Rajasthan", "302006", "IN", "INR", 30, "Farah Siddiqui", "Administrator",
				null)));

		// ---- Issued invoices, oldest first so numbers follow the dates ----
		List<Planned> plan = new ArrayList<>(List.of(
				new Planned("fleet", "bluepeak", 165, "PO-4471", List.of(
						line("Fleet tracking dashboard: design and build", "1", "240000", null, igst18))),
				new Planned("booking1", "kestrel", 150, null, List.of(
						line("Patient booking website, phase 1", "1", "180000", null, gst18))),
				new Planned("audit", "cedar", 140, "CP-2209", List.of(
						line("Product UI audit (hours)", "40", "95", null, export))),
				new Planned("tealeafReview", "tealeaf", 130, null, List.of(
						line("Learning portal accessibility review", "1", "60000", null, igst18))),
				new Planned("menu", "saffron", 120, null, List.of(
						line("Menu and brand refresh", "1", "85000", "10", igst18))),
				new Planned("store1", "monsoon", 110, "MOG-118", List.of(
						line("Online store, sprint 1", "1", "150000", null, igst18))),
				new Planned("retainer1", "bluepeak", 95, "PO-4520", List.of(
						line("Product design retainer, month 1", "1", "120000", null, igst18))),
				new Planned("booking2", "kestrel", 75, null, List.of(
						line("Patient booking website, phase 2", "1", "210000", null, gst18))),
				new Planned("retainer2", "bluepeak", 65, "PO-4520", List.of(
						line("Product design retainer, month 2", "1", "120000", null, igst18))),
				new Planned("prototype", "cedar", 60, "CP-2311", List.of(
						line("Dashboard prototype (two-week sprints)", "2", "3200", null, export))),
				new Planned("campaign", "saffron", 50, null, List.of(
						line("Seasonal campaign creatives", "12", "4500", null, igst18),
						line("Social media templates", "1", "15000", null, igst18))),
				new Planned("store2", "monsoon", 45, "MOG-131", List.of(
						line("Online store, sprint 2", "1", "150000", null, igst18))),
				new Planned("store2dup", "monsoon", 44, "MOG-131", List.of(
						line("Online store, sprint 2", "1", "150000", null, igst18))),
				new Planned("retainer3", "bluepeak", 35, "PO-4520", List.of(
						line("Product design retainer, month 3", "1", "120000", null, igst18))),
				new Planned("hosting", "kestrel", 20, null, List.of(
						line("Hosting and maintenance, quarterly", "1", "36000", null, gst18))),
				new Planned("photos", "saffron", 11, null, List.of(
						line("Festival menu photography", "1", "28000", null, igst18))),
				new Planned("videos", "tealeaf", 10, null, List.of(
						line("Course video editing (videos)", "8", "6500", null, igst18),
						line("Captions and transcripts", "8", "1200", "25", igst18))),
				new Planned("retainer4", "bluepeak", 5, "PO-4520", List.of(
						line("Product design retainer, month 4", "1", "120000", null, igst18)))));
		plan.sort(Comparator.comparingInt(Planned::issuedDaysAgo).reversed());

		Map<String, Integer> terms = Map.of("bluepeak", 30, "saffron", 15, "kestrel", 45, "monsoon", 30, "cedar", 30,
				"tealeaf", 30);
		Map<String, UUID> inv = new HashMap<>();
		Map<String, BigDecimal> owed = new HashMap<>();
		for (Planned p : plan) {
			LocalDate issued = today.minusDays(p.issuedDaysAgo());
			UUID id = invoices.draft(owner, c.get(p.customer()), issued, issued.plusDays(terms.get(p.customer())),
					p.reference(), "Thank you for your business. Bank: Demo Bank, account 000123456789, IFSC DEMO0000001.",
					p.lines());
			owed.put(p.key(), invoices.issue(owner, id));
			inv.put(p.key(), id);
		}

		// ---- Payments, recorded by the finance admin ----
		paid(finance, c.get("bluepeak"), inv, owed, "fleet", today.minusDays(140), "BANK_TRANSFER", "NEFT BLPK7781");
		paid(finance, c.get("kestrel"), inv, owed, "booking1", today.minusDays(112), "BANK_TRANSFER", "NEFT KHC2290");
		paid(finance, c.get("cedar"), inv, owed, "audit", today.minusDays(113), "BANK_TRANSFER", "Wire 55120");
		paid(finance, c.get("saffron"), inv, owed, "menu", today.minusDays(100), "UPI", "UPI 403311");
		payments.record(finance, c.get("monsoon"), new BigDecimal("100000"), today.minusDays(85), "BANK_TRANSFER",
				"IMPS MOG118-A", Map.of(inv.get("store1"), new BigDecimal("100000")));
		paid(finance, c.get("bluepeak"), inv, owed, "retainer1", today.minusDays(61), "BANK_TRANSFER", "NEFT BLPK8012");
		payments.record(finance, c.get("kestrel"), new BigDecimal("150000"), today.minusDays(33), "CHEQUE",
				"Cheque 004417", Map.of(inv.get("booking2"), new BigDecimal("150000")));
		paid(finance, c.get("bluepeak"), inv, owed, "retainer2", today.minusDays(36), "BANK_TRANSFER", "NEFT BLPK8203");
		paid(finance, c.get("kestrel"), inv, owed, "hosting", today.minusDays(4), "UPI", "UPI 552901");
		// An advance with nothing to apply it to yet becomes the customer's credit.
		payments.record(finance, c.get("saffron"), new BigDecimal("20000"), today.minusDays(2), "UPI", "UPI 610045",
				Map.of());

		// ---- Corrections ----
		invoices.credit(owner, inv.get("booking2"), new BigDecimal("20000"),
				"Agreed discount for the delayed content handover.");
		invoices.voidInvoice(owner, inv.get("store2dup"), "Issued twice by mistake. The first copy stands.");

		// ---- Delivery by email (captured, never really sent) ----
		invoices.send(owner, inv.get("campaign"), "finance@saffrontable.example", null);
		invoices.send(owner, inv.get("retainer3"), "accounts@bluepeak.example", null);
		invoices.send(owner, inv.get("retainer4"), "accounts@bluepeak.example",
				"Here is this month's retainer invoice. Thank you!");

		// ---- Drafts still being prepared ----
		invoices.draft(owner, c.get("cedar"), today, today.plusDays(30), "CP-2402", null,
				List.of(line("Data pipeline consulting (hours)", "20", "110", null, export)));
		invoices.draft(sales, c.get("monsoon"), today, today.plusDays(30), "MOG-140", null,
				List.of(line("Online store, sprint 3", "1", "150000", null, igst18),
						line("Product photography for new range", "1", "18000", "5", igst18)));

		// ---- Reminders: the suggested schedule, reviewed before sending ----
		reminders.useSuggestedSchedule(owner);
		reminders.prepare(owner.organizationId());
		return owner;
	}

	private void paid(CurrentMember member, UUID customer, Map<String, UUID> inv, Map<String, BigDecimal> owed,
			String key, LocalDate on, String method, String reference) {
		payments.record(member, customer, owed.get(key), on, method, reference, Map.of(inv.get(key), owed.get(key)));
	}

	private static DemoTaxCodes.Part part(String name, String rate) {
		return new DemoTaxCodes.Part(name, new BigDecimal(rate));
	}

	private static Line line(String description, String quantity, String unitPrice, String discount, UUID taxCode) {
		return new Line(description, new BigDecimal(quantity), new BigDecimal(unitPrice),
				discount == null ? null : new BigDecimal(discount), taxCode);
	}
}

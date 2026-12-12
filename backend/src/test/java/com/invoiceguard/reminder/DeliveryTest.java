package com.invoiceguard.reminder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import com.invoiceguard.IntegrationTest;

import jakarta.servlet.http.Cookie;

class DeliveryTest extends IntegrationTest {

	@Autowired
	ReminderService reminders;

	Cookie owner;
	String customer;

	@BeforeEach
	void setUp() throws Exception {
		owner = register("Acme Studio", "Ada Owner", "ada@example.test");
		customer = newCustomer("accounts@northwind.test");
	}

	String newCustomer(String email) throws Exception {
		String contacts = email == null ? "[]" : "[{\"name\": \"Asha\", \"email\": \"%s\", \"billing\": true}]".formatted(email);
		return json(postAs(owner, "/api/v1/customers", """
				{"displayName": "Northwind Traders", "currency": "INR", "contacts": %s}
				""".formatted(contacts)).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	String invoice(String customerId, LocalDate issued, LocalDate due) throws Exception {
		String id = json(postAs(owner, "/api/v1/invoices", """
				{"customerId": "%s", "issueDate": "%s", "dueDate": "%s",
				 "lines": [{"description": "Work", "quantity": "1", "unitPrice": "1000"}]}
				""".formatted(customerId, issued, due)).andReturn(), "$.id");
		postAs(owner, "/api/v1/invoices/" + id + "/issue", "{}").andExpect(status().isOk());
		return id;
	}

	String overdueInvoice(int daysLate) throws Exception {
		LocalDate due = LocalDate.now().minusDays(daysLate);
		return invoice(customer, due.minusDays(30), due);
	}

	String lastEmailBody(String kind) {
		return jdbc.sql("SELECT body_text FROM email_message WHERE kind = :kind ORDER BY created_at DESC LIMIT 1")
			.param("kind", kind)
			.query(String.class)
			.single();
	}

	static String tokenIn(String body) {
		return body.substring(body.indexOf("#token=") + 7).split("\\s")[0];
	}

	void schedule(boolean autoSend, int... days) throws Exception {
		StringBuilder rules = new StringBuilder();
		for (int d : days) {
			rules.append(rules.isEmpty() ? "" : ",").append("{\"offsetDays\": %d, \"enabled\": true}".formatted(d));
		}
		putAs(owner, "/api/v1/reminder-settings", "{\"autoSend\": %s, \"rules\": [%s]}".formatted(autoSend, rules))
			.andExpect(status().isOk());
	}

	// ---- Sending invoices and customer links ----

	@Test
	void sendingAnInvoiceQueuesAnEmailWithAWorkingLink() throws Exception {
		String id = invoice(customer, LocalDate.now(), LocalDate.now().plusDays(15));
		postAs(owner, "/api/v1/invoices/" + id + "/send", """
				{"to": "accounts@northwind.test", "message": "Thanks for the project!"}
				""")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.deliveries[0].kind").value("invoice"))
			.andExpect(jsonPath("$.deliveries[0].status").value("CAPTURED"))
			.andExpect(jsonPath("$.deliveries[0].to").value("accounts@northwind.test"));

		String body = lastEmailBody("invoice");
		assertThat(body).contains("Thanks for the project!", "INV-00001", "INR 1,000.00", "https://web.example.test/view#token=");

		postAs(null, "/api/v1/portal/invoice", "{\"token\": \"%s\"}".formatted(tokenIn(body)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.number").value("INV-00001"))
			.andExpect(jsonPath("$.balance").value("1000.00"))
			.andExpect(jsonPath("$.actions.edit").value(false))
			.andExpect(jsonPath("$.deliveries.length()").value(0));
		// The first view goes into the history, so the team knows the customer has seen it.
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("invoice.viewed_by_customer"));

		mvcPost("/api/v1/portal/invoice/pdf", tokenIn(body)).andExpect(status().isOk())
			.andExpect(content().contentType(MediaType.APPLICATION_PDF));
	}

	@Test
	void linksStopWorkingWhenRevokedOrExpiredAndMadeUpOnesNeverWork() throws Exception {
		String id = invoice(customer, LocalDate.now(), LocalDate.now().plusDays(15));
		String first = tokenIn(json(postAs(owner, "/api/v1/invoices/" + id + "/portal-links", "{}")
			.andExpect(status().isCreated())
			.andReturn(), "$.url"));
		mvcPost("/api/v1/portal/invoice", first).andExpect(status().isOk());

		postAs(owner, "/api/v1/invoices/" + id + "/portal-links/revoke", "{}").andExpect(jsonPath("$.revoked").value(1));
		mvcPost("/api/v1/portal/invoice", first).andExpect(status().isNotFound());

		String second = tokenIn(json(postAs(owner, "/api/v1/invoices/" + id + "/portal-links", "{}").andReturn(), "$.url"));
		jdbc.sql("UPDATE portal_link SET expires_at = now() - interval '1 minute'").update();
		mvcPost("/api/v1/portal/invoice", second).andExpect(status().isNotFound());

		mvcPost("/api/v1/portal/invoice", "made-up-token-made-up-token-made-up").andExpect(status().isNotFound());
	}

	@Test
	void draftsCanNeitherBeSentNorShared() throws Exception {
		String draft = json(postAs(owner, "/api/v1/invoices", """
				{"customerId": "%s", "issueDate": "%s", "dueDate": "%s", "lines": []}
				""".formatted(customer, LocalDate.now(), LocalDate.now())).andReturn(), "$.id");
		postAs(owner, "/api/v1/invoices/" + draft + "/send", "{\"to\": \"a@b.test\"}").andExpect(status().isConflict());
		postAs(owner, "/api/v1/invoices/" + draft + "/portal-links", "{}").andExpect(status().isConflict());
	}

	@Test
	void onlyRolesThatIssueInvoicesCanSendThem() throws Exception {
		String id = invoice(customer, LocalDate.now(), LocalDate.now().plusDays(15));
		Cookie accountant = addMember(owner, "Ac Count", "ac@example.test", "ACCOUNTANT");
		postAs(accountant, "/api/v1/invoices/" + id + "/send", "{\"to\": \"a@b.test\"}").andExpect(status().isForbidden());
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		postAs(rival, "/api/v1/invoices/" + id + "/send", "{\"to\": \"a@b.test\"}").andExpect(status().isNotFound());
	}

	// ---- Reminder settings ----

	@Test
	void theScheduleIsSavedAndCheckedAndOnlySettingsRolesChangeIt() throws Exception {
		schedule(false, 14, -3, 1);
		getAs(owner, "/api/v1/reminder-settings").andExpect(jsonPath("$.rules[*].offsetDays").value(org.hamcrest.Matchers.contains(-3, 1, 14)))
			.andExpect(jsonPath("$.autoSend").value(false));
		putAs(owner, "/api/v1/reminder-settings", """
				{"autoSend": false, "rules": [{"offsetDays": 7, "enabled": true}, {"offsetDays": 7, "enabled": false}]}
				""").andExpect(status().isBadRequest());
		Cookie specialist = addMember(owner, "Ar Spec", "ar@example.test", "AR_SPECIALIST");
		putAs(specialist, "/api/v1/reminder-settings", "{\"autoSend\": true, \"rules\": []}").andExpect(status().isForbidden());
	}

	// ---- The daily job ----

	@Test
	void theJobCreatesOnlyTheLatestDueReminderAndRunningItAgainChangesNothing() throws Exception {
		schedule(false, -3, 1, 7, 14);
		String id = overdueInvoice(10);

		assertThat(reminders.runDaily()).isEqualTo(1);
		assertThat(reminders.runDaily()).isZero();
		assertThat(jdbc.sql("SELECT offset_days FROM reminder").query(Integer.class).list()).containsExactly(7);

		getAs(owner, "/api/v1/work-queue").andExpect(jsonPath("$.pending.length()").value(1))
			.andExpect(jsonPath("$.pending[0].daysOverdue").value(10))
			.andExpect(jsonPath("$.pending[0].subject").value("Overdue: invoice INV-00001 from Acme Studio"))
			.andExpect(jsonPath("$.overdue[0].invoiceId").value(id));
	}

	@Test
	void aWaitingReminderCanBeSentOrSkipped() throws Exception {
		schedule(false, 1);
		overdueInvoice(3);
		reminders.runDaily();
		String reminder = json(getAs(owner, "/api/v1/work-queue").andReturn(), "$.pending[0].id");

		postAs(owner, "/api/v1/reminders/" + reminder + "/send", "{}").andExpect(status().isNoContent());
		assertThat(lastEmailBody("reminder")).contains("INR 1,000.00", "3 days overdue", "/view#token=");
		postAs(owner, "/api/v1/reminders/" + reminder + "/send", "{}").andExpect(status().isNotFound());
		getAs(owner, "/api/v1/work-queue").andExpect(jsonPath("$.pending.length()").value(0))
			.andExpect(jsonPath("$.overdue[0].lastReminderAt").isNotEmpty());

		// Another customer's reminder is skipped instead.
		jdbc.sql("UPDATE reminder SET status = 'PENDING', scheduled_for = scheduled_for - 1").update();
		postAs(owner, "/api/v1/reminders/" + reminder + "/skip", "{\"note\": \"Called them instead\"}")
			.andExpect(status().isNoContent());
		assertThat(jdbc.sql("SELECT note FROM reminder").query(String.class).single()).isEqualTo("Called them instead");
	}

	@Test
	void withAutoSendRemindersGoOutAtOnceUnlessThereIsNoEmailAddress() throws Exception {
		schedule(true, 1);
		overdueInvoice(2);
		String noEmail = newCustomer(null);
		LocalDate due = LocalDate.now().minusDays(2);
		invoice(noEmail, due.minusDays(30), due);

		reminders.runDaily();
		assertThat(jdbc.sql("SELECT status FROM reminder ORDER BY status").query(String.class).list())
			.containsExactly("SENT", "SKIPPED");
		assertThat(jdbc.sql("SELECT count(*) FROM email_message WHERE kind = 'reminder'").query(Integer.class).single())
			.isEqualTo(1);
	}

	@Test
	void paidInvoicesGetNoRemindersAndWaitingOnesAreCancelled() throws Exception {
		schedule(false, 1);
		String id = overdueInvoice(3);
		reminders.runDaily();
		postAs(owner, "/api/v1/payments", """
				{"customerId": "%s", "amount": "1000", "receivedOn": "%s", "method": "UPI",
				 "idempotencyKey": "%s", "allocations": [{"invoiceId": "%s", "amount": "1000"}]}
				""".formatted(customer, LocalDate.now(), UUID.randomUUID(), id)).andExpect(status().isCreated());

		reminders.runDaily();
		assertThat(jdbc.sql("SELECT status FROM reminder").query(String.class).single()).isEqualTo("CANCELLED");
		getAs(owner, "/api/v1/work-queue").andExpect(jsonPath("$.pending.length()").value(0))
			.andExpect(jsonPath("$.overdue.length()").value(0));
	}

	@Test
	void remindersNeverPredateTheInvoice() throws Exception {
		schedule(false, -3);
		// Issued yesterday and due today: three days before the due date is before it existed.
		invoice(customer, LocalDate.now().minusDays(1), LocalDate.now());
		assertThat(reminders.runDaily()).isZero();
	}

	@Test
	void theWorkQueueRespectsRoles() throws Exception {
		Cookie sales = addMember(owner, "Sam Sales", "sam@example.test", "SALES_MANAGER");
		overdueInvoice(5);
		getAs(sales, "/api/v1/work-queue").andExpect(jsonPath("$.overdue.length()").value(0))
			.andExpect(jsonPath("$.canSend").value(false));
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/work-queue").andExpect(jsonPath("$.overdue.length()").value(0));
	}

	// ---- The signed job endpoint ----

	@Test
	void theJobEndpointOnlyAcceptsAFreshCorrectSignature() throws Exception {
		mvc.perform(post("/api/v1/internal/jobs/daily")).andExpect(status().isUnauthorized());
		long now = Instant.now().getEpochSecond();
		callJob(now, "00ff").andExpect(status().isUnauthorized());
		callJob(now - 3600, signature(now - 3600)).andExpect(status().isUnauthorized());
		callJob(now, signature(now)).andExpect(status().isOk()).andExpect(jsonPath("$.remindersCreated").value(0));
	}

	private org.springframework.test.web.servlet.ResultActions callJob(long timestamp, String signature)
			throws Exception {
		return mvc.perform(post("/api/v1/internal/jobs/daily").header("X-Job-Timestamp", String.valueOf(timestamp))
			.header("X-Job-Signature", signature));
	}

	private static String signature(long timestamp) {
		return HexFormat.of().formatHex(ReminderController.sign("test-job-secret", "daily." + timestamp));
	}

	private org.springframework.test.web.servlet.ResultActions mvcPost(String url, String token) throws Exception {
		return send(post(url), null, "{\"token\": \"%s\"}".formatted(token));
	}
}

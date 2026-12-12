package com.invoiceguard.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.invoiceguard.IntegrationTest;

import jakarta.servlet.http.Cookie;

class PaymentTest extends IntegrationTest {

	Cookie owner;
	String customer;

	@BeforeEach
	void setUp() throws Exception {
		owner = register("Acme Studio", "Ada Owner", "ada@example.test");
		customer = newCustomer(owner, "Northwind Traders", "INR");
	}

	String newCustomer(Cookie session, String name, String currency) throws Exception {
		return json(postAs(session, "/api/v1/customers", """
				{"displayName": "%s", "currency": "%s"}
				""".formatted(name, currency)).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	/** Issues an invoice for {@code amount} (no tax) and returns its ID. */
	String invoice(String customerId, String amount) throws Exception {
		String id = json(postAs(owner, "/api/v1/invoices", """
				{"customerId": "%s", "issueDate": "%s", "dueDate": "%s",
				 "lines": [{"description": "Work", "quantity": "1", "unitPrice": "%s"}]}
				""".formatted(customerId, LocalDate.now(), LocalDate.now().plusDays(30), amount)).andReturn(), "$.id");
		postAs(owner, "/api/v1/invoices/" + id + "/issue", "{}").andExpect(status().isOk());
		return id;
	}

	String pay(Cookie session, String customerId, String amount, String allocations) throws Exception {
		return json(postAs(session, "/api/v1/payments", payment(customerId, amount, allocations, UUID.randomUUID()))
			.andExpect(status().isCreated())
			.andReturn(), "$.id");
	}

	static String payment(String customerId, String amount, String allocations, UUID key) {
		return """
				{"customerId": "%s", "amount": "%s", "receivedOn": "%s", "method": "BANK_TRANSFER",
				 "reference": "UTR123", "idempotencyKey": "%s", "allocations": [%s]}
				""".formatted(customerId, amount, LocalDate.now(), key, allocations);
	}

	static String alloc(String invoiceId, String amount) {
		return "{\"invoiceId\": \"%s\", \"amount\": \"%s\"}".formatted(invoiceId, amount);
	}

	@Test
	void aPartPaymentLeavesTheRestOwedAndAFullOneSettlesIt() throws Exception {
		String inv = invoice(customer, "1000");
		pay(owner, customer, "400", alloc(inv, "400"));
		getAs(owner, "/api/v1/invoices/" + inv).andExpect(jsonPath("$.amountPaid").value("400.00"))
			.andExpect(jsonPath("$.balance").value("600.00"))
			.andExpect(jsonPath("$.displayStatus").value("PARTIALLY_PAID"))
			.andExpect(jsonPath("$.payments[0].amount").value("400.00"))
			.andExpect(jsonPath("$.actions.voidInvoice").value(false));

		pay(owner, customer, "600", alloc(inv, "600"));
		getAs(owner, "/api/v1/invoices/" + inv).andExpect(jsonPath("$.balance").value("0.00"))
			.andExpect(jsonPath("$.displayStatus").value("PAID"))
			.andExpect(jsonPath("$.actions.recordPayment").value(false));
		getAs(owner, "/api/v1/invoices?status=PAID").andExpect(jsonPath("$.totalItems").value(1));
		getAs(owner, "/api/v1/invoices?status=OUTSTANDING").andExpect(jsonPath("$.totalItems").value(0));
	}

	@Test
	void onePaymentCanBeSplitAndWhatIsLeftBecomesCredit() throws Exception {
		String a = invoice(customer, "1000");
		String b = invoice(customer, "500");
		String id = pay(owner, customer, "2000", alloc(a, "1000") + "," + alloc(b, "500"));

		getAs(owner, "/api/v1/payments/" + id).andExpect(jsonPath("$.unallocated").value("500.00"))
			.andExpect(jsonPath("$.allocations.length()").value(2))
			.andExpect(jsonPath("$.canAllocate").value(true));
		getAs(owner, "/api/v1/customers/" + customer).andExpect(jsonPath("$.account.credit").value("500.00"))
			.andExpect(jsonPath("$.account.outstanding").value("0.00"));

		// The credit pays the next invoice.
		String c = invoice(customer, "300");
		postAs(owner, "/api/v1/payments/" + id + "/allocations", "{\"allocations\": [" + alloc(c, "300") + "]}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.unallocated").value("200.00"));
		getAs(owner, "/api/v1/invoices/" + c).andExpect(jsonPath("$.displayStatus").value("PAID"));
		getAs(owner, "/api/v1/payments?withCredit=true").andExpect(jsonPath("$.totalItems").value(1));
	}

	@Test
	void allocationsAreCheckedAgainstWhatIsOwedAndWhatWasPaid() throws Exception {
		String inv = invoice(customer, "1000");
		postAs(owner, "/api/v1/payments", payment(customer, "2000", alloc(inv, "1500"), UUID.randomUUID()))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("allocations"));
		postAs(owner, "/api/v1/payments", payment(customer, "100", alloc(inv, "200"), UUID.randomUUID()))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("over_allocated"));
		postAs(owner, "/api/v1/payments", payment(customer, "10.005", "", UUID.randomUUID()))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("too_many_decimals"));
		// Nothing was recorded by the failed attempts.
		assertThat(jdbc.sql("SELECT count(*) FROM payment").query(Integer.class).single()).isZero();
		getAs(owner, "/api/v1/invoices/" + inv).andExpect(jsonPath("$.balance").value("1000.00"));
	}

	@Test
	void paymentsOnlyGoToTheCustomersOwnInvoicesInTheirCurrency() throws Exception {
		String other = newCustomer(owner, "Contoso", "INR");
		String othersInvoice = invoice(other, "100");
		postAs(owner, "/api/v1/payments", payment(customer, "100", alloc(othersInvoice, "100"), UUID.randomUUID()))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].message").value("That invoice belongs to a different customer."));

		String draft = json(postAs(owner, "/api/v1/invoices", """
				{"customerId": "%s", "issueDate": "%s", "dueDate": "%s", "lines": []}
				""".formatted(customer, LocalDate.now(), LocalDate.now())).andReturn(), "$.id");
		postAs(owner, "/api/v1/payments", payment(customer, "100", alloc(draft, "100"), UUID.randomUUID()))
			.andExpect(status().isBadRequest());
	}

	@Test
	void theSamePaymentSentTwiceIsRecordedOnce() throws Exception {
		String inv = invoice(customer, "1000");
		UUID key = UUID.randomUUID();
		String first = json(postAs(owner, "/api/v1/payments", payment(customer, "400", alloc(inv, "400"), key))
			.andExpect(status().isCreated())
			.andReturn(), "$.id");
		String second = json(postAs(owner, "/api/v1/payments", payment(customer, "400", alloc(inv, "400"), key))
			.andExpect(status().isCreated())
			.andReturn(), "$.id");
		assertThat(second).isEqualTo(first);
		getAs(owner, "/api/v1/invoices/" + inv).andExpect(jsonPath("$.balance").value("600.00"));

		// Reusing the key for a different payment is refused rather than silently ignored.
		postAs(owner, "/api/v1/payments", payment(customer, "999", "", key)).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("idempotency_key_reused"));
	}

	@Test
	void identicalSubmissionsAtTheSameMomentStillRecordOnePayment() throws Exception {
		String inv = invoice(customer, "1000");
		String body = payment(customer, "250", alloc(inv, "250"), UUID.randomUUID());
		List<String> ids = runTogether(6, () -> json(postAs(owner, "/api/v1/payments", body).andReturn(), "$.id"));
		assertThat(ids).allMatch(id -> id.equals(ids.get(0)));
		assertThat(jdbc.sql("SELECT count(*) FROM payment").query(Integer.class).single()).isEqualTo(1);
		getAs(owner, "/api/v1/invoices/" + inv).andExpect(jsonPath("$.balance").value("750.00"));
	}

	@Test
	void competingPaymentsCanNeverPayAnInvoiceTwice() throws Exception {
		String inv = invoice(customer, "1000");
		List<Integer> statuses = runTogether(8, () -> postAs(owner, "/api/v1/payments",
				payment(customer, "1000", alloc(inv, "1000"), UUID.randomUUID()))
			.andReturn()
			.getResponse()
			.getStatus());
		assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
		assertThat(statuses).filteredOn(s -> s == 400).hasSize(7);
		getAs(owner, "/api/v1/invoices/" + inv).andExpect(jsonPath("$.amountPaid").value("1000.00"))
			.andExpect(jsonPath("$.balance").value("0.00"));
	}

	@Test
	void reversingAPaymentMakesItsInvoicesOwedAgain() throws Exception {
		String a = invoice(customer, "1000");
		String b = invoice(customer, "500");
		String id = pay(owner, customer, "1200", alloc(a, "1000") + "," + alloc(b, "200"));

		postAs(owner, "/api/v1/payments/" + id + "/reverse", "{\"reason\": \"\"}").andExpect(status().isBadRequest());
		postAs(owner, "/api/v1/payments/" + id + "/reverse", "{\"reason\": \"Cheque bounced\"}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REVERSED"))
			.andExpect(jsonPath("$.unallocated").value("0.00"))
			.andExpect(jsonPath("$.canReverse").value(false));
		getAs(owner, "/api/v1/invoices/" + a).andExpect(jsonPath("$.balance").value("1000.00"))
			.andExpect(jsonPath("$.payments[0].reversed").value(true));
		getAs(owner, "/api/v1/invoices/" + b).andExpect(jsonPath("$.balance").value("500.00"));
		postAs(owner, "/api/v1/payments/" + id + "/reverse", "{\"reason\": \"Again\"}").andExpect(status().isConflict());
		getAs(owner, "/api/v1/audit-events?targetId=" + id).andExpect(jsonPath("$.items[0].action").value("payment.reversed"));
	}

	@Test
	void creditNotesReduceWhatIsOwedAndAreNumbered() throws Exception {
		String inv = invoice(customer, "1000");
		pay(owner, customer, "300", alloc(inv, "300"));
		postAs(owner, "/api/v1/invoices/" + inv + "/credit-notes", "{\"amount\": \"800\", \"reason\": \"Too much\"}")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("amount"));
		postAs(owner, "/api/v1/invoices/" + inv + "/credit-notes", "{\"amount\": \"200\", \"reason\": \"Late delivery\"}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.amountCredited").value("200.00"))
			.andExpect(jsonPath("$.balance").value("500.00"))
			.andExpect(jsonPath("$.creditNotes[0].number").value("CN-00001"));
		// With no amount, everything still owed is credited.
		postAs(owner, "/api/v1/invoices/" + inv + "/credit-notes", "{\"reason\": \"Settled the dispute\"}")
			.andExpect(jsonPath("$.creditNotes[1].number").value("CN-00002"))
			.andExpect(jsonPath("$.displayStatus").value("PAID"));
	}

	@Test
	void writingOffAfterAPartPaymentWritesOffOnlyTheRest() throws Exception {
		String inv = invoice(customer, "1000");
		pay(owner, customer, "250", alloc(inv, "250"));
		postAs(owner, "/api/v1/invoices/" + inv + "/void", "{\"reason\": \"x\"}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("has_settlements"));
		postAs(owner, "/api/v1/invoices/" + inv + "/write-off", "{\"reason\": \"Customer closed\"}")
			.andExpect(jsonPath("$.writtenOffAmount").value("750.00"));
	}

	@Test
	void theDatabaseRefusesToOversettleOrRewriteHistory() throws Exception {
		String inv = invoice(customer, "1000");
		String id = pay(owner, customer, "400", alloc(inv, "400"));
		assertThatThrownBy(() -> jdbc.sql("UPDATE invoice SET amount_paid = 2000 WHERE id = '" + inv + "'").update())
			.hasMessageContaining("invoice_not_oversettled");
		assertThatThrownBy(() -> jdbc.sql("DELETE FROM payment_allocation WHERE payment_id = '" + id + "'").update())
			.hasMessageContaining("cannot be changed or deleted");
	}

	@Test
	void rolesDecideWhoRecordsAndWhoReverses() throws Exception {
		String inv = invoice(customer, "1000");
		Cookie specialist = addMember(owner, "Ar Spec", "ar@example.test", "AR_SPECIALIST");
		Cookie accountant = addMember(owner, "Ac Count", "ac@example.test", "ACCOUNTANT");

		String id = pay(specialist, customer, "100", alloc(inv, "100"));
		postAs(specialist, "/api/v1/payments/" + id + "/reverse", "{\"reason\": \"x\"}").andExpect(status().isForbidden());
		postAs(specialist, "/api/v1/invoices/" + inv + "/credit-notes", "{\"reason\": \"x\"}")
			.andExpect(status().isForbidden());
		postAs(accountant, "/api/v1/payments", payment(customer, "100", "", UUID.randomUUID()))
			.andExpect(status().isForbidden());
		getAs(accountant, "/api/v1/payments/" + id).andExpect(status().isOk())
			.andExpect(jsonPath("$.canReverse").value(false));
	}

	@Test
	void anotherOrganisationsPaymentsAreOutOfReach() throws Exception {
		String inv = invoice(customer, "1000");
		String id = pay(owner, customer, "100", alloc(inv, "100"));
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/payments").andExpect(jsonPath("$.totalItems").value(0));
		getAs(rival, "/api/v1/payments/" + id).andExpect(status().isNotFound());
		postAs(rival, "/api/v1/payments/" + id + "/reverse", "{\"reason\": \"x\"}").andExpect(status().isNotFound());
		postAs(rival, "/api/v1/payments", payment(customer, "100", "", UUID.randomUUID()))
			.andExpect(status().isBadRequest());
		String rivalCustomer = newCustomer(rival, "Rival's client", "INR");
		postAs(rival, "/api/v1/payments", payment(rivalCustomer, "100", alloc(inv, "100"), UUID.randomUUID()))
			.andExpect(status().isNotFound());
	}

	private <T> List<T> runTogether(int count, Callable<T> task) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(count);
		try {
			List<Future<T>> futures = new ArrayList<>();
			for (int i = 0; i < count; i++) {
				futures.add(pool.submit(task));
			}
			List<T> results = new ArrayList<>();
			for (Future<T> f : futures) {
				results.add(f.get());
			}
			return results;
		}
		finally {
			pool.shutdown();
		}
	}
}

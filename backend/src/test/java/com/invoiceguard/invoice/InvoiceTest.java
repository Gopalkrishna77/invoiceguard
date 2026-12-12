package com.invoiceguard.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.invoiceguard.IntegrationTest;

import jakarta.servlet.http.Cookie;

class InvoiceTest extends IntegrationTest {

	Cookie owner;
	String gst;
	String customer;

	@BeforeEach
	void setUp() throws Exception {
		owner = register("Acme Studio", "Ada Owner", "ada@example.test");
		gst = json(postAs(owner, "/api/v1/tax-codes", """
				{"name": "GST 18%", "components": [{"name": "CGST", "rate": "9"}, {"name": "SGST", "rate": "9"}]}
				""").andReturn(), "$.id");
		customer = newCustomer(owner, "Northwind Traders");
	}

	String newCustomer(Cookie session, String name) throws Exception {
		return json(postAs(session, "/api/v1/customers", """
				{"displayName": "%s", "currency": "INR", "city": "Pune", "countryCode": "IN",
				 "contacts": [{"name": "Asha", "email": "accounts@northwind.test", "billing": true}]}
				""".formatted(name)).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	/** The plan's worked example: 3 × 333.33, 10% off, GST 18% → 1,061.99. */
	String draft(String customerId, LocalDate issue, LocalDate due) {
		return """
				{"customerId": "%s", "issueDate": "%s", "dueDate": "%s", "reference": "PO-77",
				 "lines": [{"description": "Design work", "quantity": "3", "unitPrice": "333.33",
				            "discountPercent": "10", "taxCodeId": "%s"}]}
				""".formatted(customerId, issue, due, gst);
	}

	String draft() {
		return draft(customer, LocalDate.now(), LocalDate.now().plusDays(30));
	}

	String createDraft(Cookie session, String body) throws Exception {
		return json(postAs(session, "/api/v1/invoices", body).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	String issue(Cookie session, String id) throws Exception {
		return json(postAs(session, "/api/v1/invoices/" + id + "/issue", "{}").andExpect(status().isOk()).andReturn(),
				"$.number");
	}

	@Test
	void aDraftIsCalculatedOnTheServer() throws Exception {
		postAs(owner, "/api/v1/invoices", draft()).andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("DRAFT"))
			.andExpect(jsonPath("$.number").doesNotExist())
			.andExpect(jsonPath("$.currency").value("INR"))
			.andExpect(jsonPath("$.lines[0].gross").value("999.99"))
			.andExpect(jsonPath("$.lines[0].discount").value("100.00"))
			.andExpect(jsonPath("$.lines[0].taxes[0].amount").value("81.00"))
			.andExpect(jsonPath("$.lines[0].taxCodeName").value("GST 18%"))
			.andExpect(jsonPath("$.taxSummary.length()").value(2))
			.andExpect(jsonPath("$.taxTotal").value("162.00"))
			.andExpect(jsonPath("$.total").value("1061.99"))
			.andExpect(jsonPath("$.buyer.email").value("accounts@northwind.test"))
			.andExpect(jsonPath("$.actions.issue").value(true));
	}

	@Test
	void thePreviewCalculatesWithoutSaving() throws Exception {
		postAs(owner, "/api/v1/invoices/preview", """
				{"customerId": "%s", "lines": [{"quantity": "3", "unitPrice": "333.33", "discountPercent": "10",
				  "taxCodeId": "%s"}]}
				""".formatted(customer, gst)).andExpect(status().isOk()).andExpect(jsonPath("$.total").value("1061.99"));
		assertThat(jdbc.sql("SELECT count(*) FROM invoice").query(Integer.class).single()).isZero();
	}

	@Test
	void draftsAreCheckedFieldByField() throws Exception {
		postAs(owner, "/api/v1/invoices", draft(customer, LocalDate.now(), LocalDate.now().minusDays(1)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("dueDate"));
		postAs(owner, "/api/v1/invoices", draft().replace("\"3\"", "\"0\"").replace("Design work", ""))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[?(@.field == 'lines[0].quantity')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'lines[0].description')]").exists());

		// A tax code from another organisation is refused as unknown.
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		String rivalTax = json(postAs(rival, "/api/v1/tax-codes", """
				{"name": "Rival tax", "components": [{"name": "X", "rate": "5"}]}
				""").andReturn(), "$.id");
		postAs(owner, "/api/v1/invoices", draft().replace(gst, rivalTax)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("lines[0].taxCodeId"));
	}

	@Test
	void savingAStaleCopyOfADraftIsRefused() throws Exception {
		String id = createDraft(owner, draft());
		String withVersion = draft().replace("\"lines\"", "\"version\": 0, \"lines\"");
		putAs(owner, "/api/v1/invoices/" + id, withVersion).andExpect(status().isOk())
			.andExpect(jsonPath("$.version").value(1));
		putAs(owner, "/api/v1/invoices/" + id, withVersion).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("edited_elsewhere"));
	}

	@Test
	void issuingNumbersInvoicesInOrderAndFreezesTheDetails() throws Exception {
		String first = createDraft(owner, draft());
		String second = createDraft(owner, draft());
		assertThat(issue(owner, first)).isEqualTo("INV-00001");
		assertThat(issue(owner, second)).isEqualTo("INV-00002");

		// Later changes to the customer and the organisation don't alter what was issued.
		jdbc.sql("UPDATE customer SET display_name = 'Renamed Ltd'").update();
		jdbc.sql("UPDATE organization SET name = 'New Name'").update();
		getAs(owner, "/api/v1/invoices/" + first).andExpect(jsonPath("$.buyer.name").value("Northwind Traders"))
			.andExpect(jsonPath("$.seller.name").value("Acme Studio"))
			.andExpect(jsonPath("$.status").value("ISSUED"))
			.andExpect(jsonPath("$.displayStatus").value("ISSUED"))
			.andExpect(jsonPath("$.actions.edit").value(false));

		putAs(owner, "/api/v1/invoices/" + first, draft()).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("not_draft"));
		deleteAs(owner, "/api/v1/invoices/" + first).andExpect(status().isConflict());
		postAs(owner, "/api/v1/invoices/" + first + "/issue", "{}").andExpect(status().isConflict());
	}

	@Test
	void theDatabaseItselfRefusesToAlterIssuedInvoices() throws Exception {
		String id = createDraft(owner, draft());
		issue(owner, id);
		String where = " WHERE id = '" + id + "'";
		assertThatThrownBy(() -> jdbc.sql("UPDATE invoice SET total = 1" + where).update())
			.hasMessageContaining("issued invoices cannot be edited");
		assertThatThrownBy(() -> jdbc.sql("UPDATE invoice SET status = 'DRAFT', number = NULL" + where).update())
			.hasMessageContaining("cannot");
		assertThatThrownBy(() -> jdbc.sql("DELETE FROM invoice" + where).update())
			.hasMessageContaining("issued invoices cannot be deleted");
		assertThatThrownBy(() -> jdbc.sql("UPDATE invoice_line SET unit_price = 1 WHERE invoice_id = '" + id + "'")
			.update()).hasMessageContaining("lines of issued invoices cannot be changed");
	}

	@Test
	void invoicesIssuedAtTheSameMomentGetDistinctNumbersWithNoGaps() throws Exception {
		int count = 20;
		List<String> ids = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			ids.add(createDraft(owner, draft()));
		}
		Set<String> numbers = ConcurrentHashMap.newKeySet();
		ExecutorService pool = Executors.newFixedThreadPool(8);
		try {
			List<Future<?>> results = new ArrayList<>();
			for (String id : ids) {
				results.add(pool.submit(() -> {
					numbers.add(issue(owner, id));
					return null;
				}));
			}
			for (Future<?> f : results) {
				f.get();
			}
		}
		finally {
			pool.shutdown();
		}
		List<String> expected = new ArrayList<>();
		for (int i = 1; i <= count; i++) {
			expected.add("INV-%05d".formatted(i));
		}
		assertThat(numbers).containsExactlyInAnyOrderElementsOf(expected);
	}

	@Test
	void aFailedIssueDoesNotUseUpANumber() throws Exception {
		String good = createDraft(owner, draft());
		String bad = createDraft(owner, draft());
		postAs(owner, "/api/v1/tax-codes/" + gst + "/archive", "{}");
		postAs(owner, "/api/v1/invoices/" + bad + "/issue", "{}").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("lines[0].taxCodeId"));
		postAs(owner, "/api/v1/tax-codes/" + gst + "/restore", "{}");
		assertThat(issue(owner, good)).isEqualTo("INV-00001");
	}

	@Test
	void theOrganisationChoosesTheNumberPrefix() throws Exception {
		putAs(owner, "/api/v1/organization", """
				{"name": "Acme Studio", "defaultCurrency": "INR", "timeZone": "Asia/Kolkata", "paymentTermsDays": 30,
				 "invoicePrefix": "AS/26-"}
				""").andExpect(status().isOk());
		assertThat(issue(owner, createDraft(owner, draft()))).isEqualTo("AS/26-00001");
	}

	@Test
	void voidingAndWritingOffNeedAReasonAndAreFinal() throws Exception {
		String a = createDraft(owner, draft());
		String b = createDraft(owner, draft());
		issue(owner, a);
		issue(owner, b);

		postAs(owner, "/api/v1/invoices/" + a + "/void", "{\"reason\": \" \"}").andExpect(status().isBadRequest());
		postAs(owner, "/api/v1/invoices/" + a + "/void", "{\"reason\": \"Sent to the wrong customer\"}")
			.andExpect(jsonPath("$.status").value("VOID"))
			.andExpect(jsonPath("$.balance").value("0.00"))
			.andExpect(jsonPath("$.voidReason").value("Sent to the wrong customer"));
		postAs(owner, "/api/v1/invoices/" + a + "/write-off", "{\"reason\": \"x\"}").andExpect(status().isConflict());

		postAs(owner, "/api/v1/invoices/" + b + "/write-off", "{\"reason\": \"Customer went out of business\"}")
			.andExpect(jsonPath("$.status").value("WRITTEN_OFF"))
			.andExpect(jsonPath("$.writtenOffAmount").value("1061.99"));
		getAs(owner, "/api/v1/audit-events?targetId=" + b).andExpect(jsonPath("$.items[0].action").value("invoice.written_off"))
			.andExpect(jsonPath("$.items[1].action").value("invoice.issued"))
			.andExpect(jsonPath("$.items[2].action").value("invoice.drafted"));
	}

	@Test
	void overdueIsWorkedOutFromTheDueDate() throws Exception {
		String late = createDraft(owner, draft(customer, LocalDate.now().minusDays(40), LocalDate.now().minusDays(10)));
		String onTime = createDraft(owner, draft());
		issue(owner, late);
		issue(owner, onTime);
		getAs(owner, "/api/v1/invoices/" + late).andExpect(jsonPath("$.displayStatus").value("OVERDUE"));
		getAs(owner, "/api/v1/invoices?status=OVERDUE").andExpect(jsonPath("$.totalItems").value(1));
		getAs(owner, "/api/v1/invoices?status=OUTSTANDING").andExpect(jsonPath("$.totalItems").value(2));
		getAs(owner, "/api/v1/invoices?status=DRAFT").andExpect(jsonPath("$.totalItems").value(0));
		mvc.perform(get("/api/v1/invoices").param("q", "inv-00002").cookie(owner))
			.andExpect(jsonPath("$.items[0].number").value("INV-00002"));
		mvc.perform(get("/api/v1/invoices").param("q", "northwind").cookie(owner))
			.andExpect(jsonPath("$.totalItems").value(2));
	}

	@Test
	void rolesDecideWhoDraftsIssuesAndVoids() throws Exception {
		Cookie specialist = addMember(owner, "Ar Spec", "ar@example.test", "AR_SPECIALIST");
		Cookie accountant = addMember(owner, "Ac Count", "ac@example.test", "ACCOUNTANT");
		Cookie sales = addMember(owner, "Sam Sales", "sam@example.test", "SALES_MANAGER");

		String byOwner = createDraft(owner, draft());
		issue(specialist, byOwner);
		postAs(specialist, "/api/v1/invoices/" + byOwner + "/void", "{\"reason\": \"x\"}").andExpect(status().isForbidden());
		postAs(accountant, "/api/v1/invoices", draft()).andExpect(status().isForbidden());
		getAs(accountant, "/api/v1/invoices/" + byOwner).andExpect(status().isOk());

		// Sales managers draft for their own customers only, see only those invoices, and can't issue.
		postAs(sales, "/api/v1/invoices", draft()).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("customerId"));
		getAs(sales, "/api/v1/invoices/" + byOwner).andExpect(status().isNotFound());
		String own = newCustomer(sales, "Sam's Client");
		String salesDraft = createDraft(sales, draft(own, LocalDate.now(), LocalDate.now()));
		getAs(sales, "/api/v1/invoices").andExpect(jsonPath("$.totalItems").value(1));
		postAs(sales, "/api/v1/invoices/" + salesDraft + "/issue", "{}").andExpect(status().isForbidden());
	}

	@Test
	void anotherOrganisationsInvoicesAreOutOfReach() throws Exception {
		String id = createDraft(owner, draft());
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/invoices").andExpect(jsonPath("$.totalItems").value(0));
		getAs(rival, "/api/v1/invoices/" + id).andExpect(status().isNotFound());
		getAs(rival, "/api/v1/invoices/" + id + "/pdf").andExpect(status().isNotFound());
		postAs(rival, "/api/v1/invoices/" + id + "/issue", "{}").andExpect(status().isNotFound());
		deleteAs(rival, "/api/v1/invoices/" + id).andExpect(status().isNotFound());
		// Nor can a rival bill our customer.
		postAs(rival, "/api/v1/invoices", draft()).andExpect(status().isBadRequest());
	}

	@Test
	void draftsCanBeDeletedAndTheDeletionIsAudited() throws Exception {
		String id = createDraft(owner, draft());
		deleteAs(owner, "/api/v1/invoices/" + id).andExpect(status().isNoContent());
		getAs(owner, "/api/v1/invoices/" + id).andExpect(status().isNotFound());
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("invoice.draft_deleted"));
	}

	@Test
	void thePdfShowsTheInvoiceAndEscapesWhatPeopleTyped() throws Exception {
		String sneaky = newCustomer(owner, "<b>Bold</b> & Co ₹");
		String id = createDraft(owner, draft(sneaky, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)));
		issue(owner, id);

		byte[] pdf = mvc.perform(get("/api/v1/invoices/" + id + "/pdf").cookie(owner))
			.andExpect(status().isOk())
			.andExpect(content().contentType(MediaType.APPLICATION_PDF))
			.andReturn()
			.getResponse()
			.getContentAsByteArray();
		try (var document = Loader.loadPDF(pdf)) {
			String text = new PDFTextStripper().getText(document);
			assertThat(text).contains("INV-00001", "Acme Studio", "<b>Bold</b> & Co ₹", "1,061.99", "Design work",
					"1 Dec 2026", "31 Dec 2026", "CGST 9% on 899.99");
		}

		// A draft's PDF says plainly that it is not an invoice yet.
		String draftId = createDraft(owner, draft());
		byte[] draftPdf = mvc.perform(get("/api/v1/invoices/" + draftId + "/pdf").cookie(owner))
			.andReturn()
			.getResponse()
			.getContentAsByteArray();
		try (var document = Loader.loadPDF(draftPdf)) {
			assertThat(new PDFTextStripper().getText(document)).contains("DRAFT");
		}
	}
}

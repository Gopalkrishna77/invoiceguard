package com.invoiceguard.customer;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.invoiceguard.IntegrationTest;

import jakarta.servlet.http.Cookie;

class CustomerTest extends IntegrationTest {

	Cookie owner;

	@BeforeEach
	void createOrganisation() throws Exception {
		owner = register("Acme", "Ada Owner", "ada@example.test");
	}

	static String customer(String name, String email) {
		return """
				{"displayName": "%s", "email": "%s", "currency": "INR", "city": "Pune", "countryCode": "IN",
				 "contacts": [{"name": "Priya Shah", "email": "accounts@%s", "billing": true},
				              {"name": "Rahul Rao", "jobTitle": "Director"}]}
				""".formatted(name, email, email.substring(email.indexOf('@') + 1));
	}

	private String create(Cookie session, String name, String email) throws Exception {
		return json(postAs(session, "/api/v1/customers", customer(name, email)).andExpect(status().isCreated())
			.andReturn(), "$.id");
	}

	@Test
	void aCustomerIsSavedWithContactsAndDefaults() throws Exception {
		String id = create(owner, "Northwind Traders", "hello@northwind.test");
		getAs(owner, "/api/v1/customers/" + id).andExpect(status().isOk())
			.andExpect(jsonPath("$.displayName").value("Northwind Traders"))
			.andExpect(jsonPath("$.paymentTermsDays").doesNotExist())
			.andExpect(jsonPath("$.effectivePaymentTermsDays").value(30))
			.andExpect(jsonPath("$.contacts.length()").value(2))
			.andExpect(jsonPath("$.contacts[0].billing").value(true))
			.andExpect(jsonPath("$.editable").value(true));
		// The list shows the billing contact's address, since that is where invoices go.
		getAs(owner, "/api/v1/customers").andExpect(jsonPath("$.items[0].email").value("accounts@northwind.test"));
	}

	@Test
	void searchMatchesNameOrEmailAndTreatsWildcardsLiterally() throws Exception {
		create(owner, "Northwind Traders", "hello@northwind.test");
		create(owner, "Contoso 50% Off", "sales@contoso.test");
		create(owner, "Fabrikam", "team@fabrikam.test");

		getAs(owner, "/api/v1/customers?q=NORTH").andExpect(jsonPath("$.totalItems").value(1));
		getAs(owner, "/api/v1/customers?q=fabrikam.test").andExpect(jsonPath("$.totalItems").value(1));
		mvc.perform(get("/api/v1/customers").param("q", "50%").cookie(owner))
			.andExpect(jsonPath("$.items[*].displayName", contains("Contoso 50% Off")));
		mvc.perform(get("/api/v1/customers").param("q", "_").cookie(owner)).andExpect(jsonPath("$.totalItems").value(0));
		getAs(owner, "/api/v1/customers").andExpect(jsonPath("$.items[*].displayName",
				contains("Contoso 50% Off", "Fabrikam", "Northwind Traders")));
	}

	@Test
	void editsAreSavedAndOnlyChangedFieldsAreAudited() throws Exception {
		String id = create(owner, "Northwind Traders", "hello@northwind.test");
		putAs(owner, "/api/v1/customers/" + id, customer("Northwind Traders", "hello@northwind.test")
			.replace("\"city\": \"Pune\"", "\"city\": \"Mumbai\", \"paymentTermsDays\": 45")).andExpect(status().isOk())
			.andExpect(jsonPath("$.city").value("Mumbai"))
			.andExpect(jsonPath("$.effectivePaymentTermsDays").value(45));
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("customer.updated"))
			.andExpect(jsonPath("$.items[0].details.fields", contains("city", "paymentTermsDays")));
	}

	@Test
	void archivedCustomersMoveToTheirOwnList() throws Exception {
		String id = create(owner, "Northwind Traders", "hello@northwind.test");
		postAs(owner, "/api/v1/customers/" + id + "/archive", "{}").andExpect(jsonPath("$.archived").value(true));
		getAs(owner, "/api/v1/customers").andExpect(jsonPath("$.totalItems").value(0));
		getAs(owner, "/api/v1/customers?archived=true").andExpect(jsonPath("$.totalItems").value(1));
		postAs(owner, "/api/v1/customers/" + id + "/restore", "{}").andExpect(jsonPath("$.archived").value(false));
	}

	@Test
	void invalidDetailsAreExplainedFieldByField() throws Exception {
		postAs(owner, "/api/v1/customers", """
				{"displayName": " ", "email": "nope", "currency": "XYZ", "countryCode": "ZZ", "paymentTermsDays": -1,
				 "contacts": [{"name": "", "email": "bad"}]}
				""")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[?(@.field == 'displayName')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'email')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'currency')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'countryCode')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'paymentTermsDays')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'contacts[0].name')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'contacts[0].email')]").exists());
		postAs(owner, "/api/v1/customers", """
				{"displayName": "Two billers", "currency": "INR",
				 "contacts": [{"name": "A", "billing": true}, {"name": "B", "billing": true}]}
				""").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("contacts"));
	}

	@Test
	void salesManagersSeeAndEditOnlyTheirOwnCustomers() throws Exception {
		String ownersCustomer = create(owner, "Northwind Traders", "hello@northwind.test");
		Cookie sales = addMember(owner, "Sam Sales", "sam@example.test", "SALES_MANAGER");
		String samId = membershipIdOf("sam@example.test");

		// What they create is assigned to them, even if they name someone else.
		String own = json(postAs(sales, "/api/v1/customers", customer("Sam's Client", "a@sams.test")
			.replace("\"currency\"", "\"accountManagerId\": \"" + membershipIdOf("ada@example.test") + "\", \"currency\""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.accountManager.id").value(samId))
			.andReturn(), "$.id");

		getAs(sales, "/api/v1/customers").andExpect(jsonPath("$.items[*].displayName", contains("Sam's Client")));
		getAs(sales, "/api/v1/customers/" + ownersCustomer).andExpect(status().isNotFound());
		putAs(sales, "/api/v1/customers/" + ownersCustomer, customer("Mine now", "x@x.test"))
			.andExpect(status().isNotFound());
		putAs(sales, "/api/v1/customers/" + own, customer("Sam's Client Ltd", "a@sams.test")).andExpect(status().isOk())
			.andExpect(jsonPath("$.accountManager.name").value("Sam Sales"));

		// Once the owner assigns a customer to them, it appears.
		putAs(owner, "/api/v1/customers/" + ownersCustomer, customer("Northwind Traders", "hello@northwind.test")
			.replace("\"currency\"", "\"accountManagerId\": \"" + samId + "\", \"currency\"")).andExpect(status().isOk());
		getAs(sales, "/api/v1/customers").andExpect(jsonPath("$.totalItems").value(2));
	}

	@Test
	void accountantsCanReadButNotChange() throws Exception {
		String id = create(owner, "Northwind Traders", "hello@northwind.test");
		Cookie accountant = addMember(owner, "Ac Count", "ac@example.test", "ACCOUNTANT");
		getAs(accountant, "/api/v1/customers/" + id).andExpect(status().isOk())
			.andExpect(jsonPath("$.editable").value(false));
		postAs(accountant, "/api/v1/customers", customer("New", "n@n.test")).andExpect(status().isForbidden());
		putAs(accountant, "/api/v1/customers/" + id, customer("Changed", "c@c.test")).andExpect(status().isForbidden());
		postAs(accountant, "/api/v1/customers/" + id + "/archive", "{}").andExpect(status().isForbidden());
	}

	@Test
	void theAccountManagerMustBeOnTheSameTeam() throws Exception {
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		String rexMembership = membershipIdOf("rex@example.test");
		postAs(owner, "/api/v1/customers", customer("Northwind", "h@n.test")
			.replace("\"currency\"", "\"accountManagerId\": \"" + rexMembership + "\", \"currency\""))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("accountManagerId"));
		getAs(rival, "/api/v1/customers").andExpect(status().isOk());
	}

	@Test
	void anotherOrganisationsCustomersAreOutOfReach() throws Exception {
		String id = create(owner, "Northwind Traders", "hello@northwind.test");
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/customers").andExpect(jsonPath("$.totalItems").value(0));
		getAs(rival, "/api/v1/customers?q=north").andExpect(jsonPath("$.totalItems").value(0));
		getAs(rival, "/api/v1/customers/" + id).andExpect(status().isNotFound());
		putAs(rival, "/api/v1/customers/" + id, customer("Stolen", "s@s.test")).andExpect(status().isNotFound());
		postAs(rival, "/api/v1/customers/" + id + "/archive", "{}").andExpect(status().isNotFound());
	}
}

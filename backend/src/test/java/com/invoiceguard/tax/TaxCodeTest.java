package com.invoiceguard.tax;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.invoiceguard.IntegrationTest;

import jakarta.servlet.http.Cookie;

class TaxCodeTest extends IntegrationTest {

	static final String GST_18 = """
			{"name": "GST 18%", "description": "Intra-state supply",
			 "components": [{"name": "CGST", "rate": "9"}, {"name": "SGST", "rate": 9}]}
			""";

	Cookie owner;

	@BeforeEach
	void createOrganisation() throws Exception {
		owner = register("Acme", "Ada Owner", "ada@example.test");
	}

	@Test
	void aTaxCodeAddsUpItsParts() throws Exception {
		postAs(owner, "/api/v1/tax-codes", GST_18).andExpect(status().isCreated())
			.andExpect(jsonPath("$.name").value("GST 18%"))
			.andExpect(jsonPath("$.components[0].name").value("CGST"))
			.andExpect(jsonPath("$.components[0].rate").value("9.0000"))
			.andExpect(jsonPath("$.totalRate").value("18.0000"));
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("tax_code.created"));
	}

	@Test
	void namesMustBeUniqueIgnoringCase() throws Exception {
		postAs(owner, "/api/v1/tax-codes", GST_18).andExpect(status().isCreated());
		postAs(owner, "/api/v1/tax-codes", GST_18.replace("GST 18%", "gst 18%")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.errors[0].field").value("name"));
	}

	@Test
	void ratesAndPartsAreValidated() throws Exception {
		postAs(owner, "/api/v1/tax-codes", """
				{"name": "Bad", "components": []}
				""").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("components"));
		postAs(owner, "/api/v1/tax-codes", """
				{"name": "Bad", "components": [{"name": "X", "rate": "100.5"}, {"name": "Y", "rate": "1.00001"}]}
				""")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[?(@.field == 'components[0].rate')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'components[1].rate')]").exists());
	}

	@Test
	void editingReplacesTheParts() throws Exception {
		String id = json(postAs(owner, "/api/v1/tax-codes", GST_18).andReturn(), "$.id");
		putAs(owner, "/api/v1/tax-codes/" + id, """
				{"name": "IGST 18%", "components": [{"name": "IGST", "rate": "18"}]}
				""")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.components.length()").value(1))
			.andExpect(jsonPath("$.totalRate").value("18.0000"));
		// Renaming to its own current name is not a clash.
		putAs(owner, "/api/v1/tax-codes/" + id, """
				{"name": "IGST 18%", "components": [{"name": "IGST", "rate": "18"}]}
				""").andExpect(status().isOk());
	}

	@Test
	void archivedCodesAreHiddenUnlessAskedFor() throws Exception {
		String id = json(postAs(owner, "/api/v1/tax-codes", GST_18).andReturn(), "$.id");
		postAs(owner, "/api/v1/tax-codes/" + id + "/archive", "{}").andExpect(jsonPath("$.archived").value(true));
		getAs(owner, "/api/v1/tax-codes").andExpect(jsonPath("$.length()").value(0));
		getAs(owner, "/api/v1/tax-codes?includeArchived=true").andExpect(jsonPath("$.length()").value(1));
		postAs(owner, "/api/v1/tax-codes/" + id + "/restore", "{}").andExpect(jsonPath("$.archived").value(false));
	}

	@Test
	void everyoneCanReadButOnlySettingsRolesChange() throws Exception {
		String id = json(postAs(owner, "/api/v1/tax-codes", GST_18).andReturn(), "$.id");
		Cookie specialist = addMember(owner, "Ar Spec", "ar@example.test", "AR_SPECIALIST");
		getAs(specialist, "/api/v1/tax-codes").andExpect(jsonPath("$.length()").value(1));
		postAs(specialist, "/api/v1/tax-codes", GST_18.replace("GST 18%", "Other")).andExpect(status().isForbidden());
		putAs(specialist, "/api/v1/tax-codes/" + id, GST_18).andExpect(status().isForbidden());
	}

	@Test
	void anotherOrganisationsCodesAreOutOfReach() throws Exception {
		String id = json(postAs(owner, "/api/v1/tax-codes", GST_18).andReturn(), "$.id");
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/tax-codes").andExpect(jsonPath("$.length()").value(0));
		putAs(rival, "/api/v1/tax-codes/" + id, GST_18).andExpect(status().isNotFound());
		postAs(rival, "/api/v1/tax-codes/" + id + "/archive", "{}").andExpect(status().isNotFound());
		// The same name is fine in a different organisation.
		postAs(rival, "/api/v1/tax-codes", GST_18).andExpect(status().isCreated());
	}
}

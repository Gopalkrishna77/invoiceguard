package com.invoiceguard.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import com.invoiceguard.IntegrationTest;

import jakarta.servlet.http.Cookie;

class DemoTest extends IntegrationTest {

	@Autowired
	DemoSandboxes sandboxes;

	@Autowired
	DemoController controller;

	@Autowired
	TransactionTemplate transactions;

	@BeforeEach
	void resetLimits() {
		controller.resetLimits();
	}

	Cookie startDemo() throws Exception {
		return sessionCookie(send(post("/api/v1/demo/start"), null, "{}").andExpect(status().isNoContent()).andReturn());
	}

	UUID organizationOf(Cookie session) throws Exception {
		return UUID.fromString(json(getAs(session, "/api/v1/auth/me").andReturn(), "$.organization.id"));
	}

	@Test
	void aVisitorGetsAFullSandboxOfTheirOwn() throws Exception {
		Cookie visitor = startDemo();

		getAs(visitor, "/api/v1/auth/me").andExpect(status().isOk())
			.andExpect(jsonPath("$.user.fullName").value("Demo Visitor"))
			.andExpect(jsonPath("$.role").value("OWNER"))
			.andExpect(jsonPath("$.organization.name").value("Lotus Lane Studio"))
			.andExpect(jsonPath("$.organization.demoExpiresAt").isNotEmpty());
		getAs(visitor, "/api/v1/invoices?size=50").andExpect(status().isOk())
			.andExpect(jsonPath("$.totalItems").value(20));
		getAs(visitor, "/api/v1/customers").andExpect(jsonPath("$.totalItems").value(6));
		getAs(visitor, "/api/v1/members").andExpect(jsonPath("$.items.length()").value(4));
		getAs(visitor, "/api/v1/reports/summary").andExpect(status().isOk())
			.andExpect(jsonPath("$.currencies.length()").value(2));
		getAs(visitor, "/api/v1/work-queue").andExpect(status().isOk())
			.andExpect(jsonPath("$.pending.length()").value(org.hamcrest.Matchers.greaterThan(0)));
		getAs(visitor, "/api/v1/emails").andExpect(status().isOk())
			.andExpect(jsonPath("$.length()").value(3))
			.andExpect(jsonPath("$[0].status").value("CAPTURED"));
		getAs(visitor, "/api/v1/audit-events").andExpect(status().isOk());

		// A second visitor sees only their own sandbox.
		Cookie other = startDemo();
		assertThat(organizationOf(other)).isNotEqualTo(organizationOf(visitor));
	}

	@Test
	void demoPeopleCannotSignInWithAPassword() throws Exception {
		Cookie visitor = startDemo();
		String email = json(getAs(visitor, "/api/v1/auth/me").andReturn(), "$.user.email");
		assertThat(email).endsWith("@demo.invoiceguard.invalid");
		send(post("/api/v1/auth/login"), null, """
				{"email": "%s", "password": "%s"}
				""".formatted(email, PASSWORD)).andExpect(status().isUnauthorized());
	}

	@Test
	void expiredSandboxesAreDeletedCompletelyAndNothingElseIs() throws Exception {
		Cookie real = register("Acme", "Ada Owner", "ada@example.test");
		Cookie visitor = startDemo();
		UUID demo = organizationOf(visitor);
		Cookie keeper = startDemo();

		jdbc.sql("UPDATE organization SET demo_expires_at = now() - interval '1 minute' WHERE id = :id")
			.param("id", demo)
			.update();
		assertThat(sandboxes.deleteExpired()).isEqualTo(1);

		assertThat(jdbc.sql("SELECT count(*) FROM organization WHERE id = :id").param("id", demo).query(Integer.class)
			.single()).isZero();
		assertThat(jdbc.sql("SELECT count(*) FROM app_user WHERE email LIKE '%.invalid'").query(Integer.class).single())
			.isEqualTo(4);
		getAs(visitor, "/api/v1/auth/me").andExpect(status().isUnauthorized());
		getAs(real, "/api/v1/auth/me").andExpect(status().isOk());
		getAs(keeper, "/api/v1/invoices").andExpect(jsonPath("$.totalItems").value(20));
	}

	@Test
	void theDatabaseStillRefusesToDeleteRealOrganisationsRecords() throws Exception {
		Cookie real = register("Acme", "Ada Owner", "ada@example.test");
		UUID realOrg = organizationOf(real);
		UUID demo = organizationOf(startDemo());

		// The clean-up refuses anything not marked as a demo.
		assertThatThrownBy(() -> transactions.executeWithoutResult(s -> sandboxes.delete(realOrg)))
			.isInstanceOf(IllegalArgumentException.class);
		// Naming one organisation for deletion does not unlock another's audit log.
		assertThatThrownBy(() -> transactions.executeWithoutResult(s -> {
			jdbc.sql("SELECT set_config('app.purge_organization', :org, true)").param("org", demo.toString())
				.query()
				.singleRow();
			jdbc.sql("DELETE FROM audit_event WHERE organization_id = :org").param("org", realOrg).update();
		})).hasMessageContaining("audit events cannot be changed or deleted");
		// And edits stay impossible even inside a sandbox being deleted.
		assertThatThrownBy(() -> transactions.executeWithoutResult(s -> {
			jdbc.sql("SELECT set_config('app.purge_organization', :org, true)").param("org", demo.toString())
				.query()
				.singleRow();
			jdbc.sql("UPDATE invoice SET total = 1 WHERE organization_id = :org AND status = 'ISSUED'")
				.param("org", demo)
				.update();
		})).hasMessageContaining("issued invoices cannot be edited");
	}

	@Test
	void demoStartsAreLimitedPerAddress() throws Exception {
		for (int i = 0; i < 10; i++) {
			startDemo();
		}
		send(post("/api/v1/demo/start"), null, "{}").andExpect(status().isTooManyRequests());
	}

	@Test
	void statusTellsTheWebAppWhatIsOn() throws Exception {
		mvc.perform(get("/api/v1/status"))
			.andExpect(jsonPath("$.features.registration").value(true))
			.andExpect(jsonPath("$.features.demo").value(true));
	}
}

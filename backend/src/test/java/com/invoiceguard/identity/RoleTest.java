package com.invoiceguard.identity;

import static com.invoiceguard.identity.Permission.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;

import org.junit.jupiter.api.Test;

/** Pins the permission table in docs/PRD.md, section 3, so a change to it is deliberate. */
class RoleTest {

	@Test
	void ownersCanDoEverything() {
		assertThat(Role.OWNER.permissions()).isEqualTo(EnumSet.allOf(Permission.class));
	}

	@Test
	void onlyOwnersManageTheTeam() {
		for (Role role : Role.values()) {
			assertThat(role.can(MANAGE_TEAM)).as(role.name()).isEqualTo(role == Role.OWNER);
		}
	}

	@Test
	void financeAdminsDoEverythingExceptTeamManagement() {
		assertThat(Role.FINANCE_ADMIN.permissions())
			.isEqualTo(EnumSet.complementOf(EnumSet.of(MANAGE_TEAM)));
	}

	@Test
	void arSpecialistsCannotVoidReverseOrConfigure() {
		assertThat(Role.AR_SPECIALIST.permissions()).doesNotContain(VOID_INVOICES, REVERSE_PAYMENTS, MANAGE_SETTINGS,
				MANAGE_REMINDER_RULES, VIEW_AUDIT_LOG);
		assertThat(Role.AR_SPECIALIST.permissions()).contains(ISSUE_INVOICES, RECORD_PAYMENTS, SEND_REMINDERS);
	}

	@Test
	void salesManagersOnlyPrepareWorkForTheirOwnCustomers() {
		assertThat(Role.SALES_MANAGER.permissions()).containsExactlyInAnyOrder(EDIT_CUSTOMERS, EDIT_DRAFT_INVOICES,
				VIEW_REPORTS);
	}

	@Test
	void accountantsOnlyRead() {
		assertThat(Role.ACCOUNTANT.permissions()).containsExactlyInAnyOrder(VIEW_ALL_CUSTOMERS, VIEW_REPORTS,
				VIEW_AUDIT_LOG);
	}
}

package com.invoiceguard.identity;

import static com.invoiceguard.identity.Permission.*;

import java.util.EnumSet;
import java.util.Set;

/** Roles and what each may do. This is the permission table in docs/PRD.md, section 3. */
public enum Role {

	OWNER(EnumSet.allOf(Permission.class)),

	FINANCE_ADMIN(EnumSet.of(MANAGE_SETTINGS, VIEW_ALL_CUSTOMERS, EDIT_CUSTOMERS, EDIT_DRAFT_INVOICES, ISSUE_INVOICES,
			VOID_INVOICES, RECORD_PAYMENTS, REVERSE_PAYMENTS, MANAGE_REMINDER_RULES, SEND_REMINDERS, VIEW_REPORTS,
			VIEW_AUDIT_LOG)),

	AR_SPECIALIST(EnumSet.of(VIEW_ALL_CUSTOMERS, EDIT_CUSTOMERS, EDIT_DRAFT_INVOICES, ISSUE_INVOICES, RECORD_PAYMENTS,
			SEND_REMINDERS, VIEW_REPORTS)),

	/** Works only with customers assigned to them; that limit is applied to each query. */
	SALES_MANAGER(EnumSet.of(EDIT_CUSTOMERS, EDIT_DRAFT_INVOICES, VIEW_REPORTS)),

	ACCOUNTANT(EnumSet.of(VIEW_ALL_CUSTOMERS, VIEW_REPORTS, VIEW_AUDIT_LOG));

	private final Set<Permission> permissions;

	Role(Set<Permission> permissions) {
		this.permissions = Set.copyOf(permissions);
	}

	public Set<Permission> permissions() {
		return permissions;
	}

	public boolean can(Permission permission) {
		return permissions.contains(permission);
	}
}

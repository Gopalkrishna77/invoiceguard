package com.invoiceguard.customer;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.identity.Permission;

/** Customer lookups for other modules, applying the same visibility rule as the customer pages. */
@Component
public class Customers {

	private final CustomerRepository customers;

	Customers(CustomerRepository customers) {
		this.customers = customers;
	}

	/** The customer if this member may see it; empty otherwise, including for other organisations. */
	@Transactional(readOnly = true)
	public Optional<Customer> findVisible(CurrentMember member, UUID customerId) {
		return customers.findByIdAndOrganizationId(customerId, member.organizationId())
			.filter(c -> seesAll(member) || member.membershipId().equals(c.getAccountManagerId()));
	}

	public static boolean seesAll(CurrentMember member) {
		return member.can(Permission.VIEW_ALL_CUSTOMERS);
	}
}

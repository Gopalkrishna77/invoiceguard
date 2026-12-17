package com.invoiceguard.customer;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.invoiceguard.identity.CurrentMember;

/** Adds the fictional customers of a demo sandbox, through the same rules as the screens. */
@Component
public class DemoCustomers {

	public record Sample(String displayName, String legalName, String email, String phone, String taxNumber,
			String addressLine1, String city, String region, String postalCode, String countryCode, String currency,
			int paymentTermsDays, String contactName, String contactRole, UUID accountManagerId) {
	}

	private final CustomerService customers;

	DemoCustomers(CustomerService customers) {
		this.customers = customers;
	}

	public UUID create(CurrentMember member, Sample s) {
		var contact = new CustomerController.ContactRequest(s.contactName(), s.email(), s.phone(), s.contactRole(),
				true);
		var request = new CustomerController.CustomerRequest(s.displayName(), s.legalName(), s.email(), s.phone(),
				s.taxNumber(), s.addressLine1(), null, s.city(), s.region(), s.postalCode(), s.countryCode(),
				s.currency(), s.paymentTermsDays(), null, s.accountManagerId(), List.of(contact));
		return customers.create(member, request).id();
	}
}

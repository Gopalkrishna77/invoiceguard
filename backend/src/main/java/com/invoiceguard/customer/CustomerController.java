package com.invoiceguard.customer;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.shared.PageResponse;
import com.invoiceguard.shared.validation.IsoCountry;
import com.invoiceguard.shared.validation.IsoCurrency;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@RestController
class CustomerController {

	record ContactRequest(
			@NotBlank(message = "Enter the contact's name.") @Size(max = 100, message = "Use 100 characters or fewer.") String name,
			@Email(message = "Enter a valid email address.") @Size(max = 254) String email,
			@Size(max = 40, message = "Use 40 characters or fewer.") String phone,
			@Size(max = 100, message = "Use 100 characters or fewer.") String jobTitle, Boolean billing) {

		/** Leaving it out means "not the billing contact". */
		boolean isBilling() {
			return Boolean.TRUE.equals(billing);
		}
	}

	record CustomerRequest(
			@NotBlank(message = "Enter the customer's name.") @Size(max = 120, message = "Use 120 characters or fewer.") String displayName,
			@Size(max = 200, message = "Use 200 characters or fewer.") String legalName,
			@Email(message = "Enter a valid email address.") @Size(max = 254) String email,
			@Size(max = 40, message = "Use 40 characters or fewer.") String phone,
			@Size(max = 50, message = "Use 50 characters or fewer.") String taxNumber,
			@Size(max = 200, message = "Use 200 characters or fewer.") String addressLine1,
			@Size(max = 200, message = "Use 200 characters or fewer.") String addressLine2,
			@Size(max = 100, message = "Use 100 characters or fewer.") String city,
			@Size(max = 100, message = "Use 100 characters or fewer.") String region,
			@Size(max = 20, message = "Use 20 characters or fewer.") String postalCode, @IsoCountry String countryCode,
			@NotBlank(message = "Choose a currency.") @IsoCurrency String currency,
			@Min(value = 0, message = "Use 0 to 365 days.") @Max(value = 365, message = "Use 0 to 365 days.") Integer paymentTermsDays,
			@Size(max = 2000, message = "Use 2000 characters or fewer.") String notes, UUID accountManagerId,
			@Size(max = 20, message = "Add at most 20 contacts.") List<@Valid ContactRequest> contacts) {
	}

	record ContactView(String name, String email, String phone, String jobTitle, boolean billing) {
	}

	record AccountManager(UUID id, String name) {
	}

	/** What the customer owes and holds, in their currency. */
	record Account(java.math.BigDecimal outstanding, java.math.BigDecimal overdue, java.math.BigDecimal credit,
			int openInvoices) {
	}

	record CustomerView(UUID id, String displayName, String legalName, String email, String phone, String taxNumber,
			String addressLine1, String addressLine2, String city, String region, String postalCode,
			String countryCode, String currency, Integer paymentTermsDays, int effectivePaymentTermsDays,
			String notes, AccountManager accountManager, List<ContactView> contacts, boolean archived,
			boolean editable, Account account, Instant createdAt, Instant updatedAt) {
	}

	record CustomerSummary(UUID id, String displayName, String email, String city, String countryCode,
			String currency, AccountManager accountManager, boolean archived) {
	}

	private final CustomerService customers;

	CustomerController(CustomerService customers) {
		this.customers = customers;
	}

	@GetMapping("/api/v1/customers")
	PageResponse<CustomerSummary> list(CurrentMember member, @RequestParam(defaultValue = "") String q,
			@RequestParam(defaultValue = "false") boolean archived, @RequestParam(defaultValue = "name") String sort,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
		return customers.search(member, q, archived, sort, page, size);
	}

	@PostMapping("/api/v1/customers")
	@ResponseStatus(HttpStatus.CREATED)
	CustomerView create(CurrentMember member, @Valid @RequestBody CustomerRequest body) {
		return customers.create(member, body);
	}

	@GetMapping("/api/v1/customers/{id}")
	CustomerView get(CurrentMember member, @PathVariable UUID id) {
		return customers.get(member, id);
	}

	@PutMapping("/api/v1/customers/{id}")
	CustomerView update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody CustomerRequest body) {
		return customers.update(member, id, body);
	}

	@PostMapping("/api/v1/customers/{id}/archive")
	CustomerView archive(CurrentMember member, @PathVariable UUID id) {
		return customers.setArchived(member, id, true);
	}

	@PostMapping("/api/v1/customers/{id}/restore")
	CustomerView restore(CurrentMember member, @PathVariable UUID id) {
		return customers.setArchived(member, id, false);
	}
}

package com.invoiceguard.identity;

/** The organisation's details as printed on invoices, and the defaults for new customers. */
public record OrganizationProfile(String name, String legalName, String email, String phone, String website,
		String taxNumber, String addressLine1, String addressLine2, String city, String region, String postalCode,
		String countryCode, String defaultCurrency, String timeZone, int paymentTermsDays, String invoicePrefix) {
}

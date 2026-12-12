package com.invoiceguard.customer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

@Entity
@Table(name = "customer")
public class Customer {

	@Embeddable
	public record Contact(String name, String email, String phone, String jobTitle,
			@Column(name = "is_billing") boolean billing) {
	}

	/** Everything a person can edit about a customer, as one value. */
	public record Details(String displayName, String legalName, String email, String phone, String taxNumber,
			String addressLine1, String addressLine2, String city, String region, String postalCode,
			String countryCode, String currency, Integer paymentTermsDays, String notes, UUID accountManagerId,
			List<Contact> contacts) {
	}

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private String displayName;

	private String legalName;

	private String email;

	private String phone;

	private String taxNumber;

	private String addressLine1;

	private String addressLine2;

	private String city;

	private String region;

	private String postalCode;

	private String countryCode;

	private String currency;

	private Integer paymentTermsDays;

	private String notes;

	private UUID accountManagerId;

	@ElementCollection
	@CollectionTable(name = "customer_contact", joinColumns = @JoinColumn(name = "customer_id"))
	@OrderColumn(name = "position")
	private List<Contact> contacts = new ArrayList<>();

	private Instant archivedAt;

	private Instant createdAt;

	private Instant updatedAt;

	protected Customer() {
	}

	Customer(UUID organizationId) {
		this.organizationId = organizationId;
		this.createdAt = Instant.now();
	}

	void update(Details d) {
		this.displayName = d.displayName();
		this.legalName = d.legalName();
		this.email = d.email();
		this.phone = d.phone();
		this.taxNumber = d.taxNumber();
		this.addressLine1 = d.addressLine1();
		this.addressLine2 = d.addressLine2();
		this.city = d.city();
		this.region = d.region();
		this.postalCode = d.postalCode();
		this.countryCode = d.countryCode();
		this.currency = d.currency();
		this.paymentTermsDays = d.paymentTermsDays();
		this.notes = d.notes();
		this.accountManagerId = d.accountManagerId();
		this.contacts.clear();
		this.contacts.addAll(d.contacts());
		this.updatedAt = Instant.now();
	}

	public Details details() {
		return new Details(displayName, legalName, email, phone, taxNumber, addressLine1, addressLine2, city, region,
				postalCode, countryCode, currency, paymentTermsDays, notes, accountManagerId, List.copyOf(contacts));
	}

	void archive() {
		this.archivedAt = Instant.now();
		this.updatedAt = archivedAt;
	}

	void restore() {
		this.archivedAt = null;
		this.updatedAt = Instant.now();
	}

	public UUID getId() {
		return id;
	}

	public UUID getOrganizationId() {
		return organizationId;
	}

	public String getDisplayName() {
		return displayName;
	}

	public UUID getAccountManagerId() {
		return accountManagerId;
	}

	public boolean isArchived() {
		return archivedAt != null;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}
}

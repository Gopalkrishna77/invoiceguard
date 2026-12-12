package com.invoiceguard.tax;

import java.math.BigDecimal;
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
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;

/**
 * A named tax made of one or more components, such as "GST 18%" = CGST 9% + SGST 9%. Invoices
 * will copy the rates when issued, so later edits here never change an issued invoice.
 */
@Entity
@Table(name = "tax_code")
public class TaxCode {

	@Embeddable
	public record Component(String name, @Column(precision = 7, scale = 4) BigDecimal rate) {
	}

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private String name;

	private String description;

	@ElementCollection(fetch = FetchType.EAGER)
	@CollectionTable(name = "tax_component", joinColumns = @JoinColumn(name = "tax_code_id"))
	@OrderColumn(name = "position")
	private List<Component> components = new ArrayList<>();

	private Instant archivedAt;

	private Instant createdAt;

	private Instant updatedAt;

	protected TaxCode() {
	}

	TaxCode(UUID organizationId) {
		this.organizationId = organizationId;
		this.createdAt = Instant.now();
	}

	void update(String name, String description, List<Component> components) {
		this.name = name;
		this.description = description;
		this.components.clear();
		this.components.addAll(components);
		this.updatedAt = Instant.now();
	}

	void archive() {
		this.archivedAt = Instant.now();
	}

	void restore() {
		this.archivedAt = null;
	}

	public UUID getId() {
		return id;
	}

	public UUID getOrganizationId() {
		return organizationId;
	}

	public String getName() {
		return name;
	}

	public String getDescription() {
		return description;
	}

	public List<Component> getComponents() {
		return List.copyOf(components);
	}

	public boolean isArchived() {
		return archivedAt != null;
	}

	/** The rates added together, for example 18.0000 for CGST 9% + SGST 9%. */
	public BigDecimal totalRate() {
		return components.stream().map(Component::rate).reduce(BigDecimal.ZERO, BigDecimal::add);
	}
}

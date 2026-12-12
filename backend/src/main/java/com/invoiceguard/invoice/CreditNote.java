package com.invoiceguard.invoice;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Reduces what is owed on an issued invoice, for example after a dispute or a partial refund
 * of scope. It is permanent; the database refuses changes and deletions.
 */
@Entity
@Table(name = "credit_note")
class CreditNote {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private UUID invoiceId;

	private String number;

	private String currency;

	@Column(precision = 19, scale = 4)
	private BigDecimal amount;

	private String reason;

	private UUID issuedBy;

	private Instant issuedAt;

	protected CreditNote() {
	}

	CreditNote(UUID organizationId, UUID invoiceId, String number, String currency, BigDecimal amount, String reason,
			UUID issuedBy) {
		this.organizationId = organizationId;
		this.invoiceId = invoiceId;
		this.number = number;
		this.currency = currency;
		this.amount = amount;
		this.reason = reason;
		this.issuedBy = issuedBy;
		this.issuedAt = Instant.now();
	}

	UUID getId() {
		return id;
	}

	String getNumber() {
		return number;
	}
}

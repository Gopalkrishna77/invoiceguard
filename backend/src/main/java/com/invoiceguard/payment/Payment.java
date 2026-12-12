package com.invoiceguard.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** Money received from a customer. Some or all of it is applied to their invoices. */
@Entity
@Table(name = "payment")
class Payment {

	enum Status {
		RECORDED, REVERSED
	}

	enum Method {
		BANK_TRANSFER, UPI, CARD, CASH, CHEQUE, OTHER
	}

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private UUID customerId;

	@Enumerated(EnumType.STRING)
	private Status status = Status.RECORDED;

	private String currency;

	@Column(precision = 19, scale = 4)
	private BigDecimal amount;

	@Column(precision = 19, scale = 4)
	private BigDecimal unallocated;

	private LocalDate receivedOn;

	@Enumerated(EnumType.STRING)
	private Method method;

	private String reference;

	private String notes;

	private String idempotencyKey;

	private Instant reversedAt;

	private UUID reversedBy;

	private String reversalReason;

	private UUID createdBy;

	private Instant createdAt;

	@Version
	private long version;

	protected Payment() {
	}

	Payment(UUID organizationId, UUID customerId, String currency, BigDecimal amount, LocalDate receivedOn,
			Method method, String reference, String notes, String idempotencyKey, UUID createdBy) {
		this.organizationId = organizationId;
		this.customerId = customerId;
		this.currency = currency;
		this.amount = amount;
		this.unallocated = amount;
		this.receivedOn = receivedOn;
		this.method = method;
		this.reference = reference;
		this.notes = notes;
		this.idempotencyKey = idempotencyKey;
		this.createdBy = createdBy;
		this.createdAt = Instant.now();
	}

	/** Moves part of the unapplied money onto an invoice. */
	void allocate(BigDecimal part) {
		if (status != Status.RECORDED || part.signum() <= 0 || part.compareTo(unallocated) > 0) {
			throw new IllegalStateException("Cannot allocate more than is unapplied");
		}
		this.unallocated = unallocated.subtract(part);
	}

	void reverse(String reason, UUID userId) {
		this.status = Status.REVERSED;
		this.reversalReason = reason;
		this.reversedAt = Instant.now();
		this.reversedBy = userId;
		this.unallocated = BigDecimal.ZERO;
	}

	UUID getId() {
		return id;
	}

	UUID getOrganizationId() {
		return organizationId;
	}

	UUID getCustomerId() {
		return customerId;
	}

	Status getStatus() {
		return status;
	}

	String getCurrency() {
		return currency;
	}

	BigDecimal getAmount() {
		return amount;
	}

	BigDecimal getUnallocated() {
		return unallocated;
	}

	LocalDate getReceivedOn() {
		return receivedOn;
	}

	Method getMethod() {
		return method;
	}

	String getReference() {
		return reference;
	}

	String getNotes() {
		return notes;
	}

	String getIdempotencyKey() {
		return idempotencyKey;
	}

	Instant getReversedAt() {
		return reversedAt;
	}

	String getReversalReason() {
		return reversalReason;
	}

	Instant getCreatedAt() {
		return createdAt;
	}
}

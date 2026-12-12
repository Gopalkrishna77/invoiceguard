package com.invoiceguard.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Part of a payment applied to one invoice. Permanent: reversing the payment undoes it. */
@Entity
@Table(name = "payment_allocation")
class PaymentAllocation {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private UUID paymentId;

	private UUID invoiceId;

	@Column(precision = 19, scale = 4)
	private BigDecimal amount;

	private UUID createdBy;

	private Instant createdAt;

	protected PaymentAllocation() {
	}

	PaymentAllocation(UUID organizationId, UUID paymentId, UUID invoiceId, BigDecimal amount, UUID createdBy) {
		this.organizationId = organizationId;
		this.paymentId = paymentId;
		this.invoiceId = invoiceId;
		this.amount = amount;
		this.createdBy = createdBy;
		this.createdAt = Instant.now();
	}

	UUID getInvoiceId() {
		return invoiceId;
	}

	BigDecimal getAmount() {
		return amount;
	}

	Instant getCreatedAt() {
		return createdAt;
	}
}

package com.invoiceguard.payment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.shared.SecureTokens;

/** Records the payments of a demo sandbox. */
@Component
public class DemoPayments {

	private final PaymentService payments;

	DemoPayments(PaymentService payments) {
		this.payments = payments;
	}

	/** {@code method} is a {@link Payment.Method} name, such as BANK_TRANSFER or UPI. */
	public UUID record(CurrentMember member, UUID customerId, BigDecimal amount, LocalDate receivedOn, String method,
			String reference, Map<UUID, BigDecimal> allocations) {
		var request = new PaymentService.RecordRequest(customerId, amount, receivedOn, Payment.Method.valueOf(method),
				reference, null, SecureTokens.newToken(),
				allocations.entrySet()
					.stream()
					.map(e -> new PaymentService.AllocationRequest(e.getKey(), e.getValue()))
					.toList());
		return payments.record(member, request).id();
	}
}

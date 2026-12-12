package com.invoiceguard.payment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.payment.PaymentService.AllocationRequest;
import com.invoiceguard.payment.PaymentService.PaymentSummary;
import com.invoiceguard.payment.PaymentService.PaymentView;
import com.invoiceguard.payment.PaymentService.RecordRequest;
import com.invoiceguard.shared.PageResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@RestController
class PaymentController {

	record AllocationBody(@NotNull UUID invoiceId,
			@NotNull(message = "Enter an amount.") @DecimalMin(value = "0", inclusive = false, message = "Enter an amount above zero.") @Digits(integer = 15, fraction = 4) BigDecimal amount) {
	}

	record RecordBody(@NotNull(message = "Choose a customer.") UUID customerId,
			@NotNull(message = "Enter the amount received.") @DecimalMin(value = "0", inclusive = false, message = "Enter an amount above zero.") @Digits(integer = 15, fraction = 4, message = "Use at most 4 decimal places.") BigDecimal amount,
			@NotNull(message = "Choose the date it arrived.") LocalDate receivedOn,
			@NotNull(message = "Choose how it was paid.") Payment.Method method,
			@Size(max = 100, message = "Use 100 characters or fewer.") String reference,
			@Size(max = 1000, message = "Use 1000 characters or fewer.") String notes,
			@NotBlank @Size(min = 8, max = 100) String idempotencyKey,
			@Size(max = 50, message = "Apply it to at most 50 invoices at once.") List<@Valid AllocationBody> allocations) {

		RecordRequest toRequest() {
			return new RecordRequest(customerId, amount, receivedOn, method, reference, notes, idempotencyKey,
					allocations == null ? List.of()
							: allocations.stream().map(a -> new AllocationRequest(a.invoiceId(), a.amount())).toList());
		}
	}

	record AllocateBody(@NotNull @Size(min = 1, max = 50) List<@Valid AllocationBody> allocations) {
	}

	record ReasonBody(
			@NotBlank(message = "Give a reason. It is kept in the history.") @Size(max = 500, message = "Use 500 characters or fewer.") String reason) {
	}

	private final PaymentService payments;

	PaymentController(PaymentService payments) {
		this.payments = payments;
	}

	@GetMapping("/api/v1/payments")
	PageResponse<PaymentSummary> list(CurrentMember member, @RequestParam(defaultValue = "") String q,
			@RequestParam(required = false) UUID customerId, @RequestParam(defaultValue = "false") boolean withCredit,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
		return payments.search(member, q, customerId, withCredit, page, size);
	}

	@GetMapping("/api/v1/payments/{id}")
	PaymentView get(CurrentMember member, @PathVariable UUID id) {
		return payments.get(member, id);
	}

	@PostMapping("/api/v1/payments")
	@ResponseStatus(HttpStatus.CREATED)
	PaymentView record(CurrentMember member, @Valid @RequestBody RecordBody body) {
		try {
			return payments.record(member, body.toRequest());
		}
		catch (DataIntegrityViolationException ex) {
			// Two identical submissions raced; the other one won. Answer with what it recorded.
			return payments.findByKey(member, body.idempotencyKey()).orElseThrow(() -> ex);
		}
	}

	@PostMapping("/api/v1/payments/{id}/allocations")
	PaymentView allocate(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody AllocateBody body) {
		return payments.allocate(member, id,
				body.allocations().stream().map(a -> new AllocationRequest(a.invoiceId(), a.amount())).toList());
	}

	@PostMapping("/api/v1/payments/{id}/reverse")
	PaymentView reverse(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody ReasonBody body) {
		return payments.reverse(member, id, body.reason());
	}
}

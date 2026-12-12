package com.invoiceguard.invoice;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

final class InvoiceDtos {

	private InvoiceDtos() {
	}

	record LineRequest(
			@NotBlank(message = "Describe what you are charging for.") @Size(max = 500, message = "Use 500 characters or fewer.") String description,
			@NotNull(message = "Enter a quantity.") @DecimalMin(value = "0", inclusive = false, message = "Use a quantity above 0.") @Digits(integer = 8, fraction = 4, message = "Use at most 4 decimal places.") BigDecimal quantity,
			@NotNull(message = "Enter a price.") @DecimalMin(value = "0", message = "The price can’t be negative.") @Digits(integer = 15, fraction = 4, message = "Use at most 4 decimal places.") BigDecimal unitPrice,
			@DecimalMin(value = "0", message = "Use 0 to 100.") @DecimalMax(value = "100", message = "Use 0 to 100.") @Digits(integer = 3, fraction = 4, message = "Use at most 4 decimal places.") BigDecimal discountPercent,
			UUID taxCodeId) {
	}

	record DraftRequest(@NotNull(message = "Choose a customer.") UUID customerId,
			@NotNull(message = "Choose the issue date.") LocalDate issueDate,
			@NotNull(message = "Choose the due date.") LocalDate dueDate,
			@Size(max = 60, message = "Use 60 characters or fewer.") String reference,
			@Size(max = 2000, message = "Use 2000 characters or fewer.") String notes,
			@NotNull @Size(max = 200, message = "Use at most 200 lines.") List<@Valid LineRequest> lines,
			/** The version the editor started from; a newer saved version means someone else changed it. */
			Long version) {
	}

	/** Lines for a live total while editing. Descriptions don't matter for the sums. */
	record PreviewLine(
			@NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 8, fraction = 4) BigDecimal quantity,
			@NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 4) BigDecimal unitPrice,
			@DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 4) BigDecimal discountPercent,
			UUID taxCodeId) {
	}

	record PreviewRequest(UUID customerId, @NotNull @Size(max = 200) List<@Valid PreviewLine> lines) {
	}

	record ReasonRequest(
			@NotBlank(message = "Give a reason. It is kept in the history.") @Size(max = 500, message = "Use 500 characters or fewer.") String reason) {
	}

	record TaxView(String name, BigDecimal rate, BigDecimal amount) {
	}

	record SummaryView(String name, BigDecimal rate, BigDecimal taxableAmount, BigDecimal amount) {
	}

	record LineTotals(BigDecimal gross, BigDecimal discount, BigDecimal net, BigDecimal tax, BigDecimal total) {
	}

	record PreviewView(String currency, List<LineTotals> lines, BigDecimal subtotal, BigDecimal discountTotal,
			List<SummaryView> taxSummary, BigDecimal taxTotal, BigDecimal total) {
	}

	record LineView(String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPercent,
			UUID taxCodeId, String taxCodeName, BigDecimal gross, BigDecimal discount, BigDecimal net, BigDecimal tax,
			BigDecimal total, List<TaxView> taxes) {
	}

	/** A seller or buyer as printed on the invoice. */
	record Party(String name, String legalName, String taxNumber, String email, String phone, List<String> address) {
	}

	record CustomerRef(UUID id, String name) {
	}

	record Actions(boolean edit, boolean issue, boolean voidInvoice, boolean writeOff, boolean recordPayment,
			boolean creditNote, boolean send) {
	}

	/** An email sent about this invoice: the invoice itself, or a reminder. */
	record Delivery(String kind, String to, String status, Instant queuedAt, Instant sentAt) {
	}

	record SendRequest(
			@jakarta.validation.constraints.NotBlank(message = "Enter the email address to send it to.") @jakarta.validation.constraints.Email(message = "Enter a valid email address.") @Size(max = 254) String to,
			@Size(max = 1000, message = "Use 1000 characters or fewer.") String message) {
	}

	record CreditNoteRequest(
			@DecimalMin(value = "0", inclusive = false, message = "Enter an amount above zero.") @Digits(integer = 15, fraction = 4, message = "Use at most 4 decimal places.") BigDecimal amount,
			@NotBlank(message = "Give a reason. It is printed on the credit note and kept in the history.") @Size(max = 500, message = "Use 500 characters or fewer.") String reason) {
	}

	/** A payment applied to this invoice; reversed ones are listed but no longer count. */
	record PaymentLine(UUID paymentId, LocalDate receivedOn, String method, String reference, BigDecimal amount,
			boolean reversed) {
	}

	record CreditNoteView(UUID id, String number, BigDecimal amount, String reason, Instant issuedAt) {
	}

	record InvoiceView(UUID id, String number, Invoice.Status status, String displayStatus, CustomerRef customer,
			String currency, LocalDate issueDate, LocalDate dueDate, String reference, String notes,
			List<LineView> lines, BigDecimal subtotal, BigDecimal discountTotal, List<SummaryView> taxSummary,
			BigDecimal taxTotal, BigDecimal total, BigDecimal amountPaid, BigDecimal amountCredited,
			BigDecimal balance, List<PaymentLine> payments, List<CreditNoteView> creditNotes, Party seller,
			Party buyer, Instant issuedAt,
			Instant voidedAt, String voidReason, Instant writtenOffAt, BigDecimal writtenOffAmount,
			String writeOffReason, long version, Actions actions, List<Delivery> deliveries) {
	}

	record InvoiceSummary(UUID id, String number, Invoice.Status status, String displayStatus, CustomerRef customer,
			String currency, LocalDate issueDate, LocalDate dueDate, BigDecimal total, BigDecimal balance) {
	}
}

package com.invoiceguard.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.invoiceguard.identity.CurrentMember;

/** Creates, issues, sends and credits the invoices of a demo sandbox, through the normal rules. */
@Component
public class DemoInvoices {

	public record Line(String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPercent,
			UUID taxCodeId) {
	}

	private final InvoiceService invoices;

	DemoInvoices(InvoiceService invoices) {
		this.invoices = invoices;
	}

	public UUID draft(CurrentMember member, UUID customerId, LocalDate issueDate, LocalDate dueDate,
			String reference, String notes, List<Line> lines) {
		var request = new InvoiceDtos.DraftRequest(customerId, issueDate, dueDate, reference, notes,
				lines.stream()
					.map(l -> new InvoiceDtos.LineRequest(l.description(), l.quantity(), l.unitPrice(),
							l.discountPercent(), l.taxCodeId()))
					.toList(),
				null);
		return invoices.createDraft(member, request).id();
	}

	/** Returns the total now owed. */
	public BigDecimal issue(CurrentMember member, UUID id) {
		return invoices.issue(member, id).balance();
	}

	public void send(CurrentMember member, UUID id, String to, String message) {
		invoices.send(member, id, new InvoiceDtos.SendRequest(to, message));
	}

	public void credit(CurrentMember member, UUID id, BigDecimal amount, String reason) {
		invoices.creditNote(member, id, new InvoiceDtos.CreditNoteRequest(amount, reason));
	}

	public void voidInvoice(CurrentMember member, UUID id, String reason) {
		invoices.voidInvoice(member, id, reason);
	}
}

package com.invoiceguard.invoice;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.shared.ApiException;

/**
 * What the payments module may do to invoices: lock them and move money on or off them. Every
 * method must run inside the caller's transaction, so the locks last until it commits.
 */
@Component
public class InvoiceLedger {

	private final InvoiceRepository invoices;
	private final InvoiceService service;

	InvoiceLedger(InvoiceRepository invoices, InvoiceService service) {
		this.invoices = invoices;
		this.service = service;
	}

	/**
	 * Locks these invoices (in ID order) and checks each one can take a payment from this
	 * customer in this currency.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<Invoice> lockForPayment(CurrentMember member, UUID customerId, String currency,
			Collection<UUID> invoiceIds) {
		if (invoiceIds.isEmpty()) {
			return List.of();
		}
		// Lock first, then check: see InvoiceService.lockVisible.
		List<Invoice> locked = invoices.lockAll(member.organizationId(), invoiceIds);
		if (locked.size() != new java.util.HashSet<>(invoiceIds).size()) {
			throw ApiException.notFound("Invoice");
		}
		for (Invoice invoice : locked) {
			service.requireVisible(member, invoice);
			if (!invoice.getCustomerId().equals(customerId)) {
				throw invalid("That invoice belongs to a different customer.");
			}
			if (invoice.getStatus() != Invoice.Status.ISSUED) {
				throw invalid("Invoice " + label(invoice) + " isn’t open for payment.");
			}
			if (!invoice.getCurrency().equals(currency)) {
				throw invalid("Invoice " + label(invoice) + " is in " + invoice.getCurrency()
						+ ". Payments must be in the invoice’s currency.");
			}
		}
		return locked;
	}

	/** Locks invoices to take money back off them, as when a payment is reversed. */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<Invoice> lock(UUID organizationId, Collection<UUID> invoiceIds) {
		return invoiceIds.isEmpty() ? List.of() : invoices.lockAll(organizationId, invoiceIds);
	}

	public static void requireOwed(Invoice invoice, BigDecimal amount) {
		if (amount.compareTo(invoice.balance()) > 0) {
			throw invalid("That is more than the " + invoice.balance().toPlainString() + " still owed on invoice "
					+ label(invoice) + ".");
		}
	}

	private static String label(Invoice invoice) {
		return invoice.getNumber() == null ? "(draft)" : invoice.getNumber();
	}

	private static ApiException invalid(String message) {
		return ApiException.field(HttpStatus.BAD_REQUEST, "invalid_allocation", "allocations", message);
	}
}

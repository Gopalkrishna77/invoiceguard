package com.invoiceguard.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.invoiceguard.audit.AuditLog;
import com.invoiceguard.customer.Customer;
import com.invoiceguard.customer.Customers;
import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.identity.Permission;
import com.invoiceguard.invoice.Invoice;
import com.invoiceguard.invoice.InvoiceCalculator;
import com.invoiceguard.invoice.InvoiceLedger;
import com.invoiceguard.shared.ApiException;
import com.invoiceguard.shared.PageResponse;
import com.invoiceguard.shared.Text;

import jakarta.persistence.EntityManager;

/**
 * Records payments and applies them to invoices. Every change locks the payment and the
 * affected invoices first, in a fixed order, so concurrent payments can never take an invoice
 * past its total; the database checks the same rule as a last line of defence.
 */
@Service
class PaymentService {

	record AllocationRequest(UUID invoiceId, BigDecimal amount) {
	}

	record RecordRequest(UUID customerId, BigDecimal amount, LocalDate receivedOn, Payment.Method method,
			String reference, String notes, String idempotencyKey, List<AllocationRequest> allocations) {
	}

	record CustomerRef(UUID id, String name) {
	}

	record AllocationView(UUID invoiceId, String invoiceNumber, BigDecimal amount, Instant appliedAt) {
	}

	record PaymentView(UUID id, Payment.Status status, CustomerRef customer, String currency, BigDecimal amount,
			BigDecimal unallocated, LocalDate receivedOn, Payment.Method method, String reference, String notes,
			List<AllocationView> allocations, Instant reversedAt, String reversalReason, Instant createdAt,
			boolean canAllocate, boolean canReverse) {
	}

	record PaymentSummary(UUID id, Payment.Status status, CustomerRef customer, String currency, BigDecimal amount,
			BigDecimal unallocated, LocalDate receivedOn, Payment.Method method, String reference) {
	}

	private final PaymentRepository payments;
	private final PaymentAllocationRepository allocations;
	private final Customers customers;
	private final InvoiceLedger ledger;
	private final AuditLog audit;
	private final JdbcClient jdbc;
	private final EntityManager entityManager;

	PaymentService(PaymentRepository payments, PaymentAllocationRepository allocations, Customers customers,
			InvoiceLedger ledger, AuditLog audit, JdbcClient jdbc, EntityManager entityManager) {
		this.payments = payments;
		this.allocations = allocations;
		this.customers = customers;
		this.ledger = ledger;
		this.audit = audit;
		this.jdbc = jdbc;
		this.entityManager = entityManager;
	}

	// ---- Reading ----

	@Transactional(readOnly = true)
	PageResponse<PaymentSummary> search(CurrentMember member, String query, UUID customerId, boolean withCreditOnly,
			int page, int size) {
		var result = payments.search(member.organizationId(), !Customers.seesAll(member), member.membershipId(),
				customerId == null, customerId == null ? new UUID(0, 0) : customerId, withCreditOnly,
				Text.likePattern(query), PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100),
						Sort.by(Sort.Order.desc("receivedOn"), Sort.Order.desc("createdAt"))));
		Map<UUID, String> names = customerNames(member.organizationId(),
				result.getContent().stream().map(Payment::getCustomerId).collect(Collectors.toSet()));
		return PageResponse.of(result,
				p -> new PaymentSummary(p.getId(), p.getStatus(),
						new CustomerRef(p.getCustomerId(), names.get(p.getCustomerId())), p.getCurrency(),
						money(p.getAmount(), p), money(p.getUnallocated(), p), p.getReceivedOn(), p.getMethod(),
						p.getReference()));
	}

	@Transactional(readOnly = true)
	PaymentView get(CurrentMember member, UUID id) {
		return view(member, find(member, id));
	}

	@Transactional(readOnly = true)
	Optional<PaymentView> findByKey(CurrentMember member, String idempotencyKey) {
		return payments.findByOrganizationIdAndIdempotencyKey(member.organizationId(), idempotencyKey)
			.map(p -> view(member, p));
	}

	// ---- Changing ----

	/**
	 * Records a payment. Sending the same idempotency key again returns the payment already
	 * recorded instead of recording it twice.
	 */
	@Transactional
	PaymentView record(CurrentMember member, RecordRequest body) {
		member.require(Permission.RECORD_PAYMENTS);
		Optional<Payment> existing = payments.findByOrganizationIdAndIdempotencyKey(member.organizationId(),
				body.idempotencyKey());
		if (existing.isPresent()) {
			return sameRequestOrConflict(member, existing.get(), body);
		}

		Customer customer = customers.findVisible(member, body.customerId())
			.orElseThrow(() -> ApiException.field(HttpStatus.BAD_REQUEST, "unknown_customer", "customerId",
					"Choose a customer from the list."));
		String currency = customer.details().currency();
		checkScale(body.amount(), currency, "amount");

		// Written at once, so a racing duplicate fails here with a clear conflict on the idempotency key.
		Payment payment = payments.saveAndFlush(new Payment(member.organizationId(), customer.getId(), currency,
				body.amount().setScale(4), body.receivedOn(), body.method(), Text.clean(body.reference()),
				Text.clean(body.notes()), body.idempotencyKey(), member.userId()));
		List<String> numbers = applyAllocations(member, payment, body.allocations());
		entityManager.flush();

		Map<String, Object> details = new LinkedHashMap<>();
		details.put("customer", customer.getDisplayName());
		details.put("amount", money(payment.getAmount(), payment).toPlainString());
		details.put("currency", currency);
		details.put("invoices", numbers);
		audit.record(member.organizationId(), member.userId(), "payment.recorded", "payment", payment.getId(),
				details);
		return view(member, payment);
	}

	/** Applies money left over on a payment (the customer's credit) to more invoices. */
	@Transactional
	PaymentView allocate(CurrentMember member, UUID id, List<AllocationRequest> requested) {
		member.require(Permission.RECORD_PAYMENTS);
		Payment payment = lockVisible(member, id);
		if (payment.getStatus() != Payment.Status.RECORDED) {
			throw ApiException.conflict("payment_reversed", "This payment was reversed and can’t be applied.");
		}
		if (requested == null || requested.isEmpty()) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "no_allocations", "allocations",
					"Choose at least one invoice.");
		}
		List<String> numbers = applyAllocations(member, payment, requested);
		entityManager.flush();
		audit.record(member.organizationId(), member.userId(), "payment.applied", "payment", id,
				Map.of("invoices", numbers, "currency", payment.getCurrency()));
		return view(member, payment);
	}

	/** Undoes a payment, for example when a cheque bounces. Its invoices are owed again. */
	@Transactional
	PaymentView reverse(CurrentMember member, UUID id, String reason) {
		member.require(Permission.REVERSE_PAYMENTS);
		Payment payment = lockVisible(member, id);
		if (payment.getStatus() == Payment.Status.REVERSED) {
			throw ApiException.conflict("already_reversed", "This payment has already been reversed.");
		}
		List<PaymentAllocation> applied = allocations.findByPaymentIdOrderByCreatedAtAsc(id);
		Map<UUID, BigDecimal> perInvoice = applied.stream()
			.collect(Collectors.toMap(PaymentAllocation::getInvoiceId, PaymentAllocation::getAmount, BigDecimal::add));
		for (Invoice invoice : ledger.lock(member.organizationId(), perInvoice.keySet())) {
			if (invoice.getStatus() != Invoice.Status.ISSUED) {
				throw ApiException.conflict("invoice_closed", "Invoice " + invoice.getNumber()
						+ " has been written off or voided since, so this payment can no longer be reversed.");
			}
			invoice.removePayment(perInvoice.get(invoice.getId()));
		}
		payment.reverse(reason.strip(), member.userId());
		entityManager.flush();
		audit.record(member.organizationId(), member.userId(), "payment.reversed", "payment", id,
				Map.of("amount", money(payment.getAmount(), payment).toPlainString(), "currency",
						payment.getCurrency(), "reason", reason.strip()));
		return view(member, payment);
	}

	private List<String> applyAllocations(CurrentMember member, Payment payment, List<AllocationRequest> requested) {
		if (requested == null || requested.isEmpty()) {
			return List.of();
		}
		// One amount per invoice, even if the same invoice was listed twice.
		Map<UUID, BigDecimal> wanted = new LinkedHashMap<>();
		for (int i = 0; i < requested.size(); i++) {
			AllocationRequest a = requested.get(i);
			if (a.invoiceId() == null || a.amount() == null || a.amount().signum() <= 0) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "invalid_allocation", "allocations[" + i + "].amount",
						"Enter an amount above zero.");
			}
			checkScale(a.amount(), payment.getCurrency(), "allocations[" + i + "].amount");
			wanted.merge(a.invoiceId(), a.amount().setScale(4), BigDecimal::add);
		}
		BigDecimal total = wanted.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
		if (total.compareTo(payment.getUnallocated()) > 0) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "over_allocated", "allocations",
					"You’ve applied more than the payment has left ("
							+ money(payment.getUnallocated(), payment).toPlainString() + ").");
		}

		List<String> numbers = new ArrayList<>();
		for (Invoice invoice : ledger.lockForPayment(member, payment.getCustomerId(), payment.getCurrency(),
				wanted.keySet())) {
			BigDecimal amount = wanted.get(invoice.getId());
			InvoiceLedger.requireOwed(invoice, amount);
			invoice.applyPayment(amount);
			payment.allocate(amount);
			allocations.save(new PaymentAllocation(member.organizationId(), payment.getId(), invoice.getId(), amount,
					member.userId()));
			numbers.add(invoice.getNumber());
		}
		return numbers;
	}

	private PaymentView sameRequestOrConflict(CurrentMember member, Payment existing, RecordRequest body) {
		if (existing.getCustomerId().equals(body.customerId())
				&& existing.getAmount().compareTo(body.amount()) == 0) {
			return view(member, existing);
		}
		throw ApiException.conflict("idempotency_key_reused",
				"This form was already used for a different payment. Reload the page and try again.");
	}

	/** Locks first, then checks visibility, for the reason given in InvoiceService.lockVisible. */
	private Payment lockVisible(CurrentMember member, UUID id) {
		Payment payment = payments.lock(id, member.organizationId()).orElseThrow(() -> ApiException.notFound("Payment"));
		customers.findVisible(member, payment.getCustomerId()).orElseThrow(() -> ApiException.notFound("Payment"));
		return payment;
	}

	private Payment find(CurrentMember member, UUID id) {
		Payment payment = payments.findByIdAndOrganizationId(id, member.organizationId())
			.orElseThrow(() -> ApiException.notFound("Payment"));
		customers.findVisible(member, payment.getCustomerId()).orElseThrow(() -> ApiException.notFound("Payment"));
		return payment;
	}

	/** INR has 2 decimal places, so 10.005 rupees cannot be paid. */
	private static void checkScale(BigDecimal amount, String currency, String field) {
		int places = InvoiceCalculator.minorUnits(currency);
		if (amount.stripTrailingZeros().scale() > places) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "too_many_decimals", field,
					currency + " amounts have at most " + places + " decimal places.");
		}
	}

	private PaymentView view(CurrentMember member, Payment p) {
		List<PaymentAllocation> applied = allocations.findByPaymentIdOrderByCreatedAtAsc(p.getId());
		Map<UUID, String> numbers = invoiceNumbers(member.organizationId(),
				applied.stream().map(PaymentAllocation::getInvoiceId).collect(Collectors.toSet()));
		Map<UUID, String> names = customerNames(member.organizationId(), Set.of(p.getCustomerId()));
		boolean recorded = p.getStatus() == Payment.Status.RECORDED;
		return new PaymentView(p.getId(), p.getStatus(), new CustomerRef(p.getCustomerId(), names.get(p.getCustomerId())),
				p.getCurrency(), money(p.getAmount(), p), money(p.getUnallocated(), p), p.getReceivedOn(),
				p.getMethod(), p.getReference(), p.getNotes(),
				applied.stream()
					.map(a -> new AllocationView(a.getInvoiceId(), numbers.get(a.getInvoiceId()), money(a.getAmount(), p),
							a.getCreatedAt()))
					.toList(),
				p.getReversedAt(), p.getReversalReason(), p.getCreatedAt(),
				recorded && p.getUnallocated().signum() > 0 && member.can(Permission.RECORD_PAYMENTS),
				recorded && member.can(Permission.REVERSE_PAYMENTS));
	}

	private static BigDecimal money(BigDecimal value, Payment p) {
		return value.setScale(InvoiceCalculator.minorUnits(p.getCurrency()));
	}

	private Map<UUID, String> customerNames(UUID organizationId, Set<UUID> ids) {
		return names("SELECT id, display_name FROM customer WHERE organization_id = :org AND id IN (:ids)",
				organizationId, ids);
	}

	private Map<UUID, String> invoiceNumbers(UUID organizationId, Set<UUID> ids) {
		return names("SELECT id, number FROM invoice WHERE organization_id = :org AND id IN (:ids)", organizationId,
				ids);
	}

	private Map<UUID, String> names(String sql, UUID organizationId, Set<UUID> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		Map<UUID, String> result = new HashMap<>();
		jdbc.sql(sql)
			.param("org", organizationId)
			.param("ids", new HashSet<>(ids))
			.query((rs, n) -> result.put(rs.getObject(1, UUID.class), rs.getString(2)))
			.list();
		return result;
	}
}

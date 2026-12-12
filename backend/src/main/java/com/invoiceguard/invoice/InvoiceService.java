package com.invoiceguard.invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
import com.invoiceguard.identity.OrganizationProfile;
import com.invoiceguard.identity.Organizations;
import com.invoiceguard.identity.Permission;
import com.invoiceguard.mail.MailOutbox;
import com.invoiceguard.invoice.InvoiceDtos.Actions;
import com.invoiceguard.invoice.InvoiceDtos.CustomerRef;
import com.invoiceguard.invoice.InvoiceDtos.DraftRequest;
import com.invoiceguard.invoice.InvoiceDtos.InvoiceSummary;
import com.invoiceguard.invoice.InvoiceDtos.InvoiceView;
import com.invoiceguard.invoice.InvoiceDtos.LineTotals;
import com.invoiceguard.invoice.InvoiceDtos.LineView;
import com.invoiceguard.invoice.InvoiceDtos.Party;
import com.invoiceguard.invoice.InvoiceDtos.PreviewRequest;
import com.invoiceguard.invoice.InvoiceDtos.PreviewView;
import com.invoiceguard.invoice.InvoiceDtos.SummaryView;
import com.invoiceguard.invoice.InvoiceDtos.TaxView;
import com.invoiceguard.shared.ApiException;
import com.invoiceguard.shared.PageResponse;
import com.invoiceguard.shared.Text;
import com.invoiceguard.tax.TaxCode;
import com.invoiceguard.tax.TaxCodes;

import jakarta.persistence.EntityManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Invoices: drafts, issuing, voiding and writing off. Someone can see an invoice only if they
 * can see its customer, so sales managers see only their own customers' invoices.
 */
@Service
class InvoiceService {

	/** What a customer or seller looked like at the moment of issue. */
	record BuyerSnapshot(String displayName, String legalName, String taxNumber, String email, String phone,
			String addressLine1, String addressLine2, String city, String region, String postalCode,
			String countryCode) {
	}

	private final InvoiceRepository invoices;
	private final Customers customers;
	private final TaxCodes taxCodes;
	private final Organizations organizations;
	private final AuditLog audit;
	private final JdbcClient jdbc;
	private final JsonMapper json;
	private final EntityManager entityManager;
	private final CreditNoteRepository creditNotes;
	private final MailOutbox mail;
	private final PortalLinks portalLinks;

	InvoiceService(InvoiceRepository invoices, Customers customers, TaxCodes taxCodes, Organizations organizations,
			AuditLog audit, JdbcClient jdbc, JsonMapper json, EntityManager entityManager,
			CreditNoteRepository creditNotes, MailOutbox mail, PortalLinks portalLinks) {
		this.creditNotes = creditNotes;
		this.mail = mail;
		this.portalLinks = portalLinks;
		this.invoices = invoices;
		this.customers = customers;
		this.taxCodes = taxCodes;
		this.organizations = organizations;
		this.audit = audit;
		this.jdbc = jdbc;
		this.json = json;
		this.entityManager = entityManager;
	}

	// ---- Reading ----

	@Transactional(readOnly = true)
	PageResponse<InvoiceSummary> search(CurrentMember member, String query, String filter, UUID customerId, int page,
			int size) {
		Set<Invoice.Status> statuses = switch (filter) {
			case "DRAFT" -> EnumSet.of(Invoice.Status.DRAFT);
			case "OUTSTANDING", "OVERDUE", "PAID" -> EnumSet.of(Invoice.Status.ISSUED);
			case "VOID" -> EnumSet.of(Invoice.Status.VOID);
			case "WRITTEN_OFF" -> EnumSet.of(Invoice.Status.WRITTEN_OFF);
			default -> EnumSet.allOf(Invoice.Status.class);
		};
		LocalDate today = organizations.today(member.organizationId());
		var result = invoices.search(member.organizationId(), !Customers.seesAll(member), member.membershipId(),
				customerId == null, customerId == null ? new UUID(0, 0) : customerId, statuses,
				"OVERDUE".equals(filter),
				switch (filter) {
					case "OUTSTANDING", "OVERDUE" -> "OPEN";
					case "PAID" -> "SETTLED";
					default -> "ANY";
				}, today, Text.likePattern(query),
				PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100),
						Sort.by(Sort.Order.desc("issueDate"), Sort.Order.desc("createdAt"))));
		Map<UUID, String> names = customerNames(member.organizationId(),
				result.getContent().stream().map(Invoice::getCustomerId).collect(Collectors.toSet()));
		return PageResponse.of(result,
				i -> new InvoiceSummary(i.getId(), i.getNumber(), i.getStatus(), displayStatus(i, today),
						new CustomerRef(i.getCustomerId(), names.get(i.getCustomerId())), i.getCurrency(),
						i.getIssueDate(), i.getDueDate(), i.getTotal(), i.balance()));
	}

	@Transactional(readOnly = true)
	InvoiceView get(CurrentMember member, UUID id) {
		return view(member, find(member, id));
	}

	@Transactional(readOnly = true)
	PreviewView preview(CurrentMember member, PreviewRequest body) {
		String currency = body.customerId() == null ? organizations.profile(member.organizationId()).defaultCurrency()
				: visibleCustomer(member, body.customerId()).details().currency();
		List<InvoiceCalculator.LineInput> inputs = new ArrayList<>();
		Map<UUID, TaxCode> codes = taxCodes.find(member.organizationId(),
				body.lines().stream().map(InvoiceDtos.PreviewLine::taxCodeId).filter(Objects::nonNull).toList());
		for (var line : body.lines()) {
			TaxCode code = line.taxCodeId() == null ? null : codes.get(line.taxCodeId());
			inputs.add(new InvoiceCalculator.LineInput(line.quantity(), line.unitPrice(), line.discountPercent(),
					parts(code)));
		}
		InvoiceCalculator.Result r = InvoiceCalculator.calculate(currency, inputs);
		return new PreviewView(currency,
				r.lines()
					.stream()
					.map(l -> new LineTotals(l.gross(), l.discount(), l.net(), l.tax(), l.total()))
					.toList(),
				r.subtotal(), r.discountTotal(), summary(r.taxSummary()), r.taxTotal(), r.total());
	}

	// ---- Drafts ----

	@Transactional
	InvoiceView createDraft(CurrentMember member, DraftRequest body) {
		member.require(Permission.EDIT_DRAFT_INVOICES);
		Invoice invoice = new Invoice(member.organizationId(), member.userId());
		applyDraft(member, invoice, body, true);
		invoices.save(invoice);
		audit.record(member.organizationId(), member.userId(), "invoice.drafted", "invoice", invoice.getId(),
				Map.of("customer", customerName(invoice)));
		return view(member, invoice);
	}

	@Transactional
	InvoiceView updateDraft(CurrentMember member, UUID id, DraftRequest body) {
		member.require(Permission.EDIT_DRAFT_INVOICES);
		Invoice invoice = find(member, id);
		requireDraft(invoice);
		if (body.version() != null && body.version() != invoice.getVersion()) {
			throw ApiException.conflict("edited_elsewhere",
					"Someone else changed this draft while you were editing. Reload it to see their changes.");
		}
		applyDraft(member, invoice, body, !body.customerId().equals(invoice.getCustomerId()));
		entityManager.flush();
		return view(member, invoice);
	}

	@Transactional
	void deleteDraft(CurrentMember member, UUID id) {
		member.require(Permission.EDIT_DRAFT_INVOICES);
		Invoice invoice = find(member, id);
		requireDraft(invoice);
		audit.record(member.organizationId(), member.userId(), "invoice.draft_deleted", "invoice", id,
				Map.of("customer", customerName(invoice)));
		invoices.delete(invoice);
	}

	private void applyDraft(CurrentMember member, Invoice invoice, DraftRequest body, boolean customerChanged) {
		Customer customer = visibleCustomer(member, body.customerId());
		if (customerChanged && customer.isArchived()) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "customer_archived", "customerId",
					"This customer is archived. Restore them first, or choose another.");
		}
		if (body.dueDate().isBefore(body.issueDate())) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "due_before_issue", "dueDate",
					"The due date can’t be before the issue date.");
		}
		Computed computed = compute(member, customer.details().currency(), body.lines().stream()
			.map(l -> new LineData(l.description().strip(), l.quantity(), l.unitPrice(), l.discountPercent(),
					l.taxCodeId()))
			.toList());
		invoice.updateDraft(customer.getId(), customer.details().currency(), body.issueDate(), body.dueDate(),
				Text.clean(body.reference()), Text.clean(body.notes()), computed.lines(), computed.taxes(),
				computed.result());
	}

	// ---- Issuing and after ----

	@Transactional
	InvoiceView issue(CurrentMember member, UUID id) {
		member.require(Permission.ISSUE_INVOICES);
		Invoice invoice = lockVisible(member, id);
		requireDraft(invoice);
		if (invoice.getLines().isEmpty()) {
			throw ApiException.badRequest("no_lines", "Add at least one line before issuing.");
		}
		Customer customer = visibleCustomer(member, invoice.getCustomerId());
		if (customer.isArchived()) {
			throw ApiException.badRequest("customer_archived", "This customer is archived. Restore them first.");
		}

		// Recalculate with the tax codes as they are now, so the issued figures are current.
		Computed computed = compute(member, invoice.getCurrency(), invoice.getLines()
			.stream()
			.map(l -> new LineData(l.description(), l.quantity(), l.unitPrice(), l.discountPercent(), l.taxCodeId()))
			.toList());
		invoice.updateDraft(customer.getId(), invoice.getCurrency(), invoice.getIssueDate(), invoice.getDueDate(),
				invoice.getReference(), invoice.getNotes(), computed.lines(), computed.taxes(), computed.result());
		// Lines must reach the database while the invoice is still a draft; after that it refuses changes.
		entityManager.flush();

		OrganizationProfile seller = organizations.profile(member.organizationId());
		String number = nextNumber(member.organizationId(), seller.invoicePrefix());
		invoice.issue(number, json.writeValueAsString(seller), json.writeValueAsString(buyerOf(customer)),
				member.userId());
		entityManager.flush();

		Map<String, Object> details = new LinkedHashMap<>();
		details.put("number", number);
		details.put("customer", customer.getDisplayName());
		details.put("total", invoice.getTotal().toPlainString());
		details.put("currency", invoice.getCurrency());
		audit.record(member.organizationId(), member.userId(), "invoice.issued", "invoice", id, details);
		return view(member, invoice);
	}

	@Transactional
	InvoiceView voidInvoice(CurrentMember member, UUID id, String reason) {
		member.require(Permission.VOID_INVOICES);
		Invoice invoice = lockVisible(member, id);
		if (invoice.getStatus() != Invoice.Status.ISSUED) {
			throw ApiException.conflict("not_issued", "Only issued invoices can be voided.");
		}
		if (invoice.hasSettlements()) {
			throw ApiException.conflict("has_settlements",
					"Payments or credit notes are recorded against this invoice. Reverse the payments, or issue a credit note for the rest, instead of voiding.");
		}
		invoice.voidIt(reason.strip(), member.userId());
		entityManager.flush();
		audit.record(member.organizationId(), member.userId(), "invoice.voided", "invoice", id,
				Map.of("number", invoice.getNumber(), "reason", invoice.getVoidReason()));
		return view(member, invoice);
	}

	@Transactional
	InvoiceView writeOff(CurrentMember member, UUID id, String reason) {
		member.require(Permission.VOID_INVOICES);
		Invoice invoice = lockVisible(member, id);
		if (invoice.getStatus() != Invoice.Status.ISSUED || invoice.balance().signum() == 0) {
			throw ApiException.conflict("not_issued", "Only issued invoices with money owed can be written off.");
		}
		BigDecimal amount = invoice.balance();
		invoice.writeOff(amount, reason.strip(), member.userId());
		entityManager.flush();
		audit.record(member.organizationId(), member.userId(), "invoice.written_off", "invoice", id,
				Map.of("number", invoice.getNumber(), "amount", amount.toPlainString(), "currency",
						invoice.getCurrency(), "reason", invoice.getWriteOffReason()));
		return view(member, invoice);
	}

	/**
	 * Emails the invoice with a link where the customer can see it and download the PDF. The
	 * email is queued in this transaction and delivered (or captured locally) afterwards.
	 */
	@Transactional
	InvoiceView send(CurrentMember member, UUID id, InvoiceDtos.SendRequest body) {
		member.require(Permission.ISSUE_INVOICES);
		Invoice invoice = find(member, id);
		if (invoice.getStatus() != Invoice.Status.ISSUED) {
			throw ApiException.conflict("not_issued", "Only issued invoices can be sent.");
		}
		OrganizationProfile seller = json.readValue(invoice.getSellerSnapshot(), OrganizationProfile.class);
		PortalLinks.Link link = portalLinks.create(member.organizationId(), id, member.userId());
		String to = body.to().strip();
		String amount = invoice.getCurrency() + " " + InvoicePdf.amount(invoice.balance(),
				InvoiceCalculator.minorUnits(invoice.getCurrency()));
		StringBuilder text = new StringBuilder("Hello,\n\n");
		if (body.message() != null && !body.message().isBlank()) {
			text.append(body.message().strip()).append("\n\n");
		}
		text.append("Please find invoice ").append(invoice.getNumber()).append(" from ").append(seller.name())
			.append(" for ").append(amount).append(", due on ")
			.append(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH).format(invoice.getDueDate()))
			.append(".\n\nView and download it here (the link works for 60 days):\n\n")
			.append(link.url())
			.append("\n\nThank you,\n")
			.append(seller.name())
			.append('\n');
		mail.enqueue(member.organizationId(), id, "invoice", to,
				"Invoice " + invoice.getNumber() + " from " + seller.name(), text.toString());
		audit.record(member.organizationId(), member.userId(), "invoice.sent", "invoice", id,
				Map.of("number", invoice.getNumber(), "to", to));
		return view(member, invoice);
	}

	/** A link to copy and share by other means, such as a chat message. */
	@Transactional
	PortalLinks.Link createLink(CurrentMember member, UUID id) {
		member.require(Permission.ISSUE_INVOICES);
		Invoice invoice = find(member, id);
		if (invoice.getStatus() == Invoice.Status.DRAFT) {
			throw ApiException.conflict("not_issued", "Drafts can’t be shared. Issue the invoice first.");
		}
		PortalLinks.Link link = portalLinks.create(member.organizationId(), id, member.userId());
		audit.record(member.organizationId(), member.userId(), "invoice.link_created", "invoice", id,
				Map.of("number", invoice.getNumber()));
		return link;
	}

	@Transactional
	int revokeLinks(CurrentMember member, UUID id) {
		member.require(Permission.ISSUE_INVOICES);
		Invoice invoice = find(member, id);
		int revoked = portalLinks.revokeAll(member.organizationId(), id);
		audit.record(member.organizationId(), member.userId(), "invoice.links_revoked", "invoice", id,
				Map.of("number", String.valueOf(invoice.getNumber()), "count", revoked));
		return revoked;
	}

	/**
	 * Reduces what is owed, for example after agreeing a discount on a disputed invoice. With no
	 * amount, credits everything still owed.
	 */
	@Transactional
	InvoiceView creditNote(CurrentMember member, UUID id, InvoiceDtos.CreditNoteRequest body) {
		member.require(Permission.VOID_INVOICES);
		Invoice invoice = lockVisible(member, id);
		if (invoice.getStatus() != Invoice.Status.ISSUED || invoice.balance().signum() == 0) {
			throw ApiException.conflict("not_owed", "Credit notes can only reduce what is still owed on an issued invoice.");
		}
		BigDecimal amount = body.amount() == null ? invoice.balance() : body.amount().setScale(4);
		int places = InvoiceCalculator.minorUnits(invoice.getCurrency());
		if (amount.stripTrailingZeros().scale() > places) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "too_many_decimals", "amount",
					invoice.getCurrency() + " amounts have at most " + places + " decimal places.");
		}
		if (amount.compareTo(invoice.balance()) > 0) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "more_than_owed", "amount",
					"That is more than the " + money(invoice.balance(), invoice).toPlainString() + " still owed.");
		}
		invoice.applyCredit(amount);
		String number = nextNumber("credit_note_number_sequence", member.organizationId(), "CN-");
		CreditNote note = creditNotes.save(new CreditNote(member.organizationId(), id, number, invoice.getCurrency(),
				amount, body.reason().strip(), member.userId()));
		entityManager.flush();
		audit.record(member.organizationId(), member.userId(), "invoice.credited", "invoice", id,
				Map.of("number", invoice.getNumber(), "creditNote", note.getNumber(), "amount",
						money(amount, invoice).toPlainString(), "currency", invoice.getCurrency(), "reason",
						body.reason().strip()));
		return view(member, invoice);
	}

	/**
	 * Takes the next number from the organisation's counter. The counter row stays locked until
	 * this transaction ends, so concurrent issues wait their turn, and a rollback gives the
	 * number back.
	 */
	private String nextNumber(UUID organizationId, String prefix) {
		return nextNumber("invoice_number_sequence", organizationId, prefix);
	}

	/** {@code table} is one of our own counter tables, never user input. */
	private String nextNumber(String table, UUID organizationId, String prefix) {
		long value = jdbc.sql("""
				INSERT INTO %1$s (organization_id, next_value) VALUES (:org, 2)
				ON CONFLICT (organization_id) DO UPDATE SET next_value = %1$s.next_value + 1
				RETURNING next_value - 1
				""".formatted(table)).param("org", organizationId).query(Long.class).single();
		return prefix + String.format(Locale.ROOT, "%05d", value);
	}

	// ---- Shared ----

	/**
	 * Locks the invoice first and checks visibility afterwards. Loading it before locking could
	 * leave an older copy in memory than the one the lock returns when another change lands in
	 * between, which fails the request.
	 */
	Invoice lockVisible(CurrentMember member, UUID id) {
		Invoice invoice = invoices.lock(id, member.organizationId()).orElseThrow(() -> ApiException.notFound("Invoice"));
		requireVisible(member, invoice);
		return invoice;
	}

	void requireVisible(CurrentMember member, Invoice invoice) {
		customers.findVisible(member, invoice.getCustomerId()).orElseThrow(() -> ApiException.notFound("Invoice"));
	}

	Invoice find(CurrentMember member, UUID id) {
		Invoice invoice = invoices.findByIdAndOrganizationId(id, member.organizationId())
			.orElseThrow(() -> ApiException.notFound("Invoice"));
		customers.findVisible(member, invoice.getCustomerId()).orElseThrow(() -> ApiException.notFound("Invoice"));
		return invoice;
	}

	private Customer visibleCustomer(CurrentMember member, UUID customerId) {
		return customers.findVisible(member, customerId)
			.orElseThrow(() -> ApiException.field(HttpStatus.BAD_REQUEST, "unknown_customer", "customerId",
					"Choose a customer from the list."));
	}

	private static void requireDraft(Invoice invoice) {
		if (invoice.getStatus() != Invoice.Status.DRAFT) {
			throw ApiException.conflict("not_draft",
					"This invoice has been issued and can’t be changed. Void it or issue a credit note instead.");
		}
	}

	private record LineData(String description, BigDecimal quantity, BigDecimal unitPrice,
			BigDecimal discountPercent, UUID taxCodeId) {
	}

	private record Computed(List<Invoice.Line> lines, List<Invoice.LineTax> taxes, InvoiceCalculator.Result result) {
	}

	private Computed compute(CurrentMember member, String currency, List<LineData> data) {
		Set<UUID> ids = data.stream().map(LineData::taxCodeId).filter(Objects::nonNull).collect(Collectors.toSet());
		Map<UUID, TaxCode> codes = taxCodes.find(member.organizationId(), ids);
		List<InvoiceCalculator.LineInput> inputs = new ArrayList<>();
		for (int i = 0; i < data.size(); i++) {
			LineData line = data.get(i);
			TaxCode code = null;
			if (line.taxCodeId() != null) {
				code = codes.get(line.taxCodeId());
				if (code == null || code.isArchived()) {
					throw ApiException.field(HttpStatus.BAD_REQUEST, "invalid_tax_code", "lines[" + i + "].taxCodeId",
							code == null ? "Choose a tax code from the list."
									: "The tax code " + code.getName() + " is archived. Choose another.");
				}
			}
			inputs.add(new InvoiceCalculator.LineInput(line.quantity(), line.unitPrice(), line.discountPercent(),
					parts(code)));
		}
		InvoiceCalculator.Result result = InvoiceCalculator.calculate(currency, inputs);

		List<Invoice.Line> lines = new ArrayList<>();
		List<Invoice.LineTax> taxes = new ArrayList<>();
		for (int i = 0; i < data.size(); i++) {
			LineData line = data.get(i);
			var r = result.lines().get(i);
			TaxCode code = line.taxCodeId() == null ? null : codes.get(line.taxCodeId());
			BigDecimal percent = line.discountPercent() == null ? BigDecimal.ZERO : line.discountPercent();
			lines.add(new Invoice.Line(line.description(), scale4(line.quantity()), scale4(line.unitPrice()),
					scale4(percent), line.taxCodeId(), code == null ? null : code.getName(), scale4(r.gross()),
					scale4(r.discount()), scale4(r.net()), scale4(r.tax()), scale4(r.total())));
			for (var t : r.taxes()) {
				taxes.add(new Invoice.LineTax(i, t.name(), scale4(t.rate()), scale4(t.amount())));
			}
		}
		return new Computed(lines, taxes, result);
	}

	/** Stored values use 4 decimal places, so a saved and a recalculated line compare equal. */
	private static BigDecimal scale4(BigDecimal value) {
		return value.setScale(4);
	}

	private static List<InvoiceCalculator.TaxPart> parts(TaxCode code) {
		return code == null ? List.of()
				: code.getComponents().stream().map(c -> new InvoiceCalculator.TaxPart(c.name(), c.rate())).toList();
	}

	private static List<SummaryView> summary(List<InvoiceCalculator.TaxSummary> summary) {
		return summary.stream().map(s -> new SummaryView(s.name(), s.rate(), s.taxableAmount(), s.amount())).toList();
	}

	private static BuyerSnapshot buyerOf(Customer customer) {
		Customer.Details d = customer.details();
		String email = d.contacts()
			.stream()
			.filter(c -> c.billing() && c.email() != null)
			.map(Customer.Contact::email)
			.findFirst()
			.orElse(d.email());
		return new BuyerSnapshot(d.displayName(), d.legalName(), d.taxNumber(), email, d.phone(), d.addressLine1(),
				d.addressLine2(), d.city(), d.region(), d.postalCode(), d.countryCode());
	}

	/**
	 * DRAFT, ISSUED, PARTIALLY_PAID, OVERDUE, PAID, VOID or WRITTEN_OFF. Only DRAFT, ISSUED, VOID
	 * and WRITTEN_OFF are stored; the others are worked out, so they can never be out of date.
	 */
	static String displayStatus(Invoice i, LocalDate today) {
		return switch (i.getStatus()) {
			case DRAFT, VOID, WRITTEN_OFF -> i.getStatus().name();
			case ISSUED -> i.balance().signum() == 0 ? "PAID"
					: i.getDueDate().isBefore(today) ? "OVERDUE" : i.hasSettlements() ? "PARTIALLY_PAID" : "ISSUED";
		};
	}

	InvoiceView view(CurrentMember member, Invoice i) {
		LocalDate today = organizations.today(member.organizationId());
		boolean draft = i.getStatus() == Invoice.Status.DRAFT;
		Party seller;
		Party buyer;
		if (draft) {
			seller = party(organizations.profile(member.organizationId()));
			Customer customer = customers.findVisible(member, i.getCustomerId()).orElseThrow();
			buyer = party(buyerOf(customer));
		}
		else {
			seller = party(json.readValue(i.getSellerSnapshot(), OrganizationProfile.class));
			buyer = party(json.readValue(i.getBuyerSnapshot(), BuyerSnapshot.class));
		}
		boolean live = i.getStatus() == Invoice.Status.ISSUED;
		boolean owed = live && i.balance().signum() > 0;
		Actions actions = new Actions(draft && member.can(Permission.EDIT_DRAFT_INVOICES),
				draft && member.can(Permission.ISSUE_INVOICES),
				live && !i.hasSettlements() && member.can(Permission.VOID_INVOICES),
				owed && member.can(Permission.VOID_INVOICES), owed && member.can(Permission.RECORD_PAYMENTS),
				owed && member.can(Permission.VOID_INVOICES), live && member.can(Permission.ISSUE_INVOICES));
		List<InvoiceDtos.Delivery> deliveries = draft ? List.of()
				: mail.forInvoice(i.getOrganizationId(), i.getId())
					.stream()
					.map(m -> new InvoiceDtos.Delivery(m.kind(), m.to(), m.status(), m.createdAt(), m.sentAt()))
					.toList();
		return build(i, today, seller, buyer, actions, deliveries);
	}

	/**
	 * What a customer sees through their link: the issued invoice as it was sent, with no
	 * internal actions or email history.
	 */
	InvoiceView publicView(Invoice i) {
		if (i.getStatus() == Invoice.Status.DRAFT) {
			throw new IllegalStateException("Drafts are never shown to customers");
		}
		return build(i, organizations.today(i.getOrganizationId()),
				party(json.readValue(i.getSellerSnapshot(), OrganizationProfile.class)),
				party(json.readValue(i.getBuyerSnapshot(), BuyerSnapshot.class)),
				new Actions(false, false, false, false, false, false, false), List.of());
	}

	private InvoiceView build(Invoice i, LocalDate today, Party seller, Party buyer, Actions actions,
			List<InvoiceDtos.Delivery> deliveries) {
		boolean draft = i.getStatus() == Invoice.Status.DRAFT;
		List<Invoice.LineTax> taxes = i.getLineTaxes();
		List<LineView> lines = new ArrayList<>();
		List<Invoice.Line> stored = i.getLines();
		for (int n = 0; n < stored.size(); n++) {
			Invoice.Line l = stored.get(n);
			int index = n;
			lines.add(new LineView(l.description(), l.quantity(), l.unitPrice(), l.discountPercent(), l.taxCodeId(),
					l.taxCodeName(), money(l.gross(), i), money(l.discount(), i), money(l.net(), i),
					money(l.tax(), i), money(l.total(), i),
					taxes.stream()
						.filter(t -> t.lineIndex() == index)
						.map(t -> new TaxView(t.name(), t.rate(), money(t.amount(), i)))
						.toList()));
		}
		Map<String, SummaryView> summary = new LinkedHashMap<>();
		for (var t : taxes) {
			String key = t.name() + "|" + t.rate().stripTrailingZeros().toPlainString();
			BigDecimal taxable = stored.get(t.lineIndex()).net();
			SummaryView prev = summary.get(key);
			summary.put(key, prev == null ? new SummaryView(t.name(), t.rate(), money(taxable, i), money(t.amount(), i))
					: new SummaryView(t.name(), t.rate(), prev.taxableAmount().add(money(taxable, i)),
							prev.amount().add(money(t.amount(), i))));
		}

		return new InvoiceView(i.getId(), i.getNumber(), i.getStatus(), displayStatus(i, today),
				new CustomerRef(i.getCustomerId(), customerName(i)), i.getCurrency(), i.getIssueDate(),
				i.getDueDate(), i.getReference(), i.getNotes(), lines, money(i.getSubtotal(), i),
				money(i.getDiscountTotal(), i), List.copyOf(summary.values()), money(i.getTaxTotal(), i),
				money(i.getTotal(), i), money(i.getAmountPaid(), i), money(i.getAmountCredited(), i),
				money(i.balance(), i), paymentsOf(i), creditNotesOf(i), seller, buyer, i.getIssuedAt(), i.getVoidedAt(),
				i.getVoidReason(), i.getWrittenOffAt(),
				i.getWrittenOffAmount() == null ? null : money(i.getWrittenOffAmount(), i), i.getWriteOffReason(),
				i.getVersion(), actions, draft ? List.of() : deliveries);
	}

	private List<InvoiceDtos.PaymentLine> paymentsOf(Invoice i) {
		return jdbc.sql("""
				SELECT p.id, p.received_on, p.method, p.reference, a.amount, p.status
				FROM payment_allocation a JOIN payment p ON p.id = a.payment_id
				WHERE a.invoice_id = :invoice AND a.organization_id = :org
				ORDER BY p.received_on, a.created_at
				""")
			.param("invoice", i.getId())
			.param("org", i.getOrganizationId())
			.query((rs, n) -> new InvoiceDtos.PaymentLine(rs.getObject(1, UUID.class), rs.getObject(2, LocalDate.class),
					rs.getString(3), rs.getString(4), money(rs.getBigDecimal(5), i), "REVERSED".equals(rs.getString(6))))
			.list();
	}

	private List<InvoiceDtos.CreditNoteView> creditNotesOf(Invoice i) {
		return jdbc.sql("""
				SELECT id, number, amount, reason, issued_at FROM credit_note
				WHERE invoice_id = :invoice AND organization_id = :org ORDER BY issued_at
				""")
			.param("invoice", i.getId())
			.param("org", i.getOrganizationId())
			.query((rs, n) -> new InvoiceDtos.CreditNoteView(rs.getObject(1, UUID.class), rs.getString(2),
					money(rs.getBigDecimal(3), i), rs.getString(4), rs.getTimestamp(5).toInstant()))
			.list();
	}

	/** Amounts are stored with 4 decimals; shown with the currency's own number of places. */
	private static BigDecimal money(BigDecimal value, Invoice i) {
		return value.setScale(InvoiceCalculator.minorUnits(i.getCurrency()));
	}

	private static Party party(OrganizationProfile p) {
		return new Party(p.name(), p.legalName(), p.taxNumber(), p.email(), p.phone(),
				address(p.addressLine1(), p.addressLine2(), p.city(), p.region(), p.postalCode(), p.countryCode()));
	}

	private static Party party(BuyerSnapshot b) {
		return new Party(b.displayName(), b.legalName(), b.taxNumber(), b.email(), b.phone(),
				address(b.addressLine1(), b.addressLine2(), b.city(), b.region(), b.postalCode(), b.countryCode()));
	}

	private static List<String> address(String line1, String line2, String city, String region, String postalCode,
			String countryCode) {
		List<String> lines = new ArrayList<>();
		if (line1 != null) {
			lines.add(line1);
		}
		if (line2 != null) {
			lines.add(line2);
		}
		String place = String.join(" ", java.util.stream.Stream.of(city, region, postalCode)
			.filter(Objects::nonNull)
			.toList());
		if (!place.isBlank()) {
			lines.add(place);
		}
		if (countryCode != null) {
			lines.add(Locale.of("", countryCode).getDisplayCountry(Locale.ENGLISH));
		}
		return lines;
	}

	private String customerName(Invoice invoice) {
		return customerNames(invoice.getOrganizationId(), Set.of(invoice.getCustomerId())).get(invoice.getCustomerId());
	}

	private Map<UUID, String> customerNames(UUID organizationId, Set<UUID> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		Map<UUID, String> names = new java.util.HashMap<>();
		jdbc.sql("SELECT id, display_name FROM customer WHERE organization_id = :org AND id IN (:ids)")
			.param("org", organizationId)
			.param("ids", new HashSet<>(ids))
			.query((rs, n) -> names.put(rs.getObject(1, UUID.class), rs.getString(2)))
			.list();
		return names;
	}
}

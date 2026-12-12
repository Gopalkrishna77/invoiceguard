package com.invoiceguard.customer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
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
import com.invoiceguard.customer.CustomerController.AccountManager;
import com.invoiceguard.customer.CustomerController.ContactView;
import com.invoiceguard.customer.CustomerController.CustomerRequest;
import com.invoiceguard.customer.CustomerController.CustomerSummary;
import com.invoiceguard.customer.CustomerController.CustomerView;
import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.identity.Permission;
import com.invoiceguard.shared.ApiException;
import com.invoiceguard.shared.PageResponse;
import com.invoiceguard.shared.Text;

/**
 * Customer records. Visibility rule: roles with VIEW_ALL_CUSTOMERS see every customer in the
 * organisation; sales managers see only customers assigned to them. Anything outside a person's
 * view answers "not found", so its existence is not revealed.
 */
@Service
class CustomerService {

	private final CustomerRepository customers;
	private final JdbcClient jdbc;
	private final AuditLog audit;

	CustomerService(CustomerRepository customers, JdbcClient jdbc, AuditLog audit) {
		this.customers = customers;
		this.jdbc = jdbc;
		this.audit = audit;
	}

	@Transactional(readOnly = true)
	PageResponse<CustomerSummary> search(CurrentMember member, String query, boolean archived, String sort, int page,
			int size) {
		Sort order = "recent".equals(sort) ? Sort.by(Sort.Direction.DESC, "createdAt")
				: Sort.by(Sort.Order.asc("displayName").ignoreCase());
		var result = customers.search(member.organizationId(), archived, !seesAll(member), member.membershipId(),
				Text.likePattern(query), PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100), order));
		Map<UUID, String> managers = memberNames(member.organizationId(),
				result.getContent().stream().map(Customer::getAccountManagerId).filter(Objects::nonNull).toList());
		return PageResponse.of(result, c -> {
			Customer.Details d = c.details();
			return new CustomerSummary(c.getId(), d.displayName(), primaryEmail(d), d.city(), d.countryCode(),
					d.currency(), manager(c.getAccountManagerId(), managers), c.isArchived());
		});
	}

	@Transactional(readOnly = true)
	CustomerView get(CurrentMember member, UUID id) {
		return view(member, find(member, id));
	}

	@Transactional
	CustomerView create(CurrentMember member, CustomerRequest body) {
		member.require(Permission.EDIT_CUSTOMERS);
		Customer customer = new Customer(member.organizationId());
		// Someone who sees only their own customers must own what they create, or it would vanish from view.
		UUID manager = seesAll(member) ? checkedManager(member, body.accountManagerId()) : member.membershipId();
		customer.update(details(body, manager));
		customers.save(customer);
		audit.record(member.organizationId(), member.userId(), "customer.created", "customer", customer.getId(),
				Map.of("name", customer.getDisplayName()));
		return view(member, customer);
	}

	@Transactional
	CustomerView update(CurrentMember member, UUID id, CustomerRequest body) {
		member.require(Permission.EDIT_CUSTOMERS);
		Customer customer = find(member, id);
		UUID manager = seesAll(member) ? checkedManager(member, body.accountManagerId())
				: customer.getAccountManagerId();
		Customer.Details before = customer.details();
		Customer.Details after = details(body, manager);
		List<String> changed = changedFields(before, after);
		if (!changed.isEmpty()) {
			customer.update(after);
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("name", after.displayName());
			details.put("fields", changed);
			audit.record(member.organizationId(), member.userId(), "customer.updated", "customer", id, details);
		}
		return view(member, customer);
	}

	@Transactional
	CustomerView setArchived(CurrentMember member, UUID id, boolean archived) {
		member.require(Permission.EDIT_CUSTOMERS);
		Customer customer = find(member, id);
		if (customer.isArchived() != archived) {
			if (archived) {
				customer.archive();
			}
			else {
				customer.restore();
			}
			audit.record(member.organizationId(), member.userId(),
					archived ? "customer.archived" : "customer.restored", "customer", id,
					Map.of("name", customer.getDisplayName()));
		}
		return view(member, customer);
	}

	private Customer find(CurrentMember member, UUID id) {
		return customers.findByIdAndOrganizationId(id, member.organizationId())
			.filter(c -> seesAll(member) || member.membershipId().equals(c.getAccountManagerId()))
			.orElseThrow(() -> ApiException.notFound("Customer"));
	}

	private static boolean seesAll(CurrentMember member) {
		return member.can(Permission.VIEW_ALL_CUSTOMERS);
	}

	/** An account manager must be an active member of the same organisation. */
	private UUID checkedManager(CurrentMember member, UUID membershipId) {
		if (membershipId == null) {
			return null;
		}
		boolean active = jdbc.sql("""
				SELECT count(*) FROM membership WHERE id = :id AND organization_id = :org AND status = 'ACTIVE'
				""").param("id", membershipId).param("org", member.organizationId()).query(Integer.class).single() > 0;
		if (!active) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "invalid_account_manager", "accountManagerId",
					"Choose someone from your team.");
		}
		return membershipId;
	}

	private static Customer.Details details(CustomerRequest b, UUID accountManagerId) {
		List<Customer.Contact> contacts = new ArrayList<>();
		if (b.contacts() != null) {
			for (var c : b.contacts()) {
				contacts.add(new Customer.Contact(c.name().strip(), Text.clean(c.email()), Text.clean(c.phone()),
						Text.clean(c.jobTitle()), c.isBilling()));
			}
		}
		if (contacts.stream().filter(Customer.Contact::billing).count() > 1) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "several_billing_contacts", "contacts",
					"Choose only one billing contact.");
		}
		return new Customer.Details(b.displayName().strip(), Text.clean(b.legalName()), Text.clean(b.email()),
				Text.clean(b.phone()), Text.clean(b.taxNumber()), Text.clean(b.addressLine1()),
				Text.clean(b.addressLine2()), Text.clean(b.city()), Text.clean(b.region()), Text.clean(b.postalCode()),
				Text.clean(b.countryCode()), b.currency(), b.paymentTermsDays(), Text.clean(b.notes()),
				accountManagerId, contacts);
	}

	private CustomerView view(CurrentMember member, Customer c) {
		Customer.Details d = c.details();
		Map<UUID, String> managers = memberNames(member.organizationId(),
				d.accountManagerId() == null ? List.of() : List.of(d.accountManagerId()));
		int defaultTerms = jdbc.sql("SELECT payment_terms_days FROM organization WHERE id = :org")
			.param("org", member.organizationId())
			.query(Integer.class)
			.single();
		boolean editable = member.can(Permission.EDIT_CUSTOMERS);
		return new CustomerView(c.getId(), d.displayName(), d.legalName(), d.email(), d.phone(), d.taxNumber(),
				d.addressLine1(), d.addressLine2(), d.city(), d.region(), d.postalCode(), d.countryCode(),
				d.currency(), d.paymentTermsDays(),
				d.paymentTermsDays() == null ? defaultTerms : d.paymentTermsDays(), d.notes(),
				manager(d.accountManagerId(), managers),
				d.contacts()
					.stream()
					.map(x -> new ContactView(x.name(), x.email(), x.phone(), x.jobTitle(), x.billing()))
					.toList(),
				c.isArchived(), editable, account(member, c), c.getCreatedAt(), c.getUpdatedAt());
	}

	private CustomerController.Account account(CurrentMember member, Customer c) {
		int places = com.invoiceguard.invoice.InvoiceCalculator.minorUnits(c.details().currency());
		var today = java.time.LocalDate.now(java.time.ZoneId.of(jdbc
			.sql("SELECT time_zone FROM organization WHERE id = :org")
			.param("org", member.organizationId())
			.query(String.class)
			.single()));
		return jdbc.sql("""
				SELECT coalesce(sum(total - amount_paid - amount_credited), 0) AS outstanding,
				       coalesce(sum(total - amount_paid - amount_credited) FILTER (WHERE due_date < :today), 0) AS overdue,
				       count(*) FILTER (WHERE total - amount_paid - amount_credited > 0) AS open_invoices,
				       (SELECT coalesce(sum(unallocated), 0) FROM payment
				        WHERE organization_id = :org AND customer_id = :customer AND status = 'RECORDED') AS credit
				FROM invoice
				WHERE organization_id = :org AND customer_id = :customer AND status = 'ISSUED'
				""")
			.param("org", member.organizationId())
			.param("customer", c.getId())
			.param("today", today)
			.query((rs, n) -> new CustomerController.Account(rs.getBigDecimal("outstanding").setScale(places),
					rs.getBigDecimal("overdue").setScale(places), rs.getBigDecimal("credit").setScale(places),
					rs.getInt("open_invoices")))
			.single();
	}

	private Map<UUID, String> memberNames(UUID organizationId, Collection<UUID> membershipIds) {
		Set<UUID> ids = Set.copyOf(membershipIds);
		if (ids.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql("""
				SELECT m.id, u.full_name FROM membership m JOIN app_user u ON u.id = m.user_id
				WHERE m.organization_id = :org AND m.id IN (:ids)
				""")
			.param("org", organizationId)
			.param("ids", ids)
			.query((rs, n) -> Map.entry(rs.getObject(1, UUID.class), rs.getString(2)))
			.list()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

	private static AccountManager manager(UUID id, Map<UUID, String> names) {
		return id == null ? null : new AccountManager(id, names.getOrDefault(id, "Former member"));
	}

	/** The address invoices should go to: the billing contact's, else the customer's own. */
	private static String primaryEmail(Customer.Details d) {
		return d.contacts()
			.stream()
			.filter(c -> c.billing() && c.email() != null)
			.map(Customer.Contact::email)
			.findFirst()
			.orElse(d.email());
	}

	private static List<String> changedFields(Customer.Details before, Customer.Details after) {
		List<String> changed = new ArrayList<>();
		for (var component : Customer.Details.class.getRecordComponents()) {
			try {
				if (!Objects.equals(component.getAccessor().invoke(before), component.getAccessor().invoke(after))) {
					changed.add(component.getName());
				}
			}
			catch (ReflectiveOperationException ex) {
				throw new IllegalStateException(ex);
			}
		}
		return changed;
	}
}

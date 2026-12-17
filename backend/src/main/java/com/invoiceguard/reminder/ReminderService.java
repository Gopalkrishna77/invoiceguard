package com.invoiceguard.reminder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.invoiceguard.audit.AuditLog;
import com.invoiceguard.customer.Customers;
import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.identity.Organizations;
import com.invoiceguard.identity.Permission;
import com.invoiceguard.invoice.InvoiceCalculator;
import com.invoiceguard.invoice.PortalLinks;
import com.invoiceguard.mail.MailOutbox;
import com.invoiceguard.shared.ApiException;

/**
 * Payment reminders. A daily job looks at every invoice still owed and, when one of the
 * organisation's reminder days has arrived, creates a reminder. Depending on the organisation's
 * setting it is sent at once or waits in the work queue for someone to send or skip.
 *
 * <p>Rules that keep reminders polite and correct:
 * <ul>
 * <li>Each reminder exists once (a unique key), so running the job twice changes nothing.</li>
 * <li>After a missed day, only the latest due reminder is created, not a burst of old ones.</li>
 * <li>Invoices that are paid, credited, voided or written off get no reminders, and any waiting
 * ones are cancelled.</li>
 * </ul>
 */
@Service
class ReminderService {

	static final List<Integer> SUGGESTED_SCHEDULE = List.of(-3, 1, 7, 14, 30);
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

	record Rule(int offsetDays, boolean enabled) {
	}

	record Settings(boolean autoSend, List<Rule> rules, List<Integer> suggested) {
	}

	record Pending(UUID id, UUID invoiceId, String number, String customer, String email, String currency,
			BigDecimal balance, LocalDate dueDate, long daysOverdue, int offsetDays, LocalDate scheduledFor,
			String subject, String body) {
	}

	record Overdue(UUID invoiceId, String number, UUID customerId, String customer, String currency,
			BigDecimal balance, LocalDate dueDate, long daysOverdue, java.time.Instant lastReminderAt) {
	}

	record WorkQueue(List<Pending> pending, List<Overdue> overdue, boolean canSend) {
	}

	/** One owed invoice, as the reminder logic needs it. */
	private record Owed(UUID id, UUID organizationId, UUID customerId, String number, String customer,
			String email, String currency, BigDecimal balance, LocalDate issueDate, LocalDate dueDate,
			String seller) {
	}

	private final JdbcClient jdbc;
	private final Organizations organizations;
	private final MailOutbox mail;
	private final PortalLinks links;
	private final AuditLog audit;
	private final TransactionTemplate transactions;

	ReminderService(JdbcClient jdbc, Organizations organizations, MailOutbox mail, PortalLinks links, AuditLog audit,
			TransactionTemplate transactions) {
		this.jdbc = jdbc;
		this.organizations = organizations;
		this.mail = mail;
		this.links = links;
		this.audit = audit;
		this.transactions = transactions;
	}

	// ---- Settings ----

	@Transactional(readOnly = true)
	Settings settings(CurrentMember member) {
		return new Settings(autoSend(member.organizationId()), rules(member.organizationId()), SUGGESTED_SCHEDULE);
	}

	@Transactional
	Settings saveSettings(CurrentMember member, boolean autoSend, List<Rule> rules) {
		member.require(Permission.MANAGE_REMINDER_RULES);
		if (rules.stream().map(Rule::offsetDays).distinct().count() != rules.size()) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "duplicate_day", "rules",
					"Each reminder day can appear only once.");
		}
		jdbc.sql("DELETE FROM reminder_rule WHERE organization_id = :org").param("org", member.organizationId()).update();
		for (Rule rule : rules) {
			jdbc.sql("""
					INSERT INTO reminder_rule (id, organization_id, offset_days, enabled, created_at)
					VALUES (:id, :org, :offset, :enabled, now())
					""")
				.param("id", UUID.randomUUID())
				.param("org", member.organizationId())
				.param("offset", rule.offsetDays())
				.param("enabled", rule.enabled())
				.update();
		}
		jdbc.sql("UPDATE organization SET reminders_auto_send = :auto WHERE id = :org")
			.param("auto", autoSend)
			.param("org", member.organizationId())
			.update();
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("autoSend", autoSend);
		details.put("days", rules.stream().filter(Rule::enabled).map(Rule::offsetDays).sorted().toList());
		audit.record(member.organizationId(), member.userId(), "reminders.updated", "organization",
				member.organizationId(), details);
		return settings(member);
	}

	// ---- The daily job ----

	/**
	 * Creates the reminders that are due today in every organisation. Safe to run any number of
	 * times a day. Each organisation runs in its own transaction, so one failing doesn't stop the
	 * others. Returns how many reminders were created.
	 */
	int runDaily() {
		List<UUID> organizationIds = jdbc
			.sql("SELECT DISTINCT organization_id FROM reminder_rule WHERE enabled")
			.query(UUID.class)
			.list();
		int created = 0;
		for (UUID org : organizationIds) {
			Integer count = transactions.execute(status -> runFor(org));
			created += count == null ? 0 : count;
		}
		// Also tidy organisations whose rules were all switched off since.
		transactions.executeWithoutResult(status -> cancelSettled(null));
		return created;
	}

	/** Creates the reminders due today in one organisation. Callers supply the transaction. */
	int runFor(UUID organizationId) {
		LocalDate today = organizations.today(organizationId);
		List<Integer> offsets = rules(organizationId).stream().filter(Rule::enabled).map(Rule::offsetDays).toList();
		boolean autoSend = autoSend(organizationId);
		int created = 0;
		for (Owed invoice : owed(organizationId, null, false)) {
			// The latest reminder day that has arrived, and not before the invoice existed.
			Optional<Integer> due = offsets.stream()
				.filter(o -> !invoice.dueDate().plusDays(o).isAfter(today))
				.filter(o -> !invoice.dueDate().plusDays(o).isBefore(invoice.issueDate()))
				.max(Integer::compare);
			if (due.isEmpty()) {
				continue;
			}
			LocalDate scheduledFor = invoice.dueDate().plusDays(due.get());
			Optional<UUID> reminder = jdbc.sql("""
					INSERT INTO reminder (id, organization_id, invoice_id, offset_days, scheduled_for, status, created_at)
					VALUES (:id, :org, :invoice, :offset, :scheduled, 'PENDING', now())
					ON CONFLICT (invoice_id, offset_days, scheduled_for) DO NOTHING
					RETURNING id
					""")
				.param("id", UUID.randomUUID())
				.param("org", organizationId)
				.param("invoice", invoice.id())
				.param("offset", due.get())
				.param("scheduled", scheduledFor)
				.query(UUID.class)
				.optional();
			if (reminder.isEmpty()) {
				continue;
			}
			created++;
			// An older reminder still waiting is now out of date.
			jdbc.sql("""
					UPDATE reminder SET status = 'SKIPPED', note = 'A later reminder replaced it', decided_at = now()
					WHERE invoice_id = :invoice AND status = 'PENDING' AND id <> :id
					""").param("invoice", invoice.id()).param("id", reminder.get()).update();
			if (autoSend) {
				if (invoice.email() == null) {
					decide(reminder.get(), "SKIPPED", null, null, "The customer has no email address");
				}
				else {
					deliver(reminder.get(), invoice, due.get(), today, null);
				}
			}
		}
		cancelSettled(organizationId);
		return created;
	}

	/** Waiting reminders for invoices that are no longer owed are cancelled. */
	private void cancelSettled(UUID organizationId) {
		jdbc.sql("""
				UPDATE reminder r SET status = 'CANCELLED', note = 'The invoice no longer needs chasing', decided_at = now()
				FROM invoice i
				WHERE r.invoice_id = i.id AND r.status = 'PENDING'
				  AND (CAST(:org AS uuid) IS NULL OR r.organization_id = :org)
				  AND (i.status <> 'ISSUED' OR i.total - i.amount_paid - i.amount_credited <= 0)
				""").param("org", organizationId).update();
	}

	// ---- The work queue ----

	@Transactional
	WorkQueue workQueue(CurrentMember member) {
		if (!member.can(Permission.SEND_REMINDERS) && !member.can(Permission.VIEW_REPORTS)) {
			throw ApiException.forbidden();
		}
		cancelSettled(member.organizationId());
		LocalDate today = organizations.today(member.organizationId());
		boolean onlyMine = !Customers.seesAll(member);
		Map<UUID, Owed> owed = new LinkedHashMap<>();
		for (Owed o : owed(member.organizationId(), onlyMine ? member.membershipId() : null, onlyMine)) {
			owed.put(o.id(), o);
		}

		List<Pending> pending = new ArrayList<>();
		jdbc.sql("""
				SELECT id, invoice_id, offset_days, scheduled_for FROM reminder
				WHERE organization_id = :org AND status = 'PENDING' ORDER BY scheduled_for
				""")
			.param("org", member.organizationId())
			.query((rs, n) -> {
				Owed invoice = owed.get(rs.getObject("invoice_id", UUID.class));
				if (invoice != null) {
					int offset = rs.getInt("offset_days");
					Email email = compose(invoice, offset, today, "(a link is added when sent)");
					pending.add(new Pending(rs.getObject("id", UUID.class), invoice.id(), invoice.number(),
							invoice.customer(), invoice.email(), invoice.currency(), money(invoice), invoice.dueDate(),
							Math.max(0, ChronoUnit.DAYS.between(invoice.dueDate(), today)), offset,
							rs.getObject("scheduled_for", LocalDate.class), email.subject(), email.body()));
				}
				return null;
			})
			.list();

		Map<UUID, java.time.Instant> lastSent = new LinkedHashMap<>();
		jdbc.sql("""
				SELECT invoice_id, max(decided_at) FROM reminder
				WHERE organization_id = :org AND status = 'SENT' GROUP BY invoice_id
				""")
			.param("org", member.organizationId())
			.query((rs, n) -> lastSent.put(rs.getObject(1, UUID.class),
					rs.getTimestamp(2) == null ? null : rs.getTimestamp(2).toInstant()))
			.list();
		List<Overdue> overdue = owed.values()
			.stream()
			.filter(o -> o.dueDate().isBefore(today))
			.sorted((a, b) -> a.dueDate().compareTo(b.dueDate()))
			.map(o -> new Overdue(o.id(), o.number(), o.customerId(), o.customer(), o.currency(), money(o), o.dueDate(),
					ChronoUnit.DAYS.between(o.dueDate(), today), lastSent.get(o.id())))
			.toList();
		return new WorkQueue(pending, overdue, member.can(Permission.SEND_REMINDERS));
	}

	@Transactional
	void send(CurrentMember member, UUID reminderId) {
		member.require(Permission.SEND_REMINDERS);
		var row = lockPending(member, reminderId);
		Owed invoice = row.invoice();
		if (invoice.email() == null) {
			throw ApiException.badRequest("no_email",
					"This customer has no email address. Add one on the customer’s page first.");
		}
		deliver(reminderId, invoice, row.offset(), organizations.today(member.organizationId()), member.userId());
	}

	@Transactional
	void skip(CurrentMember member, UUID reminderId, String note) {
		member.require(Permission.SEND_REMINDERS);
		var row = lockPending(member, reminderId);
		decide(reminderId, "SKIPPED", null, member.userId(), note == null || note.isBlank() ? null : note.strip());
		audit.record(member.organizationId(), member.userId(), "reminder.skipped", "invoice", row.invoice().id(),
				Map.of("number", row.invoice().number()));
	}

	private record PendingRow(Owed invoice, int offset) {
	}

	private PendingRow lockPending(CurrentMember member, UUID reminderId) {
		var reminder = jdbc.sql("""
				SELECT invoice_id, offset_days FROM reminder
				WHERE id = :id AND organization_id = :org AND status = 'PENDING' FOR UPDATE
				""")
			.param("id", reminderId)
			.param("org", member.organizationId())
			.query((rs, n) -> new Object[] { rs.getObject(1, UUID.class), rs.getInt(2) })
			.optional()
			.orElseThrow(() -> ApiException.notFound("Reminder"));
		boolean onlyMine = !Customers.seesAll(member);
		Owed invoice = owed(member.organizationId(), onlyMine ? member.membershipId() : null, onlyMine).stream()
			.filter(o -> o.id().equals(reminder[0]))
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Reminder"));
		return new PendingRow(invoice, (int) reminder[1]);
	}

	private void deliver(UUID reminderId, Owed invoice, int offset, LocalDate today, UUID userId) {
		PortalLinks.Link link = links.create(invoice.organizationId(), invoice.id(), userId);
		Email email = compose(invoice, offset, today, link.url());
		UUID messageId = mail.enqueue(invoice.organizationId(), invoice.id(), "reminder", invoice.email(),
				email.subject(), email.body());
		decide(reminderId, "SENT", messageId, userId, null);
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("number", invoice.number());
		details.put("to", invoice.email());
		details.put("automatic", userId == null);
		audit.record(invoice.organizationId(), userId, "reminder.sent", "invoice", invoice.id(), details);
	}

	private void decide(UUID reminderId, String status, UUID messageId, UUID userId, String note) {
		jdbc.sql("""
				UPDATE reminder SET status = :status, email_message_id = :message, decided_by = :user,
				       decided_at = now(), note = :note
				WHERE id = :id
				""")
			.param("id", reminderId)
			.param("status", status)
			.param("message", messageId)
			.param("user", userId)
			.param("note", note)
			.update();
	}

	private record Email(String subject, String body) {
	}

	private static Email compose(Owed invoice, int offset, LocalDate today, String link) {
		long late = ChronoUnit.DAYS.between(invoice.dueDate(), today);
		String amount = InvoiceCalculator.display(invoice.balance(), invoice.currency());
		String when = late > 0 ? "was due on " + DATE.format(invoice.dueDate()) + " and is " + late
				+ (late == 1 ? " day" : " days") + " overdue"
				: late == 0 ? "is due today" : "is due on " + DATE.format(invoice.dueDate());
		String subject = late > 0 ? "Overdue: invoice " + invoice.number() + " from " + invoice.seller()
				: "Reminder: invoice " + invoice.number() + " from " + invoice.seller();
		String body = """
				Hello %s,

				This is a friendly reminder that invoice %s for %s %s.

				You can see the invoice and download it here:

				%s

				If you have already paid, thank you, and please ignore this message.

				%s
				""".formatted(invoice.customer(), invoice.number(), amount, when, link, invoice.seller());
		return new Email(subject, body);
	}

	private static BigDecimal money(Owed invoice) {
		return invoice.balance().setScale(InvoiceCalculator.minorUnits(invoice.currency()));
	}

	private List<Owed> owed(UUID organizationId, UUID managerId, boolean onlyMine) {
		return jdbc.sql("""
				SELECT i.id, i.organization_id, i.customer_id, i.number, c.display_name, i.currency,
				       i.total - i.amount_paid - i.amount_credited AS balance, i.issue_date, i.due_date,
				       coalesce((SELECT cc.email FROM customer_contact cc
				                 WHERE cc.customer_id = c.id AND cc.is_billing AND cc.email IS NOT NULL LIMIT 1),
				                c.email) AS email,
				       o.name AS seller
				FROM invoice i
				JOIN customer c ON c.id = i.customer_id
				JOIN organization o ON o.id = i.organization_id
				WHERE i.organization_id = :org AND i.status = 'ISSUED'
				  AND i.total - i.amount_paid - i.amount_credited > 0
				  AND (:onlyMine = false OR c.account_manager_id = :manager)
				ORDER BY i.due_date, i.number
				""")
			.param("org", organizationId)
			.param("onlyMine", onlyMine)
			.param("manager", managerId == null ? new UUID(0, 0) : managerId)
			.query((rs, n) -> new Owed(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
					rs.getObject("customer_id", UUID.class), rs.getString("number"), rs.getString("display_name"),
					rs.getString("email"), rs.getString("currency"), rs.getBigDecimal("balance"),
					rs.getObject("issue_date", LocalDate.class), rs.getObject("due_date", LocalDate.class),
					rs.getString("seller")))
			.list();
	}

	private List<Rule> rules(UUID organizationId) {
		return jdbc.sql("SELECT offset_days, enabled FROM reminder_rule WHERE organization_id = :org ORDER BY offset_days")
			.param("org", organizationId)
			.query((rs, n) -> new Rule(rs.getInt(1), rs.getBoolean(2)))
			.list();
	}

	private boolean autoSend(UUID organizationId) {
		return jdbc.sql("SELECT reminders_auto_send FROM organization WHERE id = :org")
			.param("org", organizationId)
			.query(Boolean.class)
			.single();
	}
}

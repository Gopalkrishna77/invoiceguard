package com.invoiceguard.mail;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;

/**
 * Saves outgoing email in the same transaction as the action that caused it, so an action and
 * its email are kept or lost together. {@link MailDispatcher} then delivers it. With no live
 * provider, messages are captured and shown in the local development mailbox instead.
 */
@Service
public class MailOutbox {

	public record Message(UUID id, String kind, String to, String subject, String body, String status,
			Instant createdAt, Instant sentAt, int attempts, String lastError) {
	}

	private final JdbcClient jdbc;
	private final EntityManager entityManager;
	private final EmailSender sender;

	MailOutbox(JdbcClient jdbc, EntityManager entityManager, EmailSender sender) {
		this.jdbc = jdbc;
		this.entityManager = entityManager;
		this.sender = sender;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public UUID capture(UUID organizationId, String kind, String to, String subject, String body) {
		return enqueue(organizationId, null, kind, to, subject, body);
	}

	/** Queues an email, optionally linked to the invoice it is about. Returns its ID. */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID enqueue(UUID organizationId, UUID invoiceId, String kind, String to, String subject, String body) {
		entityManager.flush();
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO email_message (id, organization_id, invoice_id, kind, to_address, subject, body_text,
				                           status, created_at, next_attempt_at)
				VALUES (:id, :org, :invoice, :kind, :to, :subject, :body, :status, now(), now())
				""")
			.param("id", id)
			.param("org", organizationId)
			.param("invoice", invoiceId)
			.param("kind", kind)
			.param("to", to)
			.param("subject", subject)
			.param("body", body)
			.param("status", sender.live() && !inDemo(organizationId) ? "PENDING" : "CAPTURED")
			.update();
		return id;
	}

	/** Demo sandboxes never send real email: visitors could otherwise use them to reach anyone. */
	private boolean inDemo(UUID organizationId) {
		return organizationId != null && jdbc.sql("SELECT is_demo FROM organization WHERE id = :org")
			.param("org", organizationId)
			.query(Boolean.class)
			.optional()
			.orElse(false);
	}

	/** One organisation's emails, newest first. */
	@Transactional(readOnly = true)
	public List<Message> forOrganization(UUID organizationId, int limit) {
		return query("WHERE organization_id = :org ORDER BY created_at DESC", organizationId, null, limit);
	}

	/** Emails sent (or captured) about one invoice, newest first. */
	@Transactional(readOnly = true)
	public List<Message> forInvoice(UUID organizationId, UUID invoiceId) {
		return query("WHERE organization_id = :org AND invoice_id = :invoice ORDER BY created_at DESC",
				organizationId, invoiceId, 50);
	}

	@Transactional(readOnly = true)
	public List<Message> latest(int limit) {
		return query("ORDER BY created_at DESC", null, null, limit);
	}

	private List<Message> query(String where, UUID organizationId, UUID invoiceId, int limit) {
		return jdbc.sql("""
				SELECT id, kind, to_address, subject, body_text, status, created_at, sent_at, attempts, last_error
				FROM email_message %s LIMIT :limit
				""".formatted(where))
			.param("org", organizationId)
			.param("invoice", invoiceId)
			.param("limit", limit)
			.query((rs, n) -> new Message(rs.getObject("id", UUID.class), rs.getString("kind"),
					rs.getString("to_address"), rs.getString("subject"), rs.getString("body_text"),
					rs.getString("status"), rs.getTimestamp("created_at").toInstant(),
					rs.getTimestamp("sent_at") == null ? null : rs.getTimestamp("sent_at").toInstant(),
					rs.getInt("attempts"), rs.getString("last_error")))
			.list();
	}
}

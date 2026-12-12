package com.invoiceguard.mail;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Saves outgoing email in the same transaction as the action that caused it. No email is
 * actually sent until a provider is connected in milestone 6; until then messages are
 * captured and can be read in the local development mailbox.
 */
@Service
public class MailOutbox {

	public record Message(UUID id, String kind, String to, String subject, String body, String status,
			Instant createdAt) {
	}

	private final JdbcClient jdbc;
	private final EntityManager entityManager;

	MailOutbox(JdbcClient jdbc, EntityManager entityManager) {
		this.jdbc = jdbc;
		this.entityManager = entityManager;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void capture(UUID organizationId, String kind, String to, String subject, String body) {
		entityManager.flush();
		jdbc.sql("""
				INSERT INTO email_message (id, organization_id, kind, to_address, subject, body_text, status, created_at)
				VALUES (:id, :org, :kind, :to, :subject, :body, 'CAPTURED', now())
				""")
			.param("id", UUID.randomUUID())
			.param("org", organizationId)
			.param("kind", kind)
			.param("to", to)
			.param("subject", subject)
			.param("body", body)
			.update();
	}

	@Transactional(readOnly = true)
	public List<Message> latest(int limit) {
		return jdbc.sql("""
				SELECT id, kind, to_address, subject, body_text, status, created_at
				FROM email_message ORDER BY created_at DESC LIMIT :limit
				""")
			.param("limit", limit)
			.query((rs, n) -> new Message(rs.getObject("id", UUID.class), rs.getString("kind"),
					rs.getString("to_address"), rs.getString("subject"), rs.getString("body_text"),
					rs.getString("status"), rs.getTimestamp("created_at").toInstant()))
			.list();
	}
}

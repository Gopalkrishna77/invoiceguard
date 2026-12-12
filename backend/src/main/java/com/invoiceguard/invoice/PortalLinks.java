package com.invoiceguard.invoice;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.invoiceguard.audit.AuditLog;
import com.invoiceguard.shared.SecureTokens;

/**
 * Links that show a customer one issued invoice without signing in. The token is random, only
 * its hash is stored, it expires, and it can be revoked. It sits after "#" in the URL, so the
 * browser never sends it in the page request or in a Referer header.
 */
@Component
public class PortalLinks {

	static final Duration VALID_FOR = Duration.ofDays(60);

	public record Link(String url, Instant expiresAt) {
	}

	private final JdbcClient jdbc;
	private final AuditLog audit;
	private final String webOrigin;

	PortalLinks(JdbcClient jdbc, AuditLog audit, @Value("${app.web-origin}") String webOrigin) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.webOrigin = webOrigin;
	}

	/** A fresh link. Each email gets its own, because a stored hash can't be turned back into a link. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Link create(UUID organizationId, UUID invoiceId, UUID createdBy) {
		String token = SecureTokens.newToken();
		Instant expires = Instant.now().plus(VALID_FOR);
		jdbc.sql("""
				INSERT INTO portal_link (id, organization_id, invoice_id, token_hash, expires_at, created_by, created_at)
				VALUES (:id, :org, :invoice, :hash, :expires, :by, now())
				""")
			.param("id", UUID.randomUUID())
			.param("org", organizationId)
			.param("invoice", invoiceId)
			.param("hash", SecureTokens.hash(token))
			.param("expires", java.sql.Timestamp.from(expires))
			.param("by", createdBy)
			.update();
		return new Link(webOrigin + "/view#token=" + token, expires);
	}

	/** Ends every link to this invoice. Returns how many were still active. */
	@Transactional(propagation = Propagation.MANDATORY)
	public int revokeAll(UUID organizationId, UUID invoiceId) {
		return jdbc.sql("""
				UPDATE portal_link SET revoked_at = now()
				WHERE organization_id = :org AND invoice_id = :invoice AND revoked_at IS NULL AND expires_at > now()
				""").param("org", organizationId).param("invoice", invoiceId).update();
	}

	@Transactional(readOnly = true)
	public int activeCount(UUID organizationId, UUID invoiceId) {
		return jdbc.sql("""
				SELECT count(*) FROM portal_link
				WHERE organization_id = :org AND invoice_id = :invoice AND revoked_at IS NULL AND expires_at > now()
				""").param("org", organizationId).param("invoice", invoiceId).query(Integer.class).single();
	}

	/**
	 * The invoice a token opens, if the link is still valid. Records the view; the first view
	 * also goes into the audit log, so the team knows the customer has seen it.
	 */
	@Transactional
	Optional<UUID> open(String token) {
		var link = jdbc.sql("""
				UPDATE portal_link SET view_count = view_count + 1, last_viewed_at = now()
				WHERE token_hash = :hash AND revoked_at IS NULL AND expires_at > now()
				RETURNING organization_id, invoice_id, view_count
				""")
			.param("hash", SecureTokens.hash(token))
			.query((rs, n) -> new Object[] { rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3) })
			.optional();
		link.filter(l -> (int) l[2] == 1)
			.ifPresent(l -> audit.record((UUID) l[0], null, "invoice.viewed_by_customer", "invoice", (UUID) l[1],
					Map.of()));
		return link.map(l -> (UUID) l[1]);
	}
}

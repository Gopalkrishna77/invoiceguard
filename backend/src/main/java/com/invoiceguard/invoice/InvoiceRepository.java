package com.invoiceguard.invoice;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

interface InvoiceRepository extends JpaRepository<Invoice, UUID> {

	Optional<Invoice> findByIdAndOrganizationId(UUID id, UUID organizationId);

	/** Locks the invoice, so two people cannot issue or void it at the same moment. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select i from Invoice i where i.id = :id and i.organizationId = :organizationId")
	Optional<Invoice> lock(UUID id, UUID organizationId);

	@Query("""
			select i from Invoice i, com.invoiceguard.customer.Customer c
			where c.id = i.customerId and i.organizationId = :organizationId
			  and (:onlyManagedBy = false or c.accountManagerId = :managerId)
			  and (:anyCustomer = true or i.customerId = :customerId)
			  and i.status in :statuses
			  and (:overdueOnly = false or i.dueDate < :today)
			  and (:owed = 'ANY'
			       or (:owed = 'OPEN' and i.total - i.amountPaid - i.amountCredited > 0)
			       or (:owed = 'SETTLED' and i.total - i.amountPaid - i.amountCredited = 0))
			  and (:pattern = '%%'
			       or lower(coalesce(i.number, '')) like :pattern escape '\\'
			       or lower(c.displayName) like :pattern escape '\\')
			""")
	Page<Invoice> search(UUID organizationId, boolean onlyManagedBy, UUID managerId, boolean anyCustomer,
			UUID customerId, Collection<Invoice.Status> statuses, boolean overdueOnly, String owed, LocalDate today,
			String pattern, Pageable pageable);

	/**
	 * Locks live invoices of one customer, always in ID order, so two payments touching the same
	 * invoices queue up instead of deadlocking.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
			select i from Invoice i
			where i.organizationId = :organizationId and i.id in :ids
			order by i.id
			""")
	java.util.List<Invoice> lockAll(UUID organizationId, Collection<UUID> ids);
}

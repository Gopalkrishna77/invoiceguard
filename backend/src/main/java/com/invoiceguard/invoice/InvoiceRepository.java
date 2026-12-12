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
			  and (:pattern = '%%'
			       or lower(coalesce(i.number, '')) like :pattern escape '\\'
			       or lower(c.displayName) like :pattern escape '\\')
			""")
	Page<Invoice> search(UUID organizationId, boolean onlyManagedBy, UUID managerId, boolean anyCustomer,
			UUID customerId, Collection<Invoice.Status> statuses, boolean overdueOnly, LocalDate today, String pattern,
			Pageable pageable);
}

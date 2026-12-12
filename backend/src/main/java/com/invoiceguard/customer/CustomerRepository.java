package com.invoiceguard.customer;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface CustomerRepository extends JpaRepository<Customer, UUID> {

	Optional<Customer> findByIdAndOrganizationId(UUID id, UUID organizationId);

	/**
	 * Customers in one organisation. When {@code onlyManagedBy} is true, only those assigned to
	 * {@code managerId}; that is how sales managers see their own customers only.
	 */
	@Query("""
			select c from Customer c
			where c.organizationId = :organizationId
			  and ((:archived = true and c.archivedAt is not null) or (:archived = false and c.archivedAt is null))
			  and (:onlyManagedBy = false or c.accountManagerId = :managerId)
			  and (:pattern = '%%'
			       or lower(c.displayName) like :pattern escape '\\'
			       or lower(coalesce(c.legalName, '')) like :pattern escape '\\'
			       or lower(coalesce(c.email, '')) like :pattern escape '\\')
			""")
	Page<Customer> search(UUID organizationId, boolean archived, boolean onlyManagedBy, UUID managerId,
			String pattern, Pageable pageable);
}

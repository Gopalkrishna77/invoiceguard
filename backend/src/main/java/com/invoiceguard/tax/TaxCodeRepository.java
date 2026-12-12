package com.invoiceguard.tax;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface TaxCodeRepository extends JpaRepository<TaxCode, UUID> {

	Optional<TaxCode> findByIdAndOrganizationId(UUID id, UUID organizationId);

	@Query("""
			select t from TaxCode t
			where t.organizationId = :organizationId and (:includeArchived = true or t.archivedAt is null)
			order by lower(t.name)
			""")
	List<TaxCode> list(UUID organizationId, boolean includeArchived);

	@Query("""
			select count(t) > 0 from TaxCode t
			where t.organizationId = :organizationId and lower(t.name) = lower(:name) and t.id <> :exceptId
			""")
	boolean nameTaken(UUID organizationId, String name, UUID exceptId);
}

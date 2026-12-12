package com.invoiceguard.payment;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

interface PaymentRepository extends JpaRepository<Payment, UUID> {

	Optional<Payment> findByIdAndOrganizationId(UUID id, UUID organizationId);

	Optional<Payment> findByOrganizationIdAndIdempotencyKey(UUID organizationId, String idempotencyKey);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from Payment p where p.id = :id and p.organizationId = :organizationId")
	Optional<Payment> lock(UUID id, UUID organizationId);

	@Query("""
			select p from Payment p, com.invoiceguard.customer.Customer c
			where c.id = p.customerId and p.organizationId = :organizationId
			  and (:onlyManagedBy = false or c.accountManagerId = :managerId)
			  and (:anyCustomer = true or p.customerId = :customerId)
			  and (:withCreditOnly = false or (p.status = com.invoiceguard.payment.Payment.Status.RECORDED and p.unallocated > 0))
			  and (:pattern = '%%'
			       or lower(coalesce(p.reference, '')) like :pattern escape '\\'
			       or lower(c.displayName) like :pattern escape '\\')
			""")
	Page<Payment> search(UUID organizationId, boolean onlyManagedBy, UUID managerId, boolean anyCustomer,
			UUID customerId, boolean withCreditOnly, String pattern, Pageable pageable);
}

interface PaymentAllocationRepository extends JpaRepository<PaymentAllocation, UUID> {

	List<PaymentAllocation> findByPaymentIdOrderByCreatedAtAsc(UUID paymentId);
}

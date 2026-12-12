package com.invoiceguard.tax;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Tax code lookups for other modules. */
@Component
public class TaxCodes {

	private final TaxCodeRepository taxCodes;

	TaxCodes(TaxCodeRepository taxCodes) {
		this.taxCodes = taxCodes;
	}

	/** The organisation's tax codes with these IDs. IDs from other organisations are simply absent. */
	@Transactional(readOnly = true)
	public Map<UUID, TaxCode> find(UUID organizationId, Collection<UUID> ids) {
		return taxCodes.findAllById(ids)
			.stream()
			.filter(t -> t.getOrganizationId().equals(organizationId))
			.collect(Collectors.toMap(TaxCode::getId, Function.identity()));
	}
}

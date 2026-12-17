package com.invoiceguard.tax;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.invoiceguard.identity.CurrentMember;

/** Adds the tax codes of a demo sandbox. */
@Component
public class DemoTaxCodes {

	public record Part(String name, BigDecimal rate) {
	}

	private final TaxCodeController taxCodes;

	DemoTaxCodes(TaxCodeController taxCodes) {
		this.taxCodes = taxCodes;
	}

	public UUID create(CurrentMember member, String name, String description, List<Part> parts) {
		var request = new TaxCodeController.TaxCodeRequest(name, description,
				parts.stream().map(p -> new TaxCodeController.ComponentRequest(p.name(), p.rate())).toList());
		return taxCodes.create(member, request).id();
	}
}

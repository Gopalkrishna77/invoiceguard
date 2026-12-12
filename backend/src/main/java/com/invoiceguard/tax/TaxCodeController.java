package com.invoiceguard.tax;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.invoiceguard.audit.AuditLog;
import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.identity.Permission;
import com.invoiceguard.shared.ApiException;
import com.invoiceguard.shared.Text;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Everyone can read tax codes (invoices need them); finance settings roles change them. */
@RestController
class TaxCodeController {

	static final UUID NO_ID = new UUID(0, 0);

	record ComponentRequest(
			@NotBlank(message = "Name this part, for example CGST.") @Size(max = 40, message = "Use 40 characters or fewer.") String name,
			@NotNull(message = "Enter a rate.") @DecimalMin(value = "0", message = "Use a rate from 0 to 100.") @DecimalMax(value = "100", message = "Use a rate from 0 to 100.") @Digits(integer = 3, fraction = 4, message = "Use at most 4 decimal places.") BigDecimal rate) {
	}

	record TaxCodeRequest(
			@NotBlank(message = "Enter a name.") @Size(max = 60, message = "Use 60 characters or fewer.") String name,
			@Size(max = 200, message = "Use 200 characters or fewer.") String description,
			@NotEmpty(message = "Add at least one part.") @Size(max = 4, message = "Use at most 4 parts.") List<@Valid ComponentRequest> components) {
	}

	/** Rates are sent as strings, like money, so no precision is lost in JavaScript. */
	record ComponentView(String name, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal rate) {
	}

	record TaxCodeView(UUID id, String name, String description, List<ComponentView> components,
			@JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalRate, boolean archived) {

		static TaxCodeView of(TaxCode t) {
			return new TaxCodeView(t.getId(), t.getName(), t.getDescription(),
					t.getComponents().stream().map(c -> new ComponentView(c.name(), c.rate())).toList(),
					t.totalRate(), t.isArchived());
		}
	}

	private final TaxCodeRepository taxCodes;
	private final AuditLog audit;

	TaxCodeController(TaxCodeRepository taxCodes, AuditLog audit) {
		this.taxCodes = taxCodes;
		this.audit = audit;
	}

	@GetMapping("/api/v1/tax-codes")
	@Transactional(readOnly = true)
	List<TaxCodeView> list(CurrentMember member, @RequestParam(defaultValue = "false") boolean includeArchived) {
		return taxCodes.list(member.organizationId(), includeArchived).stream().map(TaxCodeView::of).toList();
	}

	@PostMapping("/api/v1/tax-codes")
	@ResponseStatus(HttpStatus.CREATED)
	@Transactional
	TaxCodeView create(CurrentMember member, @Valid @RequestBody TaxCodeRequest body) {
		member.require(Permission.MANAGE_SETTINGS);
		TaxCode taxCode = new TaxCode(member.organizationId());
		apply(member, taxCode, body, NO_ID);
		taxCodes.save(taxCode);
		audit.record(member.organizationId(), member.userId(), "tax_code.created", "tax_code", taxCode.getId(),
				Map.of("name", taxCode.getName(), "rate", taxCode.totalRate().toPlainString()));
		return TaxCodeView.of(taxCode);
	}

	@PutMapping("/api/v1/tax-codes/{id}")
	@Transactional
	TaxCodeView update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody TaxCodeRequest body) {
		member.require(Permission.MANAGE_SETTINGS);
		TaxCode taxCode = find(member, id);
		apply(member, taxCode, body, id);
		audit.record(member.organizationId(), member.userId(), "tax_code.updated", "tax_code", id,
				Map.of("name", taxCode.getName(), "rate", taxCode.totalRate().toPlainString()));
		return TaxCodeView.of(taxCode);
	}

	@PostMapping("/api/v1/tax-codes/{id}/archive")
	@Transactional
	TaxCodeView archive(CurrentMember member, @PathVariable UUID id) {
		member.require(Permission.MANAGE_SETTINGS);
		TaxCode taxCode = find(member, id);
		if (!taxCode.isArchived()) {
			taxCode.archive();
			audit.record(member.organizationId(), member.userId(), "tax_code.archived", "tax_code", id,
					Map.of("name", taxCode.getName()));
		}
		return TaxCodeView.of(taxCode);
	}

	@PostMapping("/api/v1/tax-codes/{id}/restore")
	@Transactional
	TaxCodeView restore(CurrentMember member, @PathVariable UUID id) {
		member.require(Permission.MANAGE_SETTINGS);
		TaxCode taxCode = find(member, id);
		if (taxCode.isArchived()) {
			taxCode.restore();
			audit.record(member.organizationId(), member.userId(), "tax_code.restored", "tax_code", id,
					Map.of("name", taxCode.getName()));
		}
		return TaxCodeView.of(taxCode);
	}

	private TaxCode find(CurrentMember member, UUID id) {
		return taxCodes.findByIdAndOrganizationId(id, member.organizationId())
			.orElseThrow(() -> ApiException.notFound("Tax code"));
	}

	private void apply(CurrentMember member, TaxCode taxCode, TaxCodeRequest body, UUID exceptId) {
		String name = body.name().strip();
		if (taxCodes.nameTaken(member.organizationId(), name, exceptId)) {
			throw ApiException.field(HttpStatus.CONFLICT, "tax_code_name_taken", "name",
					"Another tax code already has this name.");
		}
		List<TaxCode.Component> components = body.components()
			.stream()
			.map(c -> new TaxCode.Component(c.name().strip(), c.rate().setScale(4)))
			.toList();
		taxCode.update(name, Text.clean(body.description()), components);
	}
}

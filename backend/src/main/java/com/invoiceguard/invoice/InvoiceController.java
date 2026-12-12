package com.invoiceguard.invoice;

import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.invoiceguard.identity.CurrentMember;
import com.invoiceguard.invoice.InvoiceDtos.DraftRequest;
import com.invoiceguard.invoice.InvoiceDtos.InvoiceSummary;
import com.invoiceguard.invoice.InvoiceDtos.InvoiceView;
import com.invoiceguard.invoice.InvoiceDtos.PreviewRequest;
import com.invoiceguard.invoice.InvoiceDtos.PreviewView;
import com.invoiceguard.invoice.InvoiceDtos.ReasonRequest;
import com.invoiceguard.shared.PageResponse;

import jakarta.validation.Valid;

@RestController
class InvoiceController {

	private final InvoiceService invoices;
	private final InvoicePdf pdf;

	InvoiceController(InvoiceService invoices, InvoicePdf pdf) {
		this.invoices = invoices;
		this.pdf = pdf;
	}

	/** {@code status}: ALL, DRAFT, OUTSTANDING, OVERDUE, VOID or WRITTEN_OFF. */
	@GetMapping("/api/v1/invoices")
	PageResponse<InvoiceSummary> list(CurrentMember member, @RequestParam(defaultValue = "") String q,
			@RequestParam(defaultValue = "ALL") String status, @RequestParam(required = false) UUID customerId,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
		return invoices.search(member, q, status, customerId, page, size);
	}

	@PostMapping("/api/v1/invoices/preview")
	PreviewView preview(CurrentMember member, @Valid @RequestBody PreviewRequest body) {
		return invoices.preview(member, body);
	}

	@PostMapping("/api/v1/invoices")
	@ResponseStatus(HttpStatus.CREATED)
	InvoiceView create(CurrentMember member, @Valid @RequestBody DraftRequest body) {
		return invoices.createDraft(member, body);
	}

	@GetMapping("/api/v1/invoices/{id}")
	InvoiceView get(CurrentMember member, @PathVariable UUID id) {
		return invoices.get(member, id);
	}

	@PutMapping("/api/v1/invoices/{id}")
	InvoiceView update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody DraftRequest body) {
		return invoices.updateDraft(member, id, body);
	}

	@DeleteMapping("/api/v1/invoices/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(CurrentMember member, @PathVariable UUID id) {
		invoices.deleteDraft(member, id);
	}

	@PostMapping("/api/v1/invoices/{id}/issue")
	InvoiceView issue(CurrentMember member, @PathVariable UUID id) {
		return invoices.issue(member, id);
	}

	@PostMapping("/api/v1/invoices/{id}/void")
	InvoiceView voidInvoice(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody ReasonRequest body) {
		return invoices.voidInvoice(member, id, body.reason());
	}

	@PostMapping("/api/v1/invoices/{id}/write-off")
	InvoiceView writeOff(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody ReasonRequest body) {
		return invoices.writeOff(member, id, body.reason());
	}

	@PostMapping("/api/v1/invoices/{id}/send")
	InvoiceView send(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody InvoiceDtos.SendRequest body) {
		return invoices.send(member, id, body);
	}

	@PostMapping("/api/v1/invoices/{id}/portal-links")
	@ResponseStatus(HttpStatus.CREATED)
	PortalLinks.Link createLink(CurrentMember member, @PathVariable UUID id) {
		return invoices.createLink(member, id);
	}

	@PostMapping("/api/v1/invoices/{id}/portal-links/revoke")
	java.util.Map<String, Integer> revokeLinks(CurrentMember member, @PathVariable UUID id) {
		return java.util.Map.of("revoked", invoices.revokeLinks(member, id));
	}

	@PostMapping("/api/v1/invoices/{id}/credit-notes")
	InvoiceView creditNote(CurrentMember member, @PathVariable UUID id,
			@Valid @RequestBody InvoiceDtos.CreditNoteRequest body) {
		return invoices.creditNote(member, id, body);
	}

	@GetMapping("/api/v1/invoices/{id}/pdf")
	ResponseEntity<byte[]> pdf(CurrentMember member, @PathVariable UUID id) {
		InvoiceView invoice = invoices.get(member, id);
		byte[] document = pdf.render(invoice, member.organizationId());
		String name = (invoice.number() == null ? "draft-invoice" : invoice.number()) + ".pdf";
		return ResponseEntity.ok()
			.contentType(MediaType.APPLICATION_PDF)
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(name).build().toString())
			.header(HttpHeaders.CACHE_CONTROL, "private, no-store")
			.body(document);
	}
}

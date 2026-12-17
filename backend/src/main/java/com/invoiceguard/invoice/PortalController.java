package com.invoiceguard.invoice;

import java.time.Duration;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.invoiceguard.invoice.InvoiceDtos.InvoiceView;
import com.invoiceguard.shared.ApiException;
import com.invoiceguard.shared.ClientAddresses;
import com.invoiceguard.shared.RateLimiter;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Public endpoints behind a customer's link. The token is the only proof, sent in the body so
 * it stays out of server logs. Any problem with it answers "not found".
 */
@RestController
class PortalController {

	record TokenRequest(@NotBlank @Size(max = 200) String token) {
	}

	private final ClientAddresses addresses;
	private final PortalLinks links;
	private final InvoiceRepository invoices;
	private final InvoiceService service;
	private final InvoicePdf pdf;
	private final RateLimiter perAddress = new RateLimiter(60, Duration.ofMinutes(10));

	PortalController(PortalLinks links, InvoiceRepository invoices, InvoiceService service, InvoicePdf pdf,
			ClientAddresses addresses) {
		this.addresses = addresses;
		this.links = links;
		this.invoices = invoices;
		this.service = service;
		this.pdf = pdf;
	}

	@PostMapping("/api/v1/portal/invoice")
	@Transactional
	InvoiceView view(@Valid @RequestBody TokenRequest body, HttpServletRequest request) {
		return service.publicView(open(body.token(), request));
	}

	@PostMapping("/api/v1/portal/invoice/pdf")
	@Transactional
	ResponseEntity<byte[]> pdf(@Valid @RequestBody TokenRequest body, HttpServletRequest request) {
		Invoice invoice = open(body.token(), request);
		byte[] document = pdf.render(service.publicView(invoice), invoice.getOrganizationId());
		return ResponseEntity.ok()
			.contentType(MediaType.APPLICATION_PDF)
			.header(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(invoice.getNumber() + ".pdf").build().toString())
			.header(HttpHeaders.CACHE_CONTROL, "private, no-store")
			.body(document);
	}

	private Invoice open(String token, HttpServletRequest request) {
		if (!perAddress.tryAcquire(addresses.of(request))) {
			throw ApiException.tooManyRequests();
		}
		UUID invoiceId = links.open(token).orElseThrow(() -> ApiException.notFound("Invoice"));
		return invoices.findById(invoiceId)
			.filter(i -> i.getStatus() != Invoice.Status.DRAFT)
			.orElseThrow(() -> ApiException.notFound("Invoice"));
	}

	void resetLimits() {
		perAddress.resetAll();
	}
}

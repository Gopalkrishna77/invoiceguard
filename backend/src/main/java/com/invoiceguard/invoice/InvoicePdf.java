package com.invoiceguard.invoice;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import com.invoiceguard.identity.Organizations;
import com.invoiceguard.invoice.InvoiceDtos.InvoiceView;
import com.invoiceguard.invoice.InvoiceDtos.LineView;
import com.invoiceguard.invoice.InvoiceDtos.Party;
import com.invoiceguard.invoice.InvoiceDtos.SummaryView;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;

/**
 * Draws an invoice as a PDF from HTML. Every piece of text a person typed is HTML-escaped, and
 * the only image (the logo) is embedded as data, so nothing is ever fetched from elsewhere.
 * The fonts are bundled, so ₹ and non-English names print the same on every machine.
 */
@Component
class InvoicePdf {

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

	private final Organizations organizations;

	InvoicePdf(Organizations organizations) {
		this.organizations = organizations;
	}

	byte[] render(InvoiceView invoice, UUID organizationId) {
		String logo = organizations.logo(organizationId)
			.map(png -> "data:image/png;base64," + Base64.getEncoder().encodeToString(png))
			.orElse(null);
		String html = html(invoice, logo);
		try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
			PdfRendererBuilder builder = new PdfRendererBuilder();
			builder.useFastMode();
			builder.useFont(() -> InvoicePdf.class.getResourceAsStream("/fonts/NotoSans-Regular.ttf"), "Noto Sans", 400,
					FontStyle.NORMAL, true);
			builder.useFont(() -> InvoicePdf.class.getResourceAsStream("/fonts/NotoSans-Bold.ttf"), "Noto Sans", 700,
					FontStyle.NORMAL, true);
			builder.withHtmlContent(html, null);
			builder.toStream(out);
			builder.run();
			return out.toByteArray();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	static String html(InvoiceView i, String logoDataUri) {
		StringBuilder h = new StringBuilder(8_000);
		h.append("""
				<!DOCTYPE html>
				<html><head><meta charset="utf-8"/><title>""").append(e(title(i))).append("""
				</title><style>
				@page { size: A4; margin: 18mm 16mm 20mm; @bottom-center { content: counter(page) " / " counter(pages); font: 8pt 'Noto Sans'; color: #6b7a72; } }
				body { font-family: 'Noto Sans'; font-size: 9.5pt; color: #14231d; line-height: 1.45; }
				h1 { font-size: 20pt; margin: 0; letter-spacing: -0.3pt; }
				table { width: 100%; border-collapse: collapse; }
				.muted { color: #52635b; }
				.head td { vertical-align: top; }
				.logo { max-height: 22mm; max-width: 60mm; }
				.parties { margin-top: 10mm; }
				.parties td { vertical-align: top; width: 50%; padding-right: 6mm; }
				.label { font-size: 7.5pt; text-transform: uppercase; letter-spacing: 0.6pt; color: #52635b; margin-bottom: 1.5mm; }
				.meta td { padding: 0.6mm 0; }
				.lines { margin-top: 9mm; }
				.lines th { text-align: left; font-size: 7.5pt; text-transform: uppercase; letter-spacing: 0.5pt; color: #52635b; border-bottom: 1pt solid #14231d; padding: 1.5mm 2mm; }
				.lines td { border-bottom: 0.5pt solid #d3ddd7; padding: 2mm; vertical-align: top; }
				.num { text-align: right; white-space: nowrap; }
				.totals { margin-top: 4mm; width: 46%; margin-left: 54%; }
				.totals td { padding: 1.2mm 2mm; }
				.grand td { border-top: 1pt solid #14231d; font-weight: 700; font-size: 11pt; padding-top: 2mm; }
				.stamp { margin-top: 6mm; padding: 3mm 4mm; border: 1pt solid #b3361f; color: #b3361f; font-weight: 700; }
				.notes { margin-top: 10mm; white-space: pre-wrap; }
				</style></head><body>
				""");

		if (!"ISSUED".equals(i.status().name())) {
			String stamp = switch (i.status()) {
				case DRAFT -> "DRAFT. This is not a valid invoice until it is issued.";
				case VOID -> "VOID. " + i.voidReason();
				case WRITTEN_OFF -> "WRITTEN OFF. " + i.writeOffReason();
				default -> "";
			};
			h.append("<div class=\"stamp\">").append(e(stamp)).append("</div>");
		}

		h.append("<table class=\"head\"><tr><td>");
		if (logoDataUri != null) {
			h.append("<img class=\"logo\" src=\"").append(logoDataUri).append("\"/>");
		}
		else {
			h.append("<strong style=\"font-size:13pt\">").append(e(i.seller().name())).append("</strong>");
		}
		h.append("</td><td style=\"text-align:right\"><h1>Invoice</h1><div class=\"muted\">")
			.append(e(i.number() == null ? "Draft" : i.number()))
			.append("</div></td></tr></table>");

		h.append("<table class=\"parties\"><tr><td><div class=\"label\">From</div>");
		party(h, i.seller());
		h.append("</td><td><div class=\"label\">Bill to</div>");
		party(h, i.buyer());
		h.append("</td></tr></table>");

		h.append("<table class=\"meta\" style=\"margin-top:6mm; width:60%\">");
		meta(h, "Issue date", date(i.issueDate()));
		meta(h, "Due date", date(i.dueDate()));
		if (i.reference() != null) {
			meta(h, "Reference", i.reference());
		}
		meta(h, "Currency", i.currency());
		h.append("</table>");

		h.append("""
				<table class="lines"><thead><tr><th>Description</th><th class="num">Qty</th><th class="num">Price</th>
				<th class="num">Discount</th><th>Tax</th><th class="num">Amount</th></tr></thead><tbody>""");
		for (LineView l : i.lines()) {
			h.append("<tr><td>")
				.append(e(l.description()))
				.append("</td><td class=\"num\">")
				.append(plain(l.quantity()))
				.append("</td><td class=\"num\">")
				.append(amount(l.unitPrice(), Math.max(l.unitPrice().stripTrailingZeros().scale(), l.gross().scale())))
				.append("</td><td class=\"num\">")
				.append(l.discountPercent().signum() == 0 ? "" : plain(l.discountPercent()) + "%")
				.append("</td><td>")
				.append(e(l.taxCodeName() == null ? "" : l.taxCodeName()))
				.append("</td><td class=\"num\">")
				.append(amount(l.net(), l.net().scale()))
				.append("</td></tr>");
		}
		h.append("</tbody></table>");

		h.append("<table class=\"totals\">");
		total(h, "Subtotal", i.subtotal());
		if (i.discountTotal().signum() != 0) {
			h.append("<tr><td>Discounts</td><td class=\"num\">−")
				.append(amount(i.discountTotal(), i.discountTotal().scale()))
				.append("</td></tr>");
		}
		for (SummaryView s : i.taxSummary()) {
			total(h, s.name() + " " + plain(s.rate()) + "% on " + amount(s.taxableAmount(), s.taxableAmount().scale()),
					s.amount());
		}
		h.append("<tr class=\"grand\"><td>Total ")
			.append(e(i.currency()))
			.append("</td><td class=\"num\">")
			.append(amount(i.total(), i.total().scale()))
			.append("</td></tr>");
		if (i.amountPaid().signum() != 0 || i.amountCredited().signum() != 0) {
			if (i.amountPaid().signum() != 0) {
				h.append("<tr><td>Paid</td><td class=\"num\">\u2212").append(amount(i.amountPaid(), i.amountPaid().scale()))
					.append("</td></tr>");
			}
			if (i.amountCredited().signum() != 0) {
				h.append("<tr><td>Credited</td><td class=\"num\">\u2212")
					.append(amount(i.amountCredited(), i.amountCredited().scale()))
					.append("</td></tr>");
			}
			h.append("<tr class=\"grand\"><td>Balance due</td><td class=\"num\">")
				.append(amount(i.balance(), i.balance().scale()))
				.append("</td></tr>");
		}
		h.append("</table>");

		if (i.notes() != null) {
			h.append("<div class=\"notes\"><div class=\"label\">Notes</div>").append(e(i.notes())).append("</div>");
		}
		h.append("</body></html>");
		return h.toString();
	}

	private static void party(StringBuilder h, Party p) {
		h.append("<strong>").append(e(p.legalName() != null ? p.legalName() : p.name())).append("</strong><br/>");
		for (String line : p.address()) {
			h.append(e(line)).append("<br/>");
		}
		if (p.taxNumber() != null) {
			h.append("<span class=\"muted\">Tax number: </span>").append(e(p.taxNumber())).append("<br/>");
		}
		if (p.email() != null) {
			h.append(e(p.email())).append("<br/>");
		}
	}

	private static void meta(StringBuilder h, String label, String value) {
		h.append("<tr><td class=\"muted\" style=\"width:30mm\">")
			.append(e(label))
			.append("</td><td>")
			.append(e(value))
			.append("</td></tr>");
	}

	private static void total(StringBuilder h, String label, BigDecimal value) {
		h.append("<tr><td>")
			.append(e(label))
			.append("</td><td class=\"num\">")
			.append(amount(value, value.scale()))
			.append("</td></tr>");
	}

	private static String title(InvoiceView i) {
		return "Invoice " + (i.number() == null ? "(draft)" : i.number());
	}

	private static String date(LocalDate date) {
		return DATE.format(date);
	}

	/** 1234567.5 with 2 places prints as 1,234,567.50. */
	static String amount(BigDecimal value, int places) {
		DecimalFormat format = new DecimalFormat("#,##0" + (places > 0 ? "." + "0".repeat(places) : ""),
				DecimalFormatSymbols.getInstance(Locale.ENGLISH));
		format.setParseBigDecimal(true);
		return format.format(value.setScale(places, java.math.RoundingMode.HALF_UP));
	}

	private static String plain(BigDecimal value) {
		return value.stripTrailingZeros().toPlainString();
	}

	private static String e(String text) {
		return HtmlUtils.htmlEscape(text == null ? "" : text, "UTF-8");
	}
}

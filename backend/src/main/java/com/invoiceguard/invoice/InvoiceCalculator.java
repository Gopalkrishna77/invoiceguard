package com.invoiceguard.invoice;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The money rules from docs/PRD.md, section 5. All arithmetic is decimal; nothing passes
 * through floating point. Each line is rounded to the currency's minor unit, and invoice
 * totals are sums of rounded line figures, so the printed numbers always add up.
 *
 * <pre>
 * gross    = round(quantity × unit price)
 * discount = round(gross × discount% / 100)
 * net      = gross − discount
 * tax      = Σ round(net × rate / 100), one per tax part
 * total    = net + tax
 * </pre>
 */
public final class InvoiceCalculator {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
	private static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

	public record TaxPart(String name, BigDecimal rate) {
	}

	public record LineInput(BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPercent, List<TaxPart> taxes) {
	}

	public record TaxAmount(String name, BigDecimal rate, BigDecimal amount) {
	}

	public record LineResult(BigDecimal gross, BigDecimal discount, BigDecimal net, List<TaxAmount> taxes,
			BigDecimal tax, BigDecimal total) {
	}

	/** One row per distinct tax part and rate, as printed under the lines. */
	public record TaxSummary(String name, BigDecimal rate, BigDecimal taxableAmount, BigDecimal amount) {
	}

	public record Result(List<LineResult> lines, BigDecimal subtotal, BigDecimal discountTotal,
			List<TaxSummary> taxSummary, BigDecimal taxTotal, BigDecimal total) {
	}

	private InvoiceCalculator() {
	}

	/** Decimal places of a currency's smallest unit: 2 for INR and USD, 0 for JPY, 3 for KWD. */
	public static int minorUnits(String currencyCode) {
		int digits = Currency.getInstance(currencyCode).getDefaultFractionDigits();
		return digits < 0 ? 2 : digits;
	}

	/** For emails and documents: "INR 45,000.00", with the currency's own decimal places. */
	public static String display(BigDecimal amount, String currencyCode) {
		return currencyCode + " " + InvoicePdf.amount(amount, minorUnits(currencyCode));
	}

	public static Result calculate(String currencyCode, List<LineInput> inputs) {
		int scale = minorUnits(currencyCode);
		List<LineResult> lines = new ArrayList<>();
		Map<String, TaxSummary> summary = new LinkedHashMap<>();
		BigDecimal subtotal = zero(scale);
		BigDecimal discountTotal = zero(scale);
		BigDecimal taxTotal = zero(scale);

		for (LineInput in : inputs) {
			BigDecimal gross = round(in.quantity().multiply(in.unitPrice()), scale);
			BigDecimal percent = in.discountPercent() == null ? BigDecimal.ZERO : in.discountPercent();
			BigDecimal discount = round(gross.multiply(percent).divide(HUNDRED), scale);
			BigDecimal net = gross.subtract(discount);

			List<TaxAmount> taxes = new ArrayList<>();
			BigDecimal lineTax = zero(scale);
			for (TaxPart part : in.taxes()) {
				BigDecimal amount = round(net.multiply(part.rate()).divide(HUNDRED), scale);
				taxes.add(new TaxAmount(part.name(), part.rate(), amount));
				lineTax = lineTax.add(amount);
				String key = part.name() + "|" + part.rate().stripTrailingZeros().toPlainString();
				TaxSummary previous = summary.get(key);
				summary.put(key, previous == null ? new TaxSummary(part.name(), part.rate(), net, amount)
						: new TaxSummary(part.name(), part.rate(), previous.taxableAmount().add(net),
								previous.amount().add(amount)));
			}

			lines.add(new LineResult(gross, discount, net, List.copyOf(taxes), lineTax, net.add(lineTax)));
			subtotal = subtotal.add(gross);
			discountTotal = discountTotal.add(discount);
			taxTotal = taxTotal.add(lineTax);
		}

		BigDecimal total = subtotal.subtract(discountTotal).add(taxTotal);
		return new Result(List.copyOf(lines), subtotal, discountTotal, List.copyOf(summary.values()), taxTotal, total);
	}

	private static BigDecimal round(BigDecimal value, int scale) {
		return value.setScale(scale, ROUNDING);
	}

	private static BigDecimal zero(int scale) {
		return BigDecimal.ZERO.setScale(scale);
	}
}

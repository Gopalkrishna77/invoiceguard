package com.invoiceguard.invoice;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.invoiceguard.invoice.InvoiceCalculator.LineInput;
import com.invoiceguard.invoice.InvoiceCalculator.Result;
import com.invoiceguard.invoice.InvoiceCalculator.TaxPart;

class InvoiceCalculatorTest {

	static final List<TaxPart> GST_18 = List.of(new TaxPart("CGST", d("9")), new TaxPart("SGST", d("9")));

	static BigDecimal d(String value) {
		return new BigDecimal(value);
	}

	static LineInput line(String quantity, String price, String discount, List<TaxPart> taxes) {
		return new LineInput(d(quantity), d(price), discount == null ? null : d(discount), taxes);
	}

	@Test
	void theWorkedExampleFromThePlanAddsUp() {
		// docs/PRD.md section 5: 3 × 333.33, 10% discount, two 9% parts = 1,061.99
		Result r = InvoiceCalculator.calculate("INR", List.of(line("3", "333.33", "10", GST_18)));

		var l = r.lines().get(0);
		assertThat(l.gross()).isEqualByComparingTo("999.99");
		assertThat(l.discount()).isEqualByComparingTo("100.00");
		assertThat(l.net()).isEqualByComparingTo("899.99");
		assertThat(l.taxes()).extracting(t -> t.amount().toPlainString()).containsExactly("81.00", "81.00");
		assertThat(l.total()).isEqualByComparingTo("1061.99");
		assertThat(r.total()).isEqualByComparingTo("1061.99");
	}

	@Test
	void totalsAreSumsOfRoundedLinesSoThePrintedFiguresAlwaysAddUp() {
		// Each line's tax is 0.015 → 0.02 after rounding. Rounding the sum instead would give 0.05, not 0.06.
		Result r = InvoiceCalculator.calculate("INR",
				List.of(line("1", "0.10", null, List.of(new TaxPart("T", d("15")))),
						line("1", "0.10", null, List.of(new TaxPart("T", d("15")))),
						line("1", "0.10", null, List.of(new TaxPart("T", d("15"))))));
		assertThat(r.taxTotal()).isEqualByComparingTo("0.06");
		assertThat(r.total()).isEqualByComparingTo("0.36");
		assertThat(r.subtotal().subtract(r.discountTotal()).add(r.taxTotal())).isEqualByComparingTo(r.total());
	}

	@Test
	void halfAUnitRoundsUp() {
		Result r = InvoiceCalculator.calculate("INR", List.of(line("1", "0.005", null, List.of())));
		assertThat(r.total()).isEqualByComparingTo("0.01");
	}

	@Test
	void eachCurrencyUsesItsOwnDecimalPlaces() {
		assertThat(InvoiceCalculator.calculate("JPY", List.of(line("3", "333.5", null, List.of()))).total()
			.toPlainString()).isEqualTo("1001");
		assertThat(InvoiceCalculator.calculate("KWD", List.of(line("1", "1.2345", null, List.of()))).total()
			.toPlainString()).isEqualTo("1.235");
		assertThat(InvoiceCalculator.calculate("USD", List.of(line("0.5", "0.01", null, List.of()))).total()
			.toPlainString()).isEqualTo("0.01");
	}

	@Test
	void decimalsThatFloatingPointGetsWrongAreExact() {
		// 0.1 + 0.2 is 0.30000000000000004 in floating point.
		Result r = InvoiceCalculator.calculate("USD",
				List.of(line("1", "0.1", null, List.of()), line("1", "0.2", null, List.of())));
		assertThat(r.total().toPlainString()).isEqualTo("0.30");
	}

	@Test
	void taxIsSummarisedPerPartAndRate() {
		Result r = InvoiceCalculator.calculate("INR",
				List.of(line("1", "1000", null, GST_18), line("2", "500", "50", GST_18),
						line("1", "100", null, List.of(new TaxPart("IGST", d("18"))))));
		assertThat(r.taxSummary()).extracting(s -> s.name() + " " + s.taxableAmount().toPlainString() + " "
				+ s.amount().toPlainString())
			.containsExactly("CGST 1500.00 135.00", "SGST 1500.00 135.00", "IGST 100.00 18.00");
		assertThat(r.taxTotal()).isEqualByComparingTo("288.00");
		assertThat(r.total()).isEqualByComparingTo("1888.00");
	}

	@Test
	void aFullDiscountLeavesNothingToTax() {
		Result r = InvoiceCalculator.calculate("INR", List.of(line("4", "250", "100", GST_18)));
		assertThat(r.total()).isEqualByComparingTo("0.00");
		assertThat(r.discountTotal()).isEqualByComparingTo("1000.00");
	}

	@Test
	void anInvoiceWithNoLinesIsZero() {
		assertThat(InvoiceCalculator.calculate("INR", List.of()).total().toPlainString()).isEqualTo("0.00");
	}
}

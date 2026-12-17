package com.invoiceguard.reporting;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

/**
 * Builds a CSV file that opens cleanly in Excel and Google Sheets. Every field is quoted, and
 * text that a spreadsheet would treat as a formula (starting with = + - @, a tab or a carriage
 * return) is prefixed with an apostrophe, so a customer named "=HYPERLINK(...)" can't run
 * anything on the reader's computer. Numbers and dates are written as-is.
 */
final class Csv {

	private static final String BOM = "﻿";

	private final StringBuilder out = new StringBuilder(BOM);
	private int rows;

	Csv(String... headers) {
		line((Object[]) headers);
		rows = 0;
	}

	void row(Object... values) {
		line(values);
	}

	int rows() {
		return rows;
	}

	byte[] bytes() {
		return out.toString().getBytes(StandardCharsets.UTF_8);
	}

	private void line(Object... values) {
		for (int i = 0; i < values.length; i++) {
			if (i > 0) {
				out.append(',');
			}
			out.append(field(values[i]));
		}
		out.append("\r\n");
		rows++;
	}

	static String field(Object value) {
		if (value == null) {
			return "\"\"";
		}
		String text = value instanceof BigDecimal d ? d.toPlainString() : value.toString();
		if (value instanceof CharSequence && !text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
			text = "'" + text;
		}
		return "\"" + text.replace("\"", "\"\"") + "\"";
	}
}

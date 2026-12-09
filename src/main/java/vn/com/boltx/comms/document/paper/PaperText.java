package vn.com.boltx.comms.document.paper;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/** Printed the way the front end's preview does, so the PDF matches what the requester saw. */
public final class PaperText {

	public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
	public static final String DASH = "—";
	public static final String BLANK = "…";

	private static final Pattern PLAIN_NUMBER = Pattern.compile("-?[0-9]+(\\.[0-9]+)?");
	private static final Pattern ISO_DATE = Pattern.compile("^(\\d{4})-(\\d{2})-(\\d{2}).*");
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
	private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
	private static final String[] DIGIT = { "không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín" };
	private static final String[] SCALE = { "", " nghìn", " triệu" };
	private static final BigInteger THOUSAND = BigInteger.valueOf(1000);

	private PaperText() {
	}

	public static String text(JsonNode node) {
		if (node == null || node.isNull() || node.isMissingNode() || node.isContainer()) {
			return null;
		}
		String s = node.asString("").strip();
		return s.isEmpty() ? null : s;
	}

	public static String text(JsonNode node, String... keys) {
		for (String key : keys) {
			String s = text(node.path(key));
			if (s != null) {
				return s;
			}
		}
		return null;
	}

	public static String orEmpty(String s) {
		return s == null ? "" : s;
	}

	// "1.000" is 1 as the front end's Number() reads it; "KCT" or "1.000.000" are not numbers. From the text, never a double.

	public static BigDecimal number(JsonNode node) {
		if (node == null) {
			return null;
		}
		if (node.isNumber()) {
			return new BigDecimal(node.toString());
		}
		String s = text(node);
		return s != null && PLAIN_NUMBER.matcher(s).matches() ? new BigDecimal(s) : null;
	}

	// Halves away from zero, as the papers were counted in SQL before.
	public static BigDecimal round(BigDecimal value) {
		return value.setScale(0, RoundingMode.HALF_UP);
	}

	public static String number(BigDecimal value) {
		if (value == null) {
			return null;
		}
		String plain = value.abs().stripTrailingZeros().toPlainString();
		int dot = plain.indexOf('.');
		String whole = dot < 0 ? plain : plain.substring(0, dot);
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < whole.length(); i++) {
			if (i > 0 && (whole.length() - i) % 3 == 0) {
				out.append('.');
			}
			out.append(whole.charAt(i));
		}
		if (dot >= 0) {
			out.append(',').append(plain.substring(dot + 1));
		}
		return (value.signum() < 0 ? "-" : "") + out;
	}

	// Read as the front end's integerToVietnameseWords; "chẵn" when it ends in 000.
	public static String words(BigDecimal amount) {
		if (amount == null) {
			return null;
		}
		BigInteger whole = amount.abs().toBigInteger();
		if (whole.signum() == 0) {
			return "Không đồng";
		}
		BigInteger n = whole;
		String out = "";
		String chunk = "";
		int i = 0;
		// Groups of three digits from the right, three groups (nghìn, triệu) to a "tỷ" chunk; a zero group says nothing.
		while (n.signum() > 0) {
			if (i % 3 == 0) {
				chunk = "";
			}
			int group = n.mod(THOUSAND).intValue();
			n = n.divide(THOUSAND);
			if (group > 0) {
				String part = group(group, n.signum() > 0);
				chunk = part + SCALE[i % 3] + (chunk.isEmpty() ? "" : " ") + chunk;
			}
			if ((i % 3 == 2 || n.signum() == 0) && !chunk.isEmpty()) {
				out = chunk + " tỷ".repeat(i / 3) + (out.isEmpty() ? "" : " ") + out;
			}
			i++;
		}
		return Character.toUpperCase(out.charAt(0)) + out.substring(1) + " đồng"
				+ (whole.mod(THOUSAND).signum() == 0 ? " chẵn" : "");
	}

	// Below a higher group the hundreds are read: "một nghìn không trăm lẻ năm".
	private static String group(int group, boolean higher) {
		int h = group / 100;
		int t = (group / 10) % 10;
		int u = group % 10;
		String part = h > 0 || higher ? DIGIT[h] + " trăm" : "";
		if (t == 0) {
			if (u > 0) {
				part += (part.isEmpty() ? "" : " lẻ ") + DIGIT[u];
			}
			return part;
		}
		part += (part.isEmpty() ? "" : " ") + (t == 1 ? "mười" : DIGIT[t] + " mươi");
		if (u == 5) {
			part += " lăm";
		}
		else if (u == 1 && t > 1) {
			part += " mốt";
		}
		else if (u == 4 && t > 1) {
			part += " tư";
		}
		else if (u > 0) {
			part += " " + DIGIT[u];
		}
		return part;
	}

	public static String date(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		var m = ISO_DATE.matcher(value.strip());
		return m.matches() ? m.group(3) + "/" + m.group(2) + "/" + m.group(1) : value.strip();
	}

	public static ZonedDateTime time(JsonNode node) {
		String s = text(node);
		if (s == null) {
			return null;
		}
		try {
			return Instant.parse(s).atZone(ZONE);
		}
		catch (DateTimeParseException ex) {
			return null;
		}
	}

	public static String day(ZonedDateTime t) {
		return t == null ? "" : t.format(DAY);
	}

	public static String minute(ZonedDateTime t) {
		return t == null ? "" : t.format(MINUTE);
	}

	public static String dateLine(ZonedDateTime t) {
		return "Ngày %02d tháng %02d năm %d".formatted(t.getDayOfMonth(), t.getMonthValue(), t.getYear());
	}

	public static String upper(String s) {
		return s == null ? null : s.toUpperCase(Locale.ROOT);
	}

	public static List<String> lines(String s) {
		return s == null ? List.of() : Arrays.stream(s.split("\\r?\\n")).map(String::strip).filter(l -> !l.isEmpty()).toList();
	}

}

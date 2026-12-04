package vn.com.boltx.comms.integration.cms;

import java.text.Normalizer;
import java.util.Locale;

/** Approval chooses the names; this only makes them safe to store and compares them the way people read them. */
final class CmsNames {

	private static final int LIMIT = 200;

	private CmsNames() {
	}

	static String folder(String name) {
		String s = name == null ? "" : name.replaceAll("[\\p{Cntrl}/\\\\]", " ").replaceAll("\\s+", " ").strip();
		if (s.isEmpty()) {
			s = "Không tên";
		}
		return s.length() > LIMIT ? s.substring(0, LIMIT).strip() : s;
	}

	static String document(String name) {
		String s = name == null ? "" : name.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").strip();
		return s.length() > LIMIT ? s.substring(0, LIMIT).strip() : s;
	}

	static String file(String name) {
		String s = name == null ? "" : Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
				.replace('đ', 'd').replace('Đ', 'D').replaceAll("[^A-Za-z0-9._-]", "_");
		return s.isBlank() || s.startsWith(".") ? "" : s;
	}

	static boolean same(String a, String b) {
		return a != null && b != null && fold(a).equals(fold(b));
	}

	/**
	 * {@code name} is the code alone or "code – rest" (as approval builds it; " - " for one typed by hand). A dash
	 * without spaces is part of a longer code: DEMO must not take DEMO-27's folder.
	 */
	static boolean startsWithCode(String name, String code) {
		if (name == null || code == null || code.isBlank()) {
			return false;
		}
		String n = fold(name);
		String c = fold(code);
		return n.equals(c) || n.startsWith(c + " – ") || n.startsWith(c + " - ");
	}

	private static String fold(String s) {
		return Normalizer.normalize(s.replaceAll("\\s+", " ").strip(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
	}

}

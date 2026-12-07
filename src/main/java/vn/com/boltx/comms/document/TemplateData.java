package vn.com.boltx.comms.document;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/** What PDF and e-mail templates share: the data as plain maps and lists, and the check of its required fields. */
public final class TemplateData {

	private TemplateData() {
	}

	// A field the sender left out reads as empty in the template, not as an error: SpEL would refuse a missing map key.
	@SuppressWarnings("serial")
	private static final class Lenient extends LinkedHashMap<String, Object> {

		@Override
		public boolean containsKey(Object key) {
			return true;
		}

	}

	public static Object plain(JsonNode node) {
		if (node.isObject()) {
			Map<String, Object> map = new Lenient();
			node.properties().forEach(e -> map.put(e.getKey(), plain(e.getValue())));
			return map;
		}
		if (node.isArray()) {
			List<Object> list = new ArrayList<>();
			node.forEach(child -> list.add(plain(child)));
			return list;
		}
		if (node.isNull() || node.isMissingNode()) {
			return null;
		}
		return node.isString() ? node.asString() : node.toString();
	}

	/** The dotted paths listed in {@code required} (one per line, # comments) that are blank in data. */
	public static List<String> missing(String required, JsonNode data) {
		return required.lines()
				.map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#"))
				.filter(path -> isBlank(data, path)).toList();
	}

	private static boolean isBlank(JsonNode data, String dottedPath) {
		JsonNode node = data;
		for (String key : dottedPath.split("\\.")) {
			node = node.path(key);
		}
		if (node.isMissingNode() || node.isNull()) {
			return true;
		}
		if (node.isString()) {
			return node.asString().isBlank();
		}
		return (node.isArray() || node.isObject()) && node.isEmpty();
	}

}

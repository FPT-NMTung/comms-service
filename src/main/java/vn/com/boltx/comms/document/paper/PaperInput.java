package vn.com.boltx.comms.document.paper;

import static vn.com.boltx.comms.document.paper.PaperText.orEmpty;
import static vn.com.boltx.comms.document.paper.PaperText.text;

import java.math.BigDecimal;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The request approval sends for a paper (request__document_input), read the way every paper reads it. */
final class PaperInput {

	static final JsonNodeFactory NODES = JsonNodeFactory.instance;

	final JsonNode request;
	final JsonNode payload;
	final List<JsonNode> steps;
	final String variant;
	final String company;
	final String project;
	final String requester;
	final String position;
	final String unit;
	final ZonedDateTime created;
	final ZonedDateTime submitted;

	PaperInput(JsonNode input) {
		request = input.path("request");
		payload = input.path("payload").isObject() ? input.path("payload") : NODES.objectNode();
		List<JsonNode> list = new ArrayList<>();
		input.path("steps").forEach(s -> {
			if (s.isObject()) {
				list.add(s);
			}
		});
		list.sort(Comparator.comparingInt(s -> s.path("step_no").asInt(0)));
		steps = List.copyOf(list);
		variant = text(input.path("variant"));
		company = text(input.path("company"));
		project = text(input.path("project"));
		JsonNode who = input.path("requester");
		requester = orEmpty(text(who.path("name")));
		position = orEmpty(Objects.requireNonNullElse(text(payload, "requester_position", "position"), orEmpty(text(who.path("position")))));
		unit = orEmpty(Objects.requireNonNullElse(text(payload, "requester_department", "department_name", "department"),
				orEmpty(text(who.path("unit")))));
		ZonedDateTime at = PaperText.time(request.path("created_at"));
		created = at != null ? at : ZonedDateTime.now(PaperText.ZONE);
		submitted = PaperText.time(request.path("submitted_at"));
	}

	String requestNo() {
		return orEmpty(text(request.path("request_no")));
	}

	String title() {
		return orEmpty(text(request.path("title")));
	}

	BigDecimal amount() {
		return PaperText.number(request.path("amount"));
	}

	String companyLine() {
		return PaperText.upper(company != null ? company : "Công ty Cổ phần Bolt Holdings");
	}

	static int stepNo(JsonNode step) {
		return step.path("step_no").asInt(0);
	}

	// Workflow Service role codes carry the legal entity: KTT.BOLT-HOLDINGS.
	static String roleCode(JsonNode step) {
		String code = text(step.path("role_code"));
		return code == null ? null : code.split("\\.", 2)[0];
	}

	static String heading(JsonNode step) {
		return orEmpty(text(step.path("heading")));
	}

	static ObjectNode column(JsonNode step, String heading, String dateLabel) {
		ObjectNode c = NODES.objectNode();
		c.put("heading", heading);
		for (String key : List.of("name", "position", "unit", "signed_at", "date")) {
			c.put(key, orEmpty(text(step.path(key))));
		}
		c.put("date_label", dateLabel);
		return c;
	}

	ObjectNode requesterColumn(String heading, String dateLabel) {
		ObjectNode c = NODES.objectNode();
		c.put("heading", heading);
		c.put("name", requester);
		c.put("position", position);
		c.put("unit", unit);
		c.put("signed_at", PaperText.minute(submitted != null ? submitted : created));
		c.put("date_label", dateLabel);
		c.put("date", PaperText.day(created));
		return c;
	}

	String others(Collection<JsonNode> inColumns) {
		String line = steps.stream().filter(s -> !inColumns.contains(s))
				.map(s -> heading(s) + ": " + orEmpty(text(s.path("name"))) + " – " + orEmpty(text(s.path("signed_at"))))
				.collect(Collectors.joining("; "));
		return line.isEmpty() ? null : line;
	}

	String to() {
		return steps.isEmpty() ? "Phụ trách bộ phận" : heading(steps.getLast());
	}

}

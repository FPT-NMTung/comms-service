package vn.com.boltx.comms.document.paper;

import static vn.com.boltx.comms.document.paper.PaperText.DASH;
import static vn.com.boltx.comms.document.paper.PaperText.orEmpty;
import static vn.com.boltx.comms.document.paper.PaperText.text;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tờ trình vận hành (template to_trinh_van_hanh v1, HO / ĐVTV flows), from the payload keys the front end saves:
 * proposal_basis, proposal_situation, proposal_plan, proposal_cost_lines[], proposal_recommendation, proposal_recipients.
 * Căn cứ: one "- Căn cứ …;" per line. Cost table: lines with anything in them; total their amounts, or the request's amount
 * when none has one. Columns as the design: the last approver, step 1 (TRƯỞNG PHÒNG when it has no name) when not last,
 * the requester.
 */
@Component
public class ToTrinhVanHanhPaper implements Paper {

	private static final Pattern BASIS_PREFIX = Pattern.compile("^căn cứ\\s*", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern DASH_PREFIX = Pattern.compile("^-\\s*");
	private static final Pattern END_MARKS = Pattern.compile("[;.]+$");

	@Override
	public String template() {
		return "to_trinh_van_hanh";
	}

	@Override
	public int version() {
		return 1;
	}

	@Override
	public ObjectNode build(JsonNode source) {
		PaperInput in = new PaperInput(source);
		JsonNode p = in.payload;

		ArrayNode costs = PaperInput.NODES.arrayNode();
		BigDecimal sum = BigDecimal.ZERO;
		boolean any = false;
		int n = 0;
		for (JsonNode line : p.path("proposal_cost_lines")) {
			if (!line.isObject()) {
				continue;
			}
			BigDecimal amount = PaperText.number(line.path("amount"));
			String description = text(line.path("description"));
			String note = text(line.path("note"));
			if (description == null && amount == null && note == null) {
				continue;
			}
			n++;
			if (amount != null) {
				any = true;
				sum = sum.add(amount);
			}
			ObjectNode l = costs.addObject();
			l.put("no", String.valueOf(n));
			l.put("description", orEmpty(description));
			l.put("amount", orEmpty(PaperText.number(amount)));
			l.put("note", orEmpty(note));
		}
		BigDecimal total = any ? sum : in.amount();

		List<JsonNode> used = new ArrayList<>();
		ArrayNode columns = PaperInput.NODES.arrayNode();
		if (!in.steps.isEmpty()) {
			JsonNode last = in.steps.getLast();
			used.add(last);
			columns.add(PaperInput.column(last, PaperText.upper(PaperInput.heading(last)), "Ngày phê duyệt"));
			JsonNode first = in.steps.getFirst();
			if (!used.contains(first)) {
				used.add(first);
				String heading = PaperInput.heading(first);
				columns.add(PaperInput.column(first, PaperText.upper(heading.isEmpty() ? "Trưởng phòng" : heading), "Ngày duyệt"));
			}
		}
		columns.add(in.requesterColumn("NGƯỜI TRÌNH", "Ngày trình"));
		String to = in.to();
		String who = !in.unit.isEmpty() ? in.unit : !in.requester.isEmpty() ? in.requester : "Tôi";

		ObjectNode d = PaperInput.NODES.objectNode();
		d.put("company", in.companyLine());
		d.put("department", PaperText.upper(in.unit));
		d.put("number", "Số: " + in.requestNo());
		d.put("date_line", PaperText.dateLine(in.created));
		d.put("title", "TỜ TRÌNH");
		d.put("subject", "V/v " + in.title());
		d.put("to", to);
		d.set("basis", list(text(p.path("proposal_basis")), l -> "- Căn cứ " + strip(BASIS_PREFIX, l) + ";"));
		d.put("intro", who + " kính trình " + to + " xem xét nội dung sau:");
		d.set("situation", list(text(p.path("proposal_situation")), l -> l));
		d.set("plan", list(text(p.path("proposal_plan")), l -> l));
		ObjectNode costBlock = d.putObject("costs");
		costBlock.set("lines", costs);
		costBlock.put("total", total == null ? DASH : PaperText.number(total));
		d.put("words", total == null ? DASH : PaperText.words(total));
		d.set("recommendation", list(text(p.path("proposal_recommendation")), l -> l));
		d.put("closing", "Kính trình " + to + " xem xét, phê duyệt./.");
		d.set("signers", columns);
		d.put("others", in.others(used));
		d.set("recipients", list(text(p.path("proposal_recipients")), l -> "- " + strip(DASH_PREFIX, l) + ";"));
		d.put("footer", "Mẫu TTVH · Số phiếu " + in.requestNo() + " · Phê duyệt điện tử trên OneBolt");
		return d;
	}

	private static String strip(Pattern prefix, String line) {
		return END_MARKS.matcher(prefix.matcher(line).replaceFirst("")).replaceFirst("");
	}

	private static ArrayNode list(String text, java.util.function.UnaryOperator<String> each) {
		ArrayNode out = PaperInput.NODES.arrayNode();
		PaperText.lines(text).forEach(l -> out.add(each.apply(l)));
		return out;
	}

}

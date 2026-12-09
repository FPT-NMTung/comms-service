package vn.com.boltx.comms.document.paper;

import static vn.com.boltx.comms.document.paper.PaperText.BLANK;
import static vn.com.boltx.comms.document.paper.PaperText.DASH;
import static vn.com.boltx.comms.document.paper.PaperText.number;
import static vn.com.boltx.comms.document.paper.PaperText.orEmpty;
import static vn.com.boltx.comms.document.paper.PaperText.text;
import static vn.com.boltx.comms.document.paper.PaperText.words;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Giấy đề nghị thanh toán / tạm ứng / hoàn ứng (template giay_de_nghi v1), variant PAYMENT, ADVANCE or SETTLEMENT. Counts
 * the way the front end's preview does: line subtotal round(quantity × unit price), VAT round(subtotal × rate / 100) with
 * rate 0, 5, 8 or 10 (anything else 0); the saved subtotal_before_vat / vat_amount win over the sums; no lines → the
 * request's amount. Advance: none for ADVANCE; applied_advance_amount when advance_ref is set, else 0 (PAYMENT) or unknown
 * (SETTLEMENT). Columns: the last approver, the chief accountant (role KTT) when not last, step 1 when neither, the
 * requester. Laid out like the front end's preview, its fixed company header included.
 */
@Component
public class GiayDeNghiPaper implements Paper {

	private static final Set<BigDecimal> VAT_RATES = Set.of(BigDecimal.ZERO, BigDecimal.valueOf(5), BigDecimal.valueOf(8),
			BigDecimal.TEN);
	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
	private static final String COMPANY = "CÔNG TY CỔ PHẦN BOLT HOLDINGS";

	private record Kind(String title, String reason, String item, String totalLabel, String ending, String intro) {
	}

	private static final Kind PAYMENT = new Kind("GIẤY ĐỀ NGHỊ THANH TOÁN", "Lý do thanh toán", "Danh mục thanh toán",
			"Tổng giá trị thanh toán", "thanh toán",
			"Trên cơ sở các qui định quản lý tài chính về chi phí và những phát sinh thực tế. Tôi xin được đề nghị thanh toán như sau:");
	private static final Kind ADVANCE = new Kind("GIẤY ĐỀ NGHỊ TẠM ỨNG", "Lý do tạm ứng", "Danh mục tạm ứng",
			"Tổng giá trị tạm ứng", "được tạm ứng",
			"Trên cơ sở các qui định quản lý tài chính, quản lý tạm ứng, tôi xin đề nghị tạm ứng với các nội dung như sau:");
	private static final Kind SETTLEMENT = new Kind("GIẤY ĐỀ NGHỊ HOÀN ỨNG", "Lý do hoàn ứng", "Danh mục đã chi",
			"Tổng giá trị thanh toán", "hoàn ứng",
			"Trên cơ sở các qui định quản lý tài chính, quản lý tạm ứng và chứng từ chi thực tế. Tôi xin được hoàn ứng như sau:");

	@Override
	public String template() {
		return "giay_de_nghi";
	}

	@Override
	public int version() {
		return 1;
	}

	@Override
	public ObjectNode build(JsonNode source) {
		PaperInput in = new PaperInput(source);
		JsonNode p = in.payload;
		String variant = in.variant == null ? "PAYMENT" : in.variant;
		Kind kind = switch (variant) {
			case "ADVANCE" -> ADVANCE;
			case "SETTLEMENT" -> SETTLEMENT;
			default -> PAYMENT;
		};

		ArrayNode lines = PaperInput.NODES.arrayNode();
		BigDecimal sumQ = BigDecimal.ZERO;
		BigDecimal sumSub = BigDecimal.ZERO;
		BigDecimal sumVat = BigDecimal.ZERO;
		int n = 0;
		for (JsonNode line : p.path("money_lines")) {
			if (!line.isObject()) {
				continue;
			}
			n++;
			BigDecimal q = PaperText.number(line.path("quantity"));
			BigDecimal price = PaperText.number(line.path("unit_price"));
			BigDecimal rate = vatRate(PaperText.number(line.path("vat_rate")));
			BigDecimal sub = PaperText.round(zero(q).multiply(zero(price)));
			BigDecimal vat = PaperText.round(sub.multiply(rate).divide(HUNDRED));
			sumQ = sumQ.add(zero(q));
			sumSub = sumSub.add(sub);
			sumVat = sumVat.add(vat);
			ObjectNode l = lines.addObject();
			l.put("no", String.valueOf(n));
			l.put("description", orEmpty(text(line.path("description"))));
			l.put("unit", orEmpty(text(line.path("unit"))));
			l.put("quantity", orEmpty(number(q)));
			l.put("unit_price", orEmpty(money(price)));
			l.put("subtotal", money(sub));
			l.put("vat", money(vat));
			l.put("total", money(sub.add(vat)));
			String lineNote = String.join(" · ", nonNull(text(line.path("note")), text(line.path("document_no"))));
			l.put("note", lineNote.isEmpty() ? DASH : lineNote);
		}

		BigDecimal total;
		BigDecimal subtotal;
		BigDecimal vatTotal;
		BigDecimal savedSub = PaperText.number(p.path("subtotal_before_vat"));
		BigDecimal savedVat = PaperText.number(p.path("vat_amount"));
		if (n > 0) {
			total = sumSub.add(sumVat);
			subtotal = savedSub != null ? savedSub : sumSub;
			vatTotal = savedVat != null ? savedVat : sumVat;
		}
		else {
			total = in.amount();
			subtotal = savedSub != null ? savedSub : total;
			vatTotal = savedVat != null ? savedVat : BigDecimal.ZERO;
		}

		String ref = text(p.path("advance_ref"));
		BigDecimal advance;
		if (kind == ADVANCE) {
			advance = BigDecimal.ZERO;
		}
		else if (ref == null) {
			advance = kind == SETTLEMENT ? null : BigDecimal.ZERO;
		}
		else {
			BigDecimal applied = PaperText.number(p.path("applied_advance_amount"));
			advance = applied != null ? applied : BigDecimal.ZERO;
		}
		BigDecimal diff = total == null || advance == null ? null : total.subtract(advance);
		BigDecimal payable = diff == null ? null : diff.max(BigDecimal.ZERO);
		boolean cash = "Tiền mặt".equals(text(p.path("receive_method")));

		List<JsonNode> used = new ArrayList<>();
		ArrayNode columns = PaperInput.NODES.arrayNode();
		if (!in.steps.isEmpty()) {
			JsonNode last = in.steps.getLast();
			used.add(last);
			columns.add(PaperInput.column(last, PaperText.upper(PaperInput.heading(last)), "Ngày phê duyệt"));
			JsonNode ktt = in.steps.reversed().stream()
					.filter(s -> "KTT".equals(PaperInput.roleCode(s)) && !used.contains(s)).findFirst().orElse(null);
			if (ktt != null) {
				used.add(ktt);
				columns.add(PaperInput.column(ktt, "KẾ TOÁN TRƯỞNG", "Ngày kiểm tra"));
			}
			JsonNode first = in.steps.getFirst();
			if (!used.contains(first)) {
				used.add(first);
				columns.add(PaperInput.column(first, "PHỤ TRÁCH BỘ PHẬN", "Ngày xác nhận"));
			}
		}
		columns.add(in.requesterColumn("NGƯỜI ĐỀ NGHỊ", "Ngày đề nghị"));
		columns.forEach(c -> ((ObjectNode) c).remove(List.of("position", "unit", "signed_at")));
		String to = in.to();

		ArrayNode extra = PaperInput.NODES.arrayNode();
		extra.add("1. Theo điều khoản: Hợp đồng số " + or(text(p.path("contract_number")), BLANK) + " ký ngày "
				+ or(PaperText.date(text(p.path("contract_date"))), BLANK) + " giữa " + or(text(p.path("contract_parties")), BLANK));
		List<String> basis = nonNull(text(p.path("basis")), text(p.path("basis_number")));
		if (!basis.isEmpty()) {
			extra.add("2. Căn cứ: " + String.join(" · ", basis));
		}
		String deadline = PaperText.date(text(p.path("settle_deadline")));
		if (kind == ADVANCE && deadline != null) {
			extra.add("Hạn hoàn ứng: " + deadline);
		}
		String note = text(in.request.path("note"));
		if (note != null) {
			extra.add("Ghi chú: " + note);
		}

		ObjectNode d = PaperInput.NODES.objectNode();
		d.put("company", COMPANY);
		d.put("date_line", PaperText.dateLine(in.created));
		d.put("title", kind.title());
		d.put("to", to);
		d.put("requester", in.requester);
		d.put("position", in.position);
		d.put("department", in.unit);
		d.put("project", in.project);
		d.put("intro", kind.intro());
		d.put("reason_label", kind.reason());
		d.put("reason", in.title());
		ObjectNode table = d.putObject("table");
		table.put("item", kind.item());
		table.put("total_label", kind.totalLabel());
		table.put("currency", or(text(in.request.path("currency")), "VND"));
		table.set("lines", lines);
		table.put("quantity", n > 0 ? number(sumQ) : "");
		table.put("subtotal", or(money(subtotal), DASH));
		table.put("vat", or(money(vatTotal), DASH));
		table.put("total", or(money(total), DASH));
		d.put("words", or(words(total), DASH));
		ObjectNode adv = d.putObject("advance");
		adv.put("show", kind != ADVANCE);
		adv.put("label", "Số tiền đã tạm ứng" + (ref == null ? "" : " (" + ref + ")"));
		adv.put("amount", or(money(advance), DASH));
		adv.put("remain", diff == null ? DASH : diff.signum() < 0 ? "(" + money(diff.negate()) + ")" : money(diff));
		ObjectNode transfer = d.putObject("transfer");
		transfer.put("show", !cash);
		transfer.put("date", or(PaperText.date(text(p.path("transfer_date"))), DASH));
		transfer.put("payee", or(text(p.path("payee_name")), DASH));
		transfer.put("account", or(text(p.path("payee_account")), DASH));
		transfer.put("bank", or(text(p.path("recipient_bank")), DASH));
		transfer.put("amount", or(money(payable), DASH));
		transfer.put("words", or(words(payable), DASH));
		transfer.put("content", or(text(p.path("transfer_content")), DASH));
		ObjectNode cashNode = d.putObject("cash");
		cashNode.put("show", cash);
		cashNode.put("amount", or(money(payable), DASH));
		d.set("extra", extra);
		d.put("closing", "Kính đề nghị " + to + " duyệt cho tôi " + kind.ending() + ". Trân trọng cảm ơn");
		d.set("signers", columns);
		d.put("tracking_code", or(text(p.path("tracking_code")), DASH));
		d.put("footer", "Số phiếu " + in.requestNo());
		d.put("footer_right", "Phê duyệt điện tử trên OneBolt");
		return d;
	}

	private static BigDecimal vatRate(BigDecimal rate) {
		return rate != null && VAT_RATES.stream().anyMatch(r -> r.compareTo(rate) == 0) ? rate : BigDecimal.ZERO;
	}

	private static String money(BigDecimal v) {
		return v == null ? null : number(v) + " đ";
	}

	private static BigDecimal zero(BigDecimal v) {
		return v == null ? BigDecimal.ZERO : v;
	}

	private static String or(String v, String otherwise) {
		return v == null ? otherwise : v;
	}

	private static List<String> nonNull(String... values) {
		return java.util.Arrays.stream(values).filter(Objects::nonNull).toList();
	}

}

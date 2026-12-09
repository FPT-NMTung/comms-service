package vn.com.boltx.comms.document.paper;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class GiayDeNghiPaperTests {

	static final GiayDeNghiPaper PAPER = new GiayDeNghiPaper();

	static List<String> headings(JsonNode d) {
		List<String> out = new ArrayList<>();
		d.path("signers").forEach(s -> out.add(s.path("heading").asString()));
		return out;
	}

	@Test
	void paymentWithLinesAdvanceAndTransfer() {
		JsonNode d = PAPER.build(PaperFixtures.input("giay_de_nghi"));

		assertThat(d.path("title").asString()).isEqualTo("GIẤY ĐỀ NGHỊ THANH TOÁN");
		assertThat(d.path("company").asString()).isEqualTo("BOLT HOLDINGS");
		assertThat(d.path("date_line").asString()).isEqualTo("Ngày 08 tháng 12 năm 2026");
		assertThat(d.path("to").asString()).isEqualTo("Giám đốc");
		assertThat(d.path("requester").asString()).isEqualTo("Trần Quốc Bảo");
		assertThat(d.path("position").asString()).isEqualTo("Chuyên viên mua hàng");
		assertThat(d.path("department").asString()).isEqualTo("Ban Mua hàng");
		assertThat(d.path("reason_label").asString()).isEqualTo("Lý do thanh toán");

		JsonNode lines = d.path("table").path("lines");
		assertThat(lines.size()).isEqualTo(3);
		assertThat(lines.get(0).toString()).contains("\"subtotal\":\"3.000.000\"", "\"vat\":\"300.000\"",
				"\"total\":\"3.300.000\"", "\"note\":\"Đợt 1 · HĐ 12\"");
		assertThat(lines.get(1).toString()).contains("\"quantity\":\"1\"", "\"vat\":\"0\"", "\"total\":\"500.000\"");
		assertThat(lines.get(2).toString()).contains("\"quantity\":\"\"", "\"unit_price\":\"\"", "\"total\":\"0\"");
		assertThat(d.path("table").toString()).contains("\"subtotal\":\"3.500.000\"", "\"vat\":\"300.000\"",
				"\"total\":\"3.800.000\"", "\"currency\":\"VND\"", "\"quantity\":\"3\"");
		assertThat(d.path("words").asString()).isEqualTo("Ba triệu tám trăm nghìn đồng chẵn");

		assertThat(d.path("advance").toString()).contains("\"show\":true", "\"label\":\"Số tiền đã tạm ứng (TU-01)\"",
				"\"amount\":\"1.000.000\"", "\"remain\":\"2.800.000\"");
		assertThat(d.path("transfer").toString()).contains("\"show\":true", "\"amount\":\"2.800.000\"",
				"\"date\":\"17/12/2026\"", "\"payee\":\"Công ty Vật tư A\"",
				"\"words\":\"Hai triệu tám trăm nghìn đồng chẵn\"");
		assertThat(d.path("cash").path("show").asBoolean()).isFalse();

		assertThat(d.path("extra").toString()).isEqualTo("[\"1. Theo điều khoản: Hợp đồng số 12/2026/HĐ ký ngày … giữa …\","
				+ "\"2. Căn cứ: Tờ trình · TTR-01\",\"Ghi chú: Gấp\"]");
		assertThat(d.path("closing").asString()).isEqualTo("Kính đề nghị Giám đốc duyệt cho tôi thanh toán. Trân trọng cảm ơn");
		assertThat(d.path("tracking_code").asString()).isEqualTo("QL-77");
		assertThat(d.path("footer").asString()).isEqualTo("Số phiếu PD2026-000132 · Phê duyệt điện tử trên OneBolt");
	}

	@Test
	void columnsLastApproverChiefAccountantStepOneRequester() {
		JsonNode d = PAPER.build(PaperFixtures.input("giay_de_nghi"));

		assertThat(headings(d)).containsExactly("GIÁM ĐỐC", "KẾ TOÁN TRƯỞNG", "PHỤ TRÁCH BỘ PHẬN", "NGƯỜI ĐỀ NGHỊ");
		assertThat(d.path("signers").get(1).toString()).contains("\"name\":\"Hoàng Thu Hà\"", "\"position\":\"Kiến trúc sư\"",
				"\"date_label\":\"Ngày kiểm tra\"");
		assertThat(d.path("signers").get(2).toString()).contains("\"name\":\"Mạc Văn Thắng\"", "\"unit\":\"Phòng S108\"");
		assertThat(d.path("signers").get(3).toString()).contains("\"signed_at\":\"08/12/2026 10:20\"", "\"date\":\"08/12/2026\"");
		assertThat(d.path("signers").get(0).has("step_no")).isFalse();
		assertThat(d.path("others").asString()).isEqualTo("Ban kiểm toán: Võ Thanh Mai – 08/12/2026 12:00");
	}

	@Test
	void settlementWithoutAdvanceIsUnknownAndCashShowsNoTransfer() {
		ObjectNode input = PaperFixtures.input("giay_de_nghi");
		input.put("variant", "SETTLEMENT");
		PaperFixtures.payload(input).remove("advance_ref");
		PaperFixtures.payload(input).put("receive_method", "Tiền mặt");

		JsonNode d = PAPER.build(input);

		assertThat(d.path("title").asString()).isEqualTo("GIẤY ĐỀ NGHỊ HOÀN ỨNG");
		assertThat(d.path("advance").toString()).contains("\"label\":\"Số tiền đã tạm ứng\"", "\"amount\":\"—\"",
				"\"remain\":\"—\"");
		assertThat(d.path("cash").toString()).contains("\"show\":true", "\"amount\":\"—\"");
		assertThat(d.path("transfer").path("show").asBoolean()).isFalse();
	}

	@Test
	void advanceHasNoAdvanceBlockAndADeadline() {
		ObjectNode input = PaperFixtures.input("giay_de_nghi");
		input.put("variant", "ADVANCE");
		PaperFixtures.payload(input).put("receive_method", "Tiền mặt").put("settle_deadline", "2027-01-15");

		JsonNode d = PAPER.build(input);

		assertThat(d.path("title").asString()).isEqualTo("GIẤY ĐỀ NGHỊ TẠM ỨNG");
		assertThat(d.path("advance").path("show").asBoolean()).isFalse();
		assertThat(d.path("cash").path("amount").asString()).isEqualTo("3.800.000");
		assertThat(d.path("extra").toString()).contains("Hạn hoàn ứng: 15/01/2027");
	}

	@Test
	void moreAdvanceThanSpentShowsWhatComesBack() {
		ObjectNode input = PaperFixtures.input("giay_de_nghi");
		PaperFixtures.payload(input).put("applied_advance_amount", "5000000");

		JsonNode d = PAPER.build(input);

		assertThat(d.path("advance").path("remain").asString()).isEqualTo("(1.200.000)");
		assertThat(d.path("transfer").path("amount").asString()).isEqualTo("0");
	}

	@Test
	void withoutLinesTheRequestAmountAndSavedTotalsAreUsed() {
		ObjectNode input = PaperFixtures.input("giay_de_nghi");
		PaperFixtures.payload(input).remove("money_lines");
		PaperFixtures.payload(input).put("vat_amount", 100000);

		JsonNode d = PAPER.build(input);

		assertThat(d.path("table").toString()).contains("\"lines\":[]", "\"quantity\":\"\"", "\"subtotal\":\"3.800.000\"",
				"\"vat\":\"100.000\"", "\"total\":\"3.800.000\"");
	}

	@Test
	void anEmptyInputStillBuildsAPaper() {
		JsonNode d = PAPER.build(PaperFixtures.JSON.readTree("{}"));

		assertThat(d.path("company").asString()).isEqualTo("CÔNG TY CỔ PHẦN BOLT HOLDINGS");
		assertThat(d.path("to").asString()).isEqualTo("Phụ trách bộ phận");
		assertThat(d.path("table").path("total").asString()).isEqualTo("—");
		assertThat(d.path("words").asString()).isEqualTo("—");
		assertThat(headings(d)).containsExactly("NGƯỜI ĐỀ NGHỊ");
		assertThat(d.path("others").isNull()).isTrue();
	}

}

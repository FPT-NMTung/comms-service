package vn.com.boltx.comms.document.paper;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class ToTrinhVanHanhPaperTests {

	static final ToTrinhVanHanhPaper PAPER = new ToTrinhVanHanhPaper();

	@Test
	void basisSectionsCostsRecipients() {
		JsonNode d = PAPER.build(PaperFixtures.input("to_trinh_van_hanh"));

		assertThat(d.path("subject").asString()).isEqualTo("V/v Mua máy in");
		assertThat(d.path("department").asString()).isEqualTo("BAN MUA HÀNG");
		assertThat(d.path("number").asString()).isEqualTo("Số: PD2026-000132");
		assertThat(d.path("basis").toString()).isEqualTo("[\"- Căn cứ Quy chế chi tiêu;\",\"- Căn cứ Nhu cầu phòng;\"]");
		assertThat(d.path("situation").toString()).isEqualTo("[\"Máy in hỏng.\",\"Cần thay.\"]");
		assertThat(d.path("intro").asString()).isEqualTo("Ban Mua hàng kính trình Giám đốc xem xét nội dung sau:");
		assertThat(d.path("costs").path("lines").size()).isEqualTo(2);
		assertThat(d.path("costs").path("total").asString()).isEqualTo("12.500.000");
		assertThat(d.path("words").asString()).isEqualTo("Mười hai triệu năm trăm nghìn đồng chẵn");
		assertThat(d.path("recipients").toString()).isEqualTo("[\"- Như trên;\",\"- Lưu VT;\"]");
		assertThat(d.path("closing").asString()).isEqualTo("Kính trình Giám đốc xem xét, phê duyệt./.");
	}

	@Test
	void threeColumnsAndTheRestOnOneLine() {
		JsonNode d = PAPER.build(PaperFixtures.input("to_trinh_van_hanh"));

		assertThat(d.path("signers").findValuesAsString("heading")).containsExactly("GIÁM ĐỐC", "TRƯỞNG PHÒNG", "NGƯỜI TRÌNH");
		assertThat(d.path("others").asString()).startsWith("Kế toán trưởng: Hoàng Thu Hà – ");
	}

	@Test
	void noAmountInAnyLineTakesTheRequestAmount() {
		ObjectNode input = PaperFixtures.input("to_trinh_van_hanh");
		PaperFixtures.payload(input).putArray("proposal_cost_lines").addObject().put("description", "Máy in");

		JsonNode d = PAPER.build(input);

		assertThat(d.path("costs").path("total").asString()).isEqualTo("999");
		assertThat(d.path("costs").path("lines").get(0).path("amount").asString()).isEmpty();
	}

}

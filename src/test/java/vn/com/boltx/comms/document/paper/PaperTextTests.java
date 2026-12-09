package vn.com.boltx.comms.document.paper;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class PaperTextTests {

	static final JsonMapper JSON = JsonMapper.builder().build();

	static String words(long n) {
		return PaperText.words(BigDecimal.valueOf(n));
	}

	@Test
	void amountsInWords() {
		assertThat(words(5)).isEqualTo("Năm đồng");
		assertThat(words(15)).isEqualTo("Mười lăm đồng");
		assertThat(words(21)).isEqualTo("Hai mươi mốt đồng");
		assertThat(words(24)).isEqualTo("Hai mươi tư đồng");
		assertThat(words(25)).isEqualTo("Hai mươi lăm đồng");
		assertThat(words(105)).isEqualTo("Một trăm lẻ năm đồng");
		assertThat(words(1_005_000)).isEqualTo("Một triệu không trăm lẻ năm nghìn đồng chẵn");
		assertThat(words(3_800_000)).isEqualTo("Ba triệu tám trăm nghìn đồng chẵn");
		assertThat(words(1_000_000_000)).isEqualTo("Một tỷ đồng chẵn");
		assertThat(words(2_000_000_001_000L)).isEqualTo("Hai nghìn tỷ không trăm lẻ một nghìn đồng chẵn");
		assertThat(words(0)).isEqualTo("Không đồng");
		assertThat(PaperText.words(null)).isNull();
	}

	@Test
	void numbersAsPrinted() {
		assertThat(PaperText.number(new BigDecimal("1234567.5"))).isEqualTo("1.234.567,5");
		assertThat(PaperText.number(new BigDecimal("1E+6"))).isEqualTo("1.000.000");
		assertThat(PaperText.number(new BigDecimal("3800000.00"))).isEqualTo("3.800.000");
		assertThat(PaperText.number(BigDecimal.ZERO)).isEqualTo("0");
		assertThat(PaperText.number(new BigDecimal("-1500"))).isEqualTo("-1.500");
		assertThat(PaperText.number((BigDecimal) null)).isNull();
	}

	@Test
	void payloadNumbersNeverFail() {
		assertThat(PaperText.number(JSON.readTree("1500000"))).isEqualByComparingTo("1500000");
		assertThat(PaperText.number(JSON.readTree("0.1"))).isEqualTo(new BigDecimal("0.1"));
		assertThat(PaperText.number(JSON.readTree("\" 8 \""))).isEqualByComparingTo("8");
		assertThat(PaperText.number(JSON.readTree("\"1.000\""))).isEqualByComparingTo("1");
		for (String bad : new String[] { "\"KCT\"", "\"1.000.000\"", "\"\"", "null", "{}", "\"abc\"" }) {
			assertThat(PaperText.number(JSON.readTree(bad))).as(bad).isNull();
		}
	}

	@Test
	void roundsHalvesAwayFromZero() {
		assertThat(PaperText.round(new BigDecimal("2.5"))).isEqualByComparingTo("3");
		assertThat(PaperText.round(new BigDecimal("-2.5"))).isEqualByComparingTo("-3");
	}

	@Test
	void dates() {
		assertThat(PaperText.date("2026-12-17")).isEqualTo("17/12/2026");
		assertThat(PaperText.date("2026-12-17T00:00:00.000Z")).isEqualTo("17/12/2026");
		assertThat(PaperText.date(" cuối tháng ")).isEqualTo("cuối tháng");
		assertThat(PaperText.date(" ")).isNull();
		assertThat(PaperText.dateLine(PaperText.time(JSON.readTree("\"2026-12-07T18:30:00Z\""))))
			.isEqualTo("Ngày 08 tháng 12 năm 2026");
		assertThat(PaperText.time(JSON.readTree("\"x\""))).isNull();
	}

}

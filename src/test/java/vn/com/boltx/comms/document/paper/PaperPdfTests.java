package vn.com.boltx.comms.document.paper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import vn.com.boltx.comms.document.DocumentPdfTests;
import vn.com.boltx.comms.document.DocumentService;
import vn.com.boltx.comms.document.PdfTemplates;
import vn.com.boltx.comms.document.TestTemplates;
import vn.com.boltx.comms.integration.common.IntegrationException;

class PaperPdfTests {

	static ObjectNode row(String template, JsonNode data) {
		ObjectNode row = PaperFixtures.JSON.createObjectNode().put("template", template).put("version", 1);
		row.set("data", data);
		return row;
	}

	static String text(byte[] pdf) throws Exception {
		try (PDDocument doc = Loader.loadPDF(pdf)) {
			return new PDFTextStripper().getText(doc).replaceAll("\\s+", " ");
		}
	}

	/** What approval queues, through the paper and its template, on one A4 page; previews in target/preview. */
	@ParameterizedTest
	@ValueSource(strings = { "giay_de_nghi", "to_trinh_van_hanh" })
	void approvalsInputPrintsOnOnePage(String template) throws Exception {
		byte[] pdf = DocumentPdfTests.documents().render(row(template, PaperFixtures.input(template)));

		Path out = Files.createDirectories(Path.of("target/preview"));
		Files.write(out.resolve(template + "-input.pdf"), pdf);
		try (PDDocument doc = Loader.loadPDF(pdf)) {
			ImageIO.write(new PDFRenderer(doc).renderImageWithDPI(0, 110), "png", out.resolve(template + "-input.png").toFile());
			assertThat(doc.getNumberOfPages()).isEqualTo(1);
		}
		assertThat(text(pdf)).contains("Hoàng Thu Hà", "PD2026-000132",
				template.equals("giay_de_nghi") ? "Phê duyệt điện tử trên OneBolt" : "Trang 1/1");
	}

	static DocumentService failing() {
		Paper broken = new Paper() {
			@Override
			public String template() {
				return "giay_de_nghi";
			}

			@Override
			public int version() {
				return 1;
			}

			@Override
			public ObjectNode build(JsonNode input) {
				throw new IllegalStateException("hỏng");
			}
		};
		return new DocumentService(new PdfTemplates(TestTemplates.files()), DocumentPdfTests.pdf(), List.of(broken));
	}

	@Test
	void aPaperThatCannotPrintFallsBackToTheGenericOne() throws Exception {
		ObjectNode row = row("giay_de_nghi", PaperFixtures.input("giay_de_nghi"));
		row.putObject("fallback").put("template", "to_trinh_ho_so").put("version", 1)
			.set("data", PaperFixtures.JSON.readTree(TestTemplates.text("pdf/to_trinh_ho_so/v1.sample.json")));

		assertThat(text(failing().render(row))).contains("TỜ TRÌNH");
	}

	@Test
	void withoutFallbackThePapersErrorStands() {
		ObjectNode row = row("giay_de_nghi", PaperFixtures.input("giay_de_nghi"));

		assertThatThrownBy(() -> failing().render(row)).hasMessage("hỏng");
	}

	@Test
	void aTemplateWithoutPaperPrintsItsDataAsSent() throws Exception {
		JsonNode sample = PaperFixtures.JSON.readTree(TestTemplates.text("pdf/to_trinh_ho_so/v1.sample.json"));

		assertThat(text(DocumentPdfTests.documents().render(row("to_trinh_ho_so", sample)))).contains("TỜ TRÌNH");
		assertThatThrownBy(() -> DocumentPdfTests.documents().render(row("khong_co", sample)))
			.isInstanceOf(IntegrationException.class);
	}

}

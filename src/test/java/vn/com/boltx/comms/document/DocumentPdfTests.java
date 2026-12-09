package vn.com.boltx.comms.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.com.boltx.comms.document.paper.GiayDeNghiPaper;
import vn.com.boltx.comms.document.paper.ToTrinhVanHanhPaper;
import vn.com.boltx.comms.integration.common.IntegrationException;

public class DocumentPdfTests {

	static final JsonMapper JSON = JsonMapper.builder().build();
	static final Pattern SAMPLE = Pattern.compile("pdf/([a-z0-9_]+)/v(\\d+)\\.sample\\.json$");

	// Vietnamese-capable fonts: Times New Roman from Windows on a dev machine; the service ships its own copy.
	public static PdfService pdf() {
		File dir = new File("C:/Windows/Fonts");
		assumeTrue(new File(dir, "times.ttf").exists(), "no Times New Roman on this machine");
		return new PdfService(new PdfProperties(new FileSystemResource(new File(dir, "times.ttf")),
				new FileSystemResource(new File(dir, "timesbd.ttf")), new FileSystemResource(new File(dir, "timesi.ttf"))));
	}

	public static DocumentService documents() {
		return new DocumentService(new PdfTemplates(TestTemplates.files()), pdf(),
				List.of(new GiayDeNghiPaper(), new ToTrinhVanHanhPaper()));
	}

	static void texts(JsonNode node, List<String> out) {
		if (node.isString()) {
			out.add(node.asString());
		}
		else {
			node.forEach(child -> texts(child, out));
		}
	}

	static String squeeze(String s) {
		return s.replaceAll("\\s+", "");
	}

	/** Every template that has a sample renders, and every text of its sample shows up in the PDF. */
	@TestFactory
	Stream<DynamicTest> everyTemplateRendersItsSample() throws IOException {
		Resource[] samples = new PathMatchingResourcePatternResolver().getResources("file:templates/pdf/*/v*.sample.json");
		assertThat(samples).isNotEmpty();
		List<DynamicTest> tests = new ArrayList<>();
		for (Resource sample : samples) {
			Matcher m = SAMPLE.matcher(sample.getURL().toString());
			assertThat(m.find()).as(sample.getURL().toString()).isTrue();
			String code = m.group(1);
			int version = Integer.parseInt(m.group(2));
			JsonNode data = JSON.readTree(sample.getInputStream());
			tests.add(DynamicTest.dynamicTest(code + " v" + version, () -> {
				byte[] bytes = documents().render(code, version, data);

				assertThat(new String(bytes, 0, 5)).isEqualTo("%PDF-");
				Path out = Path.of("target/preview");
				Files.createDirectories(out);
				Files.write(out.resolve(code + "-v" + version + ".pdf"), bytes);
				try (PDDocument doc = Loader.loadPDF(bytes)) {
					BufferedImage page = new PDFRenderer(doc).renderImageWithDPI(0, 110);
					ImageIO.write(page, "png", out.resolve(code + "-v" + version + ".png").toFile());
					String shown = squeeze(new PDFTextStripper().getText(doc));
					List<String> given = new ArrayList<>();
					texts(data, given);
					given.stream().filter(t -> !t.isBlank()).forEach(t -> assertThat(shown).as(t).contains(squeeze(t)));
					assertThat(shown).contains(data.has("footer_right") ? squeeze(data.path("footer_right").asString()) : "Trang1/");
				}
			}));
		}
		return tests.stream();
	}

	static JsonNode tuTrinh() throws IOException {
		return JSON.readTree(TestTemplates.text("pdf/to_trinh/v1.sample.json"));
	}

	@Test
	void sentTextIsEscapedNotTakenAsMarkup() throws Exception {
		tools.jackson.databind.node.ObjectNode d = (tools.jackson.databind.node.ObjectNode) tuTrinh();
		d.put("title", "A <b>&</b> \"B\"");
		d.put("footer", "Q&A \"x\" <y>");

		String html = new PdfTemplates(TestTemplates.files()).render("to_trinh", 1, d);

		assertThat(html).contains("A &lt;b&gt;&amp;&lt;/b&gt; &quot;B&quot;").doesNotContain("<b>&</b>");
		try (PDDocument doc = Loader.loadPDF(pdf().render(html))) {
			String text = new PDFTextStripper().getText(doc);
			assertThat(text).contains("A <b>&</b> \"B\"").contains("Q&A \"x\" <y>");
		}
	}

	@Test
	void missingRequiredDataIsAFinalErrorThatNamesIt() throws Exception {
		tools.jackson.databind.node.ObjectNode d = (tools.jackson.databind.node.ObjectNode) tuTrinh();
		d.remove("title");
		((tools.jackson.databind.node.ObjectNode) d.path("company")).put("name", " ");
		d.putArray("signers");

		assertThatThrownBy(() -> new PdfTemplates(TestTemplates.files()).render("to_trinh", 1, d))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> {
					assertThat(ex.retryable()).isFalse();
					assertThat(ex.getMessage()).contains("title", "company.name", "signers").doesNotContain("sections");
				});
	}

	@Test
	void anUnknownTemplateOrVersionIsAFinalError() throws Exception {
		PdfTemplates templates = new PdfTemplates(TestTemplates.files());
		JsonNode d = tuTrinh();

		for (Object[] bad : new Object[][] { { "khong_co", 1 }, { "to_trinh", 99 }, { "../x", 1 }, { "to_trinh", 0 } }) {
			assertThatThrownBy(() -> templates.render((String) bad[0], (int) bad[1], d))
					.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse());
		}
	}

	@Test
	void aMissingFontIsAFinalError() {
		PdfService noFont = new PdfService(new PdfProperties(new FileSystemResource("nope/regular.ttf"),
				new FileSystemResource("nope/bold.ttf"), new FileSystemResource("nope/italic.ttf")));

		assertThatThrownBy(() -> noFont.render("<html><body>x</body></html>"))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse());
	}

}

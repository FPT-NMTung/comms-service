package vn.com.boltx.comms.document;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;
import org.thymeleaf.exceptions.TemplateEngineException;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;

import tools.jackson.databind.JsonNode;
import vn.com.boltx.comms.integration.common.IntegrationException;

/**
 * Fills a PDF template with the data of a document. Templates are XHTML files in {@code pdf/<code>/v<version>.html}
 * (Thymeleaf, shared pieces in {@code pdf/_shared/}) of the template folder ({@link TemplateFiles}); a layout that needs
 * other data is a new version. {@code pdf/<code>/v<version>.required.txt} lists the data fields (dotted paths) the
 * template cannot do without. The data is shown as given: nothing is calculated or reformatted here, and every value is escaped.
 * In a template the data is {@code d}, the stylesheet {@code css} and the logo {@code logo}.
 */
@Component
public class PdfTemplates {

	private static final String BASE = "pdf/";

	private final SpringTemplateEngine engine = new SpringTemplateEngine();
	private final TemplateFiles files;

	public PdfTemplates(TemplateFiles files) {
		this.files = files;
		files.configure(engine, BASE, TemplateMode.XML);
	}

	public String render(String code, int version, JsonNode data) {
		if (!data.isObject()) {
			throw IntegrationException.permanent("Dữ liệu tài liệu phải là object JSON");
		}
		String name = templateName(code, version);
		checkRequired(name, data);
		Context context = new Context();
		context.setVariable("d", TemplateData.plain(data));
		context.setVariable("logo", "data:image/png;base64," + Base64.getEncoder().encodeToString(files.read("logo/bolt-holdings.png")));
		context.setVariable("css", new String(files.read(BASE + "_shared/base.css"), StandardCharsets.UTF_8)
				+ pageCss(data.path("footer").asString(""), data.path("footer_right").asString("")));
		try {
			return engine.process(name, context);
		}
		catch (TemplateEngineException ex) {
			throw IntegrationException.permanent("Không dựng được mẫu " + name + ": " + ex.getMessage());
		}
	}

	private String templateName(String code, int version) {
		if (code == null || !code.matches("[a-z][a-z0-9_]*") || version < 1) {
			throw IntegrationException.permanent("Mẫu tài liệu không hợp lệ: " + code + " v" + version);
		}
		String name = code + "/v" + version;
		if (!files.exists(BASE + name + ".html")) {
			throw IntegrationException.permanent("Không có mẫu tài liệu " + name);
		}
		return name;
	}

	private void checkRequired(String name, JsonNode data) {
		List<String> missing = TemplateData.missing(files.text(BASE + name + ".required.txt"), data);
		if (!missing.isEmpty()) {
			throw IntegrationException.permanent("Mẫu " + name + " thiếu dữ liệu bắt buộc: " + String.join(", ", missing));
		}
	}

	// The footer and the page number live in @page margin boxes, which only CSS can fill; the footer text becomes a CSS
	// string, then is escaped for the XML the stylesheet sits in. footer_right, when given, replaces the page number.
	private static String pageCss(String footer, String right) {
		String rightContent = right.isEmpty() ? "\"Trang \" counter(page) \"/\" counter(pages)" : cssString(right);
		return "\n@page { @bottom-left { content: " + cssString(footer) + "; font-family: Body; font-size: 7.5pt; color: #6b7280; }"
				+ " @bottom-right { content: " + rightContent + "; font-family: Body; font-size: 7.5pt; color: #6b7280; } }\n";
	}

	private static String cssString(String text) {
		String css = text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
		return "\"" + css.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "\"";
	}

}

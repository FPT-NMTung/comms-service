package vn.com.boltx.comms.document;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;
import org.thymeleaf.exceptions.TemplateInputException;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import tools.jackson.databind.JsonNode;
import vn.com.boltx.comms.integration.common.IntegrationException;

/**
 * Fills a PDF template with the data of a document. Templates are XHTML files in {@code pdf/<code>/v<version>.html}
 * (Thymeleaf, shared pieces in {@code pdf/_shared/}); a template is never changed once issued, a new layout is a new
 * version. {@code pdf/<code>/v<version>.required.txt} lists the data fields (dotted paths) the template cannot do
 * without. The data is shown as given: nothing is calculated or reformatted here, and every value is escaped.
 * In a template the data is {@code d}, the stylesheet {@code css} and the logo {@code logo}.
 */
@Component
public class PdfTemplates {

	private static final String BASE = "pdf/";

	private final SpringTemplateEngine engine = new SpringTemplateEngine();
	private final String logo;
	private final String baseCss;

	public PdfTemplates() {
		ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
		resolver.setPrefix(BASE);
		resolver.setSuffix(".html");
		resolver.setTemplateMode(TemplateMode.XML);
		resolver.setCharacterEncoding("UTF-8");
		resolver.setCacheable(true);
		engine.setTemplateResolver(resolver);
		this.logo = "data:image/png;base64," + Base64.getEncoder().encodeToString(read("logo/bolt-holdings.png"));
		this.baseCss = new String(read(BASE + "_shared/base.css"), StandardCharsets.UTF_8);
	}

	public String render(String code, int version, JsonNode data) {
		if (!data.isObject()) {
			throw IntegrationException.permanent("Dữ liệu tài liệu phải là object JSON");
		}
		String name = templateName(code, version);
		checkRequired(name, data);
		Context context = new Context();
		context.setVariable("d", plain(data));
		context.setVariable("logo", logo);
		context.setVariable("css", baseCss + pageCss(data.path("footer").asString("")));
		try {
			return engine.process(name, context);
		}
		catch (TemplateInputException ex) {
			throw IntegrationException.permanent("Không dựng được mẫu " + name + ": " + ex.getMessage());
		}
	}

	// A field the sender left out reads as empty in the template, not as an error: SpEL would refuse a missing map key.
	@SuppressWarnings("serial")
	private static final class Lenient extends LinkedHashMap<String, Object> {

		@Override
		public boolean containsKey(Object key) {
			return true;
		}

	}

	private static Object plain(JsonNode node) {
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

	private static String templateName(String code, int version) {
		if (code == null || !code.matches("[a-z][a-z0-9_]*") || version < 1) {
			throw IntegrationException.permanent("Mẫu tài liệu không hợp lệ: " + code + " v" + version);
		}
		String name = code + "/v" + version;
		if (!new ClassPathResource(BASE + name + ".html").exists()) {
			throw IntegrationException.permanent("Không có mẫu tài liệu " + name);
		}
		return name;
	}

	private void checkRequired(String name, JsonNode data) {
		ClassPathResource file = new ClassPathResource(BASE + name + ".required.txt");
		if (!file.exists()) {
			return;
		}
		List<String> missing = new String(read(BASE + name + ".required.txt"), StandardCharsets.UTF_8).lines()
				.map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#"))
				.filter(path -> isBlank(data, path)).toList();
		if (!missing.isEmpty()) {
			throw IntegrationException.permanent("Mẫu " + name + " thiếu dữ liệu bắt buộc: " + String.join(", ", missing));
		}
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

	// The footer and the page number live in @page margin boxes, which only CSS can fill; the footer text becomes a CSS
	// string, then is escaped for the XML the stylesheet sits in.
	private static String pageCss(String footer) {
		String css = footer.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
		String escaped = css.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
		return "\n@page { @bottom-left { content: \"" + escaped + "\"; font-family: Body; font-size: 7.5pt; color: #6b7280; }"
				+ " @bottom-right { content: \"Trang \" counter(page) \"/\" counter(pages); font-family: Body; font-size: 7.5pt;"
				+ " color: #6b7280; } }\n";
	}

	private static byte[] read(String path) {
		try (InputStream in = new ClassPathResource(path).getInputStream()) {
			return in.readAllBytes();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}

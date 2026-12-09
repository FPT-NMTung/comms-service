package vn.com.boltx.comms.document;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import vn.com.boltx.comms.document.paper.Paper;
import vn.com.boltx.comms.integration.common.IntegrationException;

/**
 * A document as PDF bytes: the template of that code and version filled with its data. A template with a {@link Paper}
 * gets the data its paper builds from what was sent; when that paper cannot be printed, the row's {@code fallback}
 * {template, version, data} is printed instead, so the request still gets a document.
 */
@Component
public class DocumentService {

	private static final Logger log = LoggerFactory.getLogger(DocumentService.class);

	private final PdfTemplates templates;
	private final PdfService pdf;
	private final Map<String, Paper> papers;

	public DocumentService(PdfTemplates templates, PdfService pdf, List<Paper> papers) {
		this.templates = templates;
		this.pdf = pdf;
		this.papers = papers.stream().collect(Collectors.toMap(p -> key(p.template(), p.version()), Function.identity()));
	}

	/** Payload of a GENERATE_PDF row: {template, version, data, fallback?}. */
	public byte[] render(JsonNode payload) {
		String template = payload.path("template").asString("");
		int version = payload.path("version").asInt(0);
		Paper paper = papers.get(key(template, version));
		if (paper == null) {
			return render(template, version, payload.path("data"));
		}
		try {
			return render(template, version, paper.build(payload.path("data")));
		}
		catch (RuntimeException ex) {
			JsonNode fallback = payload.path("fallback");
			if (ex instanceof IntegrationException ie && ie.retryable() || !fallback.isObject()) {
				throw ex;
			}
			log.warn("Giấy {} v{} không in được ({}), in {} thay thế", template, version, ex.getMessage(),
					fallback.path("template").asString(""), ex);
			return render(fallback.path("template").asString(""), fallback.path("version").asInt(0), fallback.path("data"));
		}
	}

	public byte[] render(String template, int version, JsonNode data) {
		return pdf.render(templates.render(template, version, data));
	}

	private static String key(String template, int version) {
		return template + "/v" + version;
	}

}

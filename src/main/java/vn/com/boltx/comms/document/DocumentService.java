package vn.com.boltx.comms.document;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

/** A document as PDF bytes: the template of that code and version filled with the data it is given. */
@Component
public class DocumentService {

	private final PdfTemplates templates;
	private final PdfService pdf;

	public DocumentService(PdfTemplates templates, PdfService pdf) {
		this.templates = templates;
		this.pdf = pdf;
	}

	public byte[] render(String template, int version, JsonNode data) {
		return pdf.render(templates.render(template, version, data));
	}

}

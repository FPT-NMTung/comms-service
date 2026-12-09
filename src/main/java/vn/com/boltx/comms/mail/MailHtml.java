package vn.com.boltx.comms.mail;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * HTML a user wrote, made safe to put in an e-mail: only text formatting and links stay (Safelist.basic), so no script,
 * style, image or event attribute reaches the reader. Paragraphs and lists get inline spacing because mail readers drop
 * stylesheets and give them uneven default margins.
 */
public final class MailHtml {

	private static final Safelist ALLOWED = Safelist.basic().addTags("h3", "h4", "s");

	private MailHtml() {
	}

	public static String clean(String html) {
		if (html == null || html.isBlank()) {
			return "";
		}
		Document.OutputSettings out = new Document.OutputSettings().prettyPrint(false);
		Document doc = Jsoup.parseBodyFragment(Jsoup.clean(html, "", ALLOWED, out));
		doc.outputSettings(out);
		for (Element e : doc.body().select("p, h3, h4")) {
			e.attr("style", "margin:0 0 6px");
		}
		for (Element e : doc.body().select("ul, ol")) {
			e.attr("style", "margin:0 0 6px;padding-left:20px");
		}
		return doc.body().text().isBlank() ? "" : doc.body().html();
	}

	/** A copy of the data with every {@code value} that sits next to {@code "html": true} cleaned. */
	static JsonNode cleanValues(JsonNode data) {
		JsonNode copy = data.deepCopy();
		clean(copy);
		return copy;
	}

	private static void clean(JsonNode node) {
		if (node instanceof ObjectNode object && object.path("html").asBoolean(false) && object.path("value").isString()) {
			object.put("value", clean(object.path("value").asString()));
		}
		node.forEach(MailHtml::clean);
	}

}

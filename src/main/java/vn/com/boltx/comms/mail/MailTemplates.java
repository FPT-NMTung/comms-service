package vn.com.boltx.comms.mail;

import java.util.List;

import org.springframework.stereotype.Component;
import org.thymeleaf.context.Context;
import org.thymeleaf.exceptions.TemplateEngineException;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;

import tools.jackson.databind.JsonNode;
import vn.com.boltx.comms.document.TemplateData;
import vn.com.boltx.comms.document.TemplateFiles;
import vn.com.boltx.comms.integration.common.IntegrationException;

/**
 * Writes an e-mail from a template in {@code mail/<code>/v<version>.html} (Thymeleaf HTML, inline styles only: mail
 * readers drop most CSS), read through {@link TemplateFiles} like the PDF templates. {@code .required.txt} lists
 * the fields it cannot do without, nothing is calculated here and every value is escaped, except an object's
 * {@code value} next to {@code "html": true} (a request's description, written in the front end's editor): that one is
 * cleaned by {@link MailHtml} and a template may show it with th:utext. The subject is the data's {@code subject}. In a template the data is {@code d}, {@code demo} says to show the test-environment notice and {@code web} is the
 * root of the web app (blank: no button).
 */
@Component
public class MailTemplates {

	private static final String BASE = "mail/";
	static final String DEMO_PREFIX = "[DEMO] ";

	public record Mail(String subject, String html) {
	}

	private final SpringTemplateEngine engine = new SpringTemplateEngine();
	private final TemplateFiles files;
	private final boolean demo;
	private final String web;

	public MailTemplates(MailProperties properties, TemplateFiles files) {
		this.files = files;
		files.configure(engine, BASE, TemplateMode.HTML);
		this.demo = properties.demo();
		this.web = properties.webUrl();
	}

	public Mail render(String code, int version, JsonNode data) {
		if (data == null || !data.isObject()) {
			throw IntegrationException.permanent("Dữ liệu thư phải là object JSON");
		}
		if (code == null || !code.matches("[a-z][a-z0-9_]*") || version < 1
				|| !files.exists(BASE + code + "/v" + version + ".html")) {
			throw IntegrationException.permanent("Không có mẫu thư " + code + " v" + version);
		}
		String name = code + "/v" + version;
		List<String> missing = TemplateData.missing(files.text(BASE + name + ".required.txt"), data);
		if (!missing.isEmpty()) {
			throw IntegrationException.permanent("Mẫu thư " + name + " thiếu dữ liệu bắt buộc: " + String.join(", ", missing));
		}
		Context context = new Context();
		context.setVariable("d", TemplateData.plain(MailHtml.cleanValues(data)));
		context.setVariable("demo", demo);
		context.setVariable("web", web);
		String html;
		try {
			html = engine.process(name, context);
		}
		catch (TemplateEngineException ex) {
			throw IntegrationException.permanent("Không dựng được mẫu thư " + name + ": " + ex.getMessage());
		}
		String subject = data.path("subject").asString("").strip();
		return new Mail(demo ? DEMO_PREFIX + subject : subject, html);
	}

}

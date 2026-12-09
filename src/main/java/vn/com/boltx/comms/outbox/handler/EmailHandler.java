package vn.com.boltx.comms.outbox.handler;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import vn.com.boltx.comms.integration.common.IntegrationException;
import vn.com.boltx.comms.integration.notification.NotificationClient;
import vn.com.boltx.comms.integration.notification.NotificationProperties;
import vn.com.boltx.comms.mail.MailProperties;
import vn.com.boltx.comms.mail.MailTemplates;
import vn.com.boltx.comms.outbox.OutboxHandler;
import vn.com.boltx.comms.outbox.OutboxMessage;

/**
 * Channel EMAIL: the row's payload is the body of the notification service's e-mail door. A payload with a
 * {@code render} block {template, version, data} is written here first: the block is replaced by the subject and html
 * of that template (MailTemplates), so the notification service never sees it. Its own key {@code template} names one
 * of its templates and cannot go with subject/html. On a demo environment (MAIL_DEMO) the MAIL_DEMO_CC addresses are
 * copied on every e-mail; one already among the recipients is not added twice, and past the service's 50 a field they
 * go in bcc.
 */
@Component
@ConditionalOnExpression(NotificationProperties.ENABLED)
public class EmailHandler implements OutboxHandler {

	private static final int MAX_PER_FIELD = 50;

	private final NotificationClient client;
	private final JsonMapper json;
	private final MailTemplates templates;
	private final List<String> demoCc;

	public EmailHandler(NotificationClient client, JsonMapper json, MailTemplates templates, MailProperties mail) {
		this.client = client;
		this.json = json;
		this.templates = templates;
		this.demoCc = mail.demo() ? mail.demoCc() : List.of();
	}

	@Override
	public String channel() {
		return "EMAIL";
	}

	@Override
	public void handle(OutboxMessage message) {
		client.sendEmail(body(json.readTree(message.payload())));
	}

	JsonNode body(JsonNode payload) {
		return withDemoCc(rendered(payload));
	}

	private JsonNode rendered(JsonNode payload) {
		JsonNode render = payload.path("render");
		if (render.isMissingNode() || render.isNull()) {
			return payload;
		}
		if (!(payload instanceof ObjectNode object) || !render.isObject()) {
			throw IntegrationException.permanent("render của thư phải là object JSON {template, version, data}");
		}
		if (object.has("template") || object.has("subject") || object.has("html") || object.has("text")) {
			throw IntegrationException.permanent("Thư có render thì không được có template, subject, html hay text");
		}
		MailTemplates.Mail mail = templates.render(render.path("template").asString(null),
				render.path("version").asInt(0), render.path("data"));
		ObjectNode body = object.deepCopy();
		body.remove("render");
		body.put("subject", mail.subject());
		body.put("html", mail.html());
		return body;
	}

	private JsonNode withDemoCc(JsonNode body) {
		if (demoCc.isEmpty() || !(body instanceof ObjectNode object)) {
			return body;
		}
		List<String> seen = new ArrayList<>();
		for (String field : List.of("to", "cc", "bcc")) {
			addresses(object.path(field)).forEach(a -> seen.add(a.toLowerCase(Locale.ROOT)));
		}
		ObjectNode copy = object.deepCopy();
		for (String address : demoCc) {
			if (seen.contains(address.toLowerCase(Locale.ROOT))) {
				continue;
			}
			seen.add(address.toLowerCase(Locale.ROOT));
			ArrayNode cc = asArray(copy, "cc");
			(cc.size() < MAX_PER_FIELD ? cc : asArray(copy, "bcc")).add(address);
		}
		return copy;
	}

	private static List<String> addresses(JsonNode field) {
		List<String> out = new ArrayList<>();
		if (field.isString()) {
			out.add(field.asString().strip());
		}
		else if (field.isArray()) {
			field.forEach(a -> out.add(a.asString("").strip()));
		}
		return out;
	}

	/** The field as an array, a single address becoming its first element. */
	private static ArrayNode asArray(ObjectNode body, String field) {
		JsonNode value = body.path(field);
		if (value.isArray()) {
			return (ArrayNode) value;
		}
		ArrayNode array = body.putArray(field);
		if (value.isString() && !value.asString().isBlank()) {
			array.add(value.asString().strip());
		}
		return array;
	}

}

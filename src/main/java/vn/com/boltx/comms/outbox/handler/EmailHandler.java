package vn.com.boltx.comms.outbox.handler;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.com.boltx.comms.integration.common.IntegrationException;
import vn.com.boltx.comms.integration.notification.NotificationClient;
import vn.com.boltx.comms.integration.notification.NotificationProperties;
import vn.com.boltx.comms.mail.MailTemplates;
import vn.com.boltx.comms.outbox.OutboxHandler;
import vn.com.boltx.comms.outbox.OutboxMessage;

/**
 * Channel EMAIL: the row's payload is the body of the notification service's e-mail door. A payload with a
 * {@code render} block {template, version, data} is written here first: the block is replaced by the subject and html
 * of that template (MailTemplates), so the notification service never sees it. Its own key {@code template} names one
 * of its templates and cannot go with subject/html.
 */
@Component
@ConditionalOnExpression(NotificationProperties.ENABLED)
public class EmailHandler implements OutboxHandler {

	private final NotificationClient client;
	private final JsonMapper json;
	private final MailTemplates templates;

	public EmailHandler(NotificationClient client, JsonMapper json, MailTemplates templates) {
		this.client = client;
		this.json = json;
		this.templates = templates;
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

}

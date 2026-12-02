package vn.com.boltx.comms.outbox.handler;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;
import vn.com.boltx.comms.integration.notification.NotificationClient;
import vn.com.boltx.comms.integration.notification.NotificationProperties;
import vn.com.boltx.comms.outbox.OutboxHandler;
import vn.com.boltx.comms.outbox.OutboxMessage;

/** Channel NOTIFICATION: the row's payload is the body of the notification service's in-app send door. */
@Component
@ConditionalOnExpression(NotificationProperties.ENABLED)
public class NotificationHandler implements OutboxHandler {

	private final NotificationClient client;
	private final JsonMapper json;

	public NotificationHandler(NotificationClient client, JsonMapper json) {
		this.client = client;
		this.json = json;
	}

	@Override
	public String channel() {
		return "NOTIFICATION";
	}

	@Override
	public void handle(OutboxMessage message) {
		client.sendNotification(json.readTree(message.payload()), message.id().toString());
	}

}

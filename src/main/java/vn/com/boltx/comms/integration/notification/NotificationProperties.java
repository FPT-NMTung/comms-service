package vn.com.boltx.comms.integration.notification;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The notification service: e-mail and in-app notifications, one integration key for both. A blank {@code url} or
 * {@code key} turns the integration off. The key lives in the environment, never in the code or the repository.
 * {@code sourceService} is the name written to the service's send log. The send door waits for the mail server, hence
 * the long read timeout.
 */
@ConfigurationProperties("app.integrations.notification")
public record NotificationProperties(
		String url,
		String key,
		@DefaultValue("comms") String sourceService,
		@DefaultValue("3s") Duration connectTimeout,
		@DefaultValue("60s") Duration readTimeout) {

	public static final String ENABLED = "!'${app.integrations.notification.url:}'.isBlank()"
			+ " && !'${app.integrations.notification.key:}'.isBlank()";

	public boolean enabled() {
		return url != null && !url.isBlank() && key != null && !key.isBlank();
	}

}

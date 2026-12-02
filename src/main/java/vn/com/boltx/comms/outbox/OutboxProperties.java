package vn.com.boltx.comms.outbox;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The poller over {@code <schema>.outbox}. A row is retried with exponential backoff ({@code retryDelay} doubled per
 * attempt, capped at {@code maxRetryDelay}) and ends FAILED after {@code maxAttempts}. {@code lockTimeout} is how
 * long a claimed row stays ours; after that a crashed instance's row is picked up again.
 */
@ConfigurationProperties("app.outbox")
public record OutboxProperties(
		@DefaultValue("true") boolean enabled,
		@DefaultValue("approval") String schema,
		@DefaultValue("1s") Duration pollInterval,
		@DefaultValue("10") int batchSize,
		@DefaultValue("8") int maxAttempts,
		@DefaultValue("10s") Duration retryDelay,
		@DefaultValue("1h") Duration maxRetryDelay,
		@DefaultValue("5m") Duration lockTimeout) {
}

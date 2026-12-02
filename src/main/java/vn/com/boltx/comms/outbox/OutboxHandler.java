package vn.com.boltx.comms.outbox;

/**
 * Carries out the rows of one channel. Throw {@code IntegrationException}: retryable ones are scheduled again, permanent
 * ones end the row as FAILED. Any other exception is treated as retryable.
 */
public interface OutboxHandler {

	/** Upper-case channel this handler serves, as written by {@code outbox__enqueue}. */
	String channel();

	void handle(OutboxMessage message);

}

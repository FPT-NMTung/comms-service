package vn.com.boltx.comms.integration.common;

/**
 * A call to an outside service that failed. {@code retryable}: trying again can succeed (service down, 5xx, key not yet
 * set). {@code outcomeUnknown}: the request went out but no answer came back, so the work may have been done.
 */
public class IntegrationException extends RuntimeException {

	private final boolean retryable;
	private final boolean outcomeUnknown;

	public IntegrationException(String message, boolean retryable, boolean outcomeUnknown, Throwable cause) {
		super(message, cause);
		this.retryable = retryable;
		this.outcomeUnknown = outcomeUnknown;
	}

	public static IntegrationException retryable(String message) {
		return new IntegrationException(message, true, false, null);
	}

	public static IntegrationException permanent(String message) {
		return new IntegrationException(message, false, false, null);
	}

	public boolean retryable() {
		return retryable;
	}

	public boolean outcomeUnknown() {
		return outcomeUnknown;
	}

}

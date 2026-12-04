package vn.com.boltx.comms.outbox;

import java.util.Collection;
import java.util.List;

/**
 * The outbox table as the processor sees it. The mark* calls only take effect while the row is still the caller's
 * claim (PROCESSING with the same attempt number) and return false when it is not: the lock ran out and another
 * instance took the row, whose result then stands.
 */
public interface OutboxStore {

	List<OutboxMessage> claim(Collection<String> channels, int limit, long lockSeconds);

	boolean markDone(OutboxMessage message);

	boolean markRetry(OutboxMessage message, long delaySeconds, String error);

	boolean markFailed(OutboxMessage message, String error);

	/** Merges {@code patch} (a JSON object; a null value removes the key) into the row's state. */
	boolean saveState(OutboxMessage message, String patch);

}

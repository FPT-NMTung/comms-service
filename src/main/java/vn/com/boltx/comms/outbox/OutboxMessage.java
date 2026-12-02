package vn.com.boltx.comms.outbox;

import java.util.UUID;

/** One claimed row of the outbox table; {@code attempts} already counts the attempt in progress. */
public record OutboxMessage(
		UUID id,
		String channel,
		String type,
		String refTable,
		UUID refId,
		String payload,
		String state,
		int attempts) {
}

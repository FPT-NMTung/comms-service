package vn.com.boltx.comms.outbox;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import vn.com.boltx.comms.integration.common.IntegrationException;

/**
 * Polls the outbox and hands each row to the handler of its channel. Rows of channels without a handler are left
 * untouched, so another service can own them. The send happens outside any database transaction. Every row of a batch
 * is worked on at once (one virtual thread each), so no row waits behind another and its lock, set at the claim,
 * only has to outlast one send: keep {@code lockTimeout} well above the slowest call. A crash mid-send makes the row
 * due again after the lock. A result is only written while the row is still ours.
 */
@Component
@ConditionalOnProperty(name = "app.outbox.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxProcessor {

	private static final Logger log = LoggerFactory.getLogger(OutboxProcessor.class);

	private final OutboxStore store;
	private final OutboxProperties props;
	private final Map<String, OutboxHandler> handlers;
	private volatile boolean stopping;

	public OutboxProcessor(OutboxStore store, OutboxProperties props, List<OutboxHandler> handlers) {
		this.store = store;
		this.props = props;
		this.handlers = handlers.stream().collect(Collectors.toMap(OutboxHandler::channel, Function.identity()));
		if (this.handlers.isEmpty()) {
			log.warn("Outbox poller on {}.outbox has no channel to serve (notification is not configured)", props.schema());
		}
		else {
			log.info("Outbox poller on {}.outbox for channels {}: poll {}, batch {}, lock {}", props.schema(),
					this.handlers.keySet(), props.pollInterval(), props.batchSize(), props.lockTimeout());
		}
	}

	@Scheduled(fixedDelayString = "${app.outbox.poll-interval:1s}")
	void poll() {
		if (handlers.isEmpty()) {
			return;
		}
		List<OutboxMessage> batch;
		do {
			try {
				batch = store.claim(handlers.keySet(), props.batchSize(), props.lockTimeout().toSeconds());
			}
			catch (RuntimeException ex) {
				log.error("Outbox claim failed: {}", ex.getMessage());
				return;
			}
			if (batch.isEmpty()) {
				return;
			}
			log.info("Outbox claimed {} row(s): {}", batch.size(), batch.stream()
					.collect(Collectors.groupingBy(OutboxMessage::channel, TreeMap::new, Collectors.counting())));
			try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
				batch.forEach(message -> executor.execute(() -> process(message)));
			}
		} while (!stopping && batch.size() >= props.batchSize());
	}

	private void process(OutboxMessage message) {
		try {
			if (message.attempts() > props.maxAttempts()) {
				record(message, store.markFailed(message, "quá " + props.maxAttempts()
						+ " lần thử mà chưa ghi được kết quả (có thể làm sập tiến trình)"), "FAILED");
				return;
			}
			try {
				handlers.get(message.channel()).handle(message);
			}
			catch (IntegrationException ex) {
				fail(message, ex.getMessage(), ex.retryable());
				return;
			}
			catch (RuntimeException ex) {
				log.error("Outbox {} {} crashed", message.channel(), message.id(), ex);
				fail(message, ex.toString(), true);
				return;
			}
			if (store.markDone(message)) {
				log.info("Outbox {} {} {} done (attempt {})", message.channel(), message.type(), message.id(),
						message.attempts());
			}
			else {
				lostLock(message, "DONE");
			}
		}
		catch (RuntimeException ex) {
			log.error("Outbox {} {} result could not be written, it is taken again when the lock runs out: {}",
					message.channel(), message.id(), ex.getMessage());
		}
	}

	private void fail(OutboxMessage message, String error, boolean retryable) {
		if (!retryable || message.attempts() >= props.maxAttempts()) {
			record(message, store.markFailed(message, error), "FAILED");
			log.warn("Outbox {} {} {} FAILED after {} attempt(s): {}", message.channel(), message.type(), message.id(),
					message.attempts(), error);
			return;
		}
		long delay = backoff(message.attempts()).toSeconds();
		record(message, store.markRetry(message, delay, error), "PENDING");
		log.warn("Outbox {} {} {} attempt {} failed, retry in {}s: {}", message.channel(), message.type(), message.id(),
				message.attempts(), delay, error);
	}

	private void record(OutboxMessage message, boolean written, String status) {
		if (!written) {
			lostLock(message, status);
		}
	}

	private void lostLock(OutboxMessage message, String status) {
		log.warn("Outbox {} {} is no longer ours (lock ran out), result {} not written", message.channel(),
				message.id(), status);
	}

	private Duration backoff(int attempts) {
		long factor = 1L << Math.min(Math.max(attempts - 1, 0), 20);
		Duration delay = props.retryDelay().multipliedBy(factor);
		return delay.compareTo(props.maxRetryDelay()) > 0 ? props.maxRetryDelay() : delay;
	}

	@PreDestroy
	void stop() {
		stopping = true;
	}

}

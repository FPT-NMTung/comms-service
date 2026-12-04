package vn.com.boltx.comms.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import vn.com.boltx.comms.integration.common.IntegrationException;

class OutboxProcessorTests {

	static class FakeStore implements OutboxStore {

		final List<OutboxMessage> due = Collections.synchronizedList(new ArrayList<>());
		final List<String> events = Collections.synchronizedList(new ArrayList<>());
		boolean ownsRows = true;
		Collection<String> channelsAsked;
		int limitAsked;
		long delayWritten;

		@Override
		public List<OutboxMessage> claim(Collection<String> channels, int limit, long lockSeconds) {
			channelsAsked = channels;
			limitAsked = limit;
			synchronized (due) {
				List<OutboxMessage> taken = new ArrayList<>(due.subList(0, Math.min(limit, due.size())));
				due.removeAll(taken);
				return taken;
			}
		}

		@Override
		public boolean markDone(OutboxMessage message) {
			events.add("done");
			return ownsRows;
		}

		@Override
		public boolean markRetry(OutboxMessage message, long delaySeconds, String error) {
			delayWritten = delaySeconds;
			events.add("retry " + error);
			return ownsRows;
		}

		@Override
		public boolean markFailed(OutboxMessage message, String error) {
			events.add("failed " + error);
			return ownsRows;
		}

		@Override
		public boolean saveState(OutboxMessage message, String patch) {
			events.add("state " + patch);
			return ownsRows;
		}

	}

	static OutboxMessage message(String channel, int attempts) {
		return new OutboxMessage(UUID.randomUUID(), channel, "SEND", null, null, "{}", "{}", attempts);
	}

	static OutboxHandler handler(String channel, Consumer<OutboxMessage> body) {
		return new OutboxHandler() {

			@Override
			public String channel() {
				return channel;
			}

			@Override
			public void handle(OutboxMessage message) {
				body.accept(message);
			}
		};
	}

	static OutboxProperties props(int batch, int maxAttempts) {
		return new OutboxProperties(true, "approval", Duration.ofSeconds(1), batch, maxAttempts, Duration.ofSeconds(10),
				Duration.ofSeconds(60), Duration.ofMinutes(5));
	}

	OutboxProcessor processor(FakeStore store, OutboxProperties props, OutboxHandler... handlers) {
		return new OutboxProcessor(store, props, List.of(handlers));
	}

	@Test
	void asksOnlyForChannelsItServesAndDoesNothingWithoutAny() {
		FakeStore store = new FakeStore();
		processor(store, props(10, 3), handler("EMAIL", m -> {
		}), handler("NOTIFICATION", m -> {
		})).poll();
		assertThat(store.channelsAsked).containsExactlyInAnyOrder("EMAIL", "NOTIFICATION");

		FakeStore idle = new FakeStore();
		processor(idle, props(10, 3)).poll();
		assertThat(idle.channelsAsked).isNull();
	}

	@Test
	void finishedWorkIsMarkedDone() {
		FakeStore store = new FakeStore();
		store.due.add(message("EMAIL", 1));
		processor(store, props(10, 3), handler("EMAIL", m -> {
		})).poll();

		assertThat(store.events).containsExactly("done");
	}

	@Test
	void theRowsOfABatchAreWorkedOnAtOnce() throws Exception {
		FakeStore store = new FakeStore();
		for (int i = 0; i < 4; i++) {
			store.due.add(message("EMAIL", 1));
		}
		CountDownLatch allArrived = new CountDownLatch(4);
		AtomicInteger together = new AtomicInteger();
		processor(store, props(10, 3), handler("EMAIL", m -> {
			allArrived.countDown();
			try {
				// Only passes when the other three are inside their handlers too.
				if (allArrived.await(5, TimeUnit.SECONDS)) {
					together.incrementAndGet();
				}
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		})).poll();

		assertThat(together).hasValue(4);
		assertThat(store.events).hasSize(4).containsOnly("done");
	}

	@Test
	void aFullBatchIsFollowedByAnotherClaim() {
		FakeStore store = new FakeStore();
		for (int i = 0; i < 5; i++) {
			store.due.add(message("EMAIL", 1));
		}
		processor(store, props(2, 3), handler("EMAIL", m -> {
		})).poll();

		assertThat(store.events).hasSize(5);
		assertThat(store.due).isEmpty();
	}

	@Test
	void retryableFailureIsRetriedWithGrowingDelayUntilAttemptsRunOut() {
		OutboxHandler down = handler("EMAIL", m -> {
			throw IntegrationException.retryable("down");
		});
		FakeStore store = new FakeStore();
		store.due.add(message("EMAIL", 1));
		processor(store, props(10, 3), down).poll();
		assertThat(store.events).containsExactly("retry down");
		assertThat(store.delayWritten).isEqualTo(10);

		store = new FakeStore();
		store.due.add(message("EMAIL", 2));
		processor(store, props(10, 3), down).poll();
		assertThat(store.delayWritten).isEqualTo(20);

		store = new FakeStore();
		store.due.add(message("EMAIL", 3));
		processor(store, props(10, 3), down).poll();
		assertThat(store.events).containsExactly("failed down");
	}

	@Test
	void permanentFailureFailsAtOnceAndUnexpectedErrorIsRetried() {
		FakeStore store = new FakeStore();
		store.due.add(message("EMAIL", 1));
		processor(store, props(10, 3), handler("EMAIL", m -> {
			throw IntegrationException.permanent("no template");
		})).poll();
		assertThat(store.events).containsExactly("failed no template");

		store = new FakeStore();
		store.due.add(message("EMAIL", 1));
		processor(store, props(10, 3), handler("EMAIL", m -> {
			throw new IllegalStateException("oops");
		})).poll();
		assertThat(store.events).containsExactly("retry java.lang.IllegalStateException: oops");
	}

	@Test
	void aRowPastTheAttemptLimitIsFailedWithoutBeingSent() {
		FakeStore store = new FakeStore();
		store.due.add(message("EMAIL", 4));
		AtomicInteger sent = new AtomicInteger();
		processor(store, props(10, 3), handler("EMAIL", m -> sent.incrementAndGet())).poll();

		assertThat(sent).hasValue(0);
		assertThat(store.events).hasSize(1);
		assertThat(store.events.getFirst()).startsWith("failed quá 3 lần");
	}

	@Test
	void aResultForARowThatIsNoLongerOursIsOnlyLogged() {
		FakeStore store = new FakeStore();
		store.ownsRows = false;
		store.due.add(message("EMAIL", 1));
		processor(store, props(10, 3), handler("EMAIL", m -> {
		})).poll();

		assertThat(store.events).containsExactly("done");
	}

}

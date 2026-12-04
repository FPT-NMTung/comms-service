package vn.com.boltx.comms.outbox;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OutboxRepository implements OutboxStore {

	private static final Pattern IDENTIFIER = Pattern.compile("^[a-z_][a-z0-9_]*$");
	private static final int ERROR_LIMIT = 2000;

	private final JdbcClient jdbc;
	private final String table;

	public OutboxRepository(JdbcClient jdbc, OutboxProperties props) {
		if (!IDENTIFIER.matcher(props.schema()).matches()) {
			throw new IllegalArgumentException("app.outbox.schema không hợp lệ: " + props.schema());
		}
		this.jdbc = jdbc;
		this.table = props.schema() + ".outbox";
	}

	/**
	 * Takes up to {@code limit} due rows of the given channels and locks them for {@code lockSeconds}. SKIP LOCKED lets
	 * several instances poll side by side; an expired lock (crashed instance) makes a PROCESSING row due again.
	 */
	@Override
	public List<OutboxMessage> claim(Collection<String> channels, int limit, long lockSeconds) {
		return jdbc.sql("""
				update %s o
				   set status = 'PROCESSING',
				       attempts = o.attempts + 1,
				       locked_until = now() + (:lock * interval '1 second'),
				       updated_at = now()
				 where o.id in (select id from %s
				                 where channel = any(:channels)
				                   and ((status = 'PENDING' and next_attempt_at <= now())
				                     or (status = 'PROCESSING' and locked_until < now()))
				                 order by next_attempt_at
				                 limit :limit
				                 for update skip locked)
				returning o.id, o.channel, o.type, o.ref_table, o.ref_id, o.payload::text as payload,
				          o.state::text as state, o.attempts
				""".formatted(table, table))
				.param("lock", lockSeconds)
				.param("channels", channels.toArray(String[]::new))
				.param("limit", limit)
				.query((rs, n) -> new OutboxMessage(
						rs.getObject("id", UUID.class),
						rs.getString("channel"),
						rs.getString("type"),
						rs.getString("ref_table"),
						rs.getObject("ref_id", UUID.class),
						rs.getString("payload"),
						rs.getString("state"),
						rs.getInt("attempts")))
				.list();
	}

	@Override
	public boolean markDone(OutboxMessage message) {
		return jdbc.sql("""
				update %s set status = 'DONE', locked_until = null, last_error = null, done_at = now(), updated_at = now()
				 where id = :id and status = 'PROCESSING' and attempts = :attempts
				""".formatted(table)).param("id", message.id()).param("attempts", message.attempts()).update() > 0;
	}

	@Override
	public boolean markRetry(OutboxMessage message, long delaySeconds, String error) {
		return jdbc.sql("""
				update %s set status = 'PENDING', locked_until = null, last_error = :error,
				              next_attempt_at = now() + (:delay * interval '1 second'), updated_at = now()
				 where id = :id and status = 'PROCESSING' and attempts = :attempts
				""".formatted(table))
				.param("id", message.id()).param("attempts", message.attempts())
				.param("delay", delaySeconds).param("error", cut(error)).update() > 0;
	}

	@Override
	public boolean markFailed(OutboxMessage message, String error) {
		return jdbc.sql("""
				update %s set status = 'FAILED', locked_until = null, last_error = :error, updated_at = now()
				 where id = :id and status = 'PROCESSING' and attempts = :attempts
				""".formatted(table))
				.param("id", message.id()).param("attempts", message.attempts()).param("error", cut(error)).update() > 0;
	}

	@Override
	public boolean saveState(OutboxMessage message, String patch) {
		return jdbc.sql("""
				update %s set state = jsonb_strip_nulls(state || cast(:patch as jsonb)), updated_at = now()
				 where id = :id and status = 'PROCESSING' and attempts = :attempts
				""".formatted(table))
				.param("id", message.id()).param("attempts", message.attempts()).param("patch", patch).update() > 0;
	}

	private static String cut(String s) {
		if (s == null) {
			return null;
		}
		return s.length() > ERROR_LIMIT ? s.substring(0, ERROR_LIMIT) : s;
	}

}

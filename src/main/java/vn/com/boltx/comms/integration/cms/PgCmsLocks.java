package vn.com.boltx.comms.integration.cms;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import vn.com.boltx.comms.integration.common.IntegrationException;

/**
 * Postgres session advisory locks, so every instance of the service shares them without a table. A session lock on its
 * own connection (autocommit) rather than a transaction lock: no transaction stays open while CMS answers. When the
 * unlock fails the connection is aborted, which ends the session and with it the lock, so the pool never gets a
 * connection that still holds one.
 */
@Component
@ConditionalOnExpression(CmsProperties.ENABLED)
public class PgCmsLocks implements CmsLocks {

	private static final Logger log = LoggerFactory.getLogger(PgCmsLocks.class);

	private final DataSource dataSource;
	private final long waitMs;

	public PgCmsLocks(DataSource dataSource, CmsProperties props) {
		this.dataSource = dataSource;
		this.waitMs = props.lockWait().toMillis();
	}

	// Waiters inside this instance queue here, not on pooled connections; only one per key holds a connection.
	private final ReentrantLock[] local = new ReentrantLock[64];

	{
		for (int i = 0; i < local.length; i++) {
			local[i] = new ReentrantLock();
		}
	}

	@Override
	public <T> T withLock(String key, Supplier<T> work) {
		ReentrantLock lock = local[Math.floorMod(key.hashCode(), local.length)];
		try {
			if (!lock.tryLock(waitMs, TimeUnit.MILLISECONDS)) {
				throw IntegrationException.retryable("Chờ khoá " + key + " quá " + waitMs + " ms");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw IntegrationException.retryable("Bị ngắt khi chờ khoá " + key);
		}
		try {
			return withDatabaseLock(key, work);
		}
		finally {
			lock.unlock();
		}
	}

	private <T> T withDatabaseLock(String key, Supplier<T> work) {
		Connection c;
		try {
			c = dataSource.getConnection();
		}
		catch (SQLException ex) {
			throw IntegrationException.retryable("Không lấy được kết nối database để khoá " + key + ": " + ex.getMessage());
		}
		try {
			acquire(c, key);
			try {
				return work.get();
			}
			finally {
				release(c, key);
			}
		}
		finally {
			try {
				c.close();
			}
			catch (SQLException ignored) {
			}
		}
	}

	// pg_advisory_lock would wait without end; trying in a loop bounds the wait.
	private void acquire(Connection c, String key) {
		long until = System.currentTimeMillis() + waitMs;
		try (PreparedStatement st = c.prepareStatement("select pg_try_advisory_lock(hashtext(?))")) {
			st.setString(1, key);
			while (true) {
				try (ResultSet rs = st.executeQuery()) {
					rs.next();
					if (rs.getBoolean(1)) {
						return;
					}
				}
				if (System.currentTimeMillis() > until) {
					throw IntegrationException.retryable("Chờ khoá " + key + " quá " + waitMs + " ms");
				}
				Thread.sleep(100);
			}
		}
		catch (SQLException ex) {
			throw IntegrationException.retryable("Không khoá được " + key + ": " + ex.getMessage());
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw IntegrationException.retryable("Bị ngắt khi chờ khoá " + key);
		}
	}

	private void release(Connection c, String key) {
		try (PreparedStatement st = c.prepareStatement("select pg_advisory_unlock(hashtext(?))")) {
			st.setString(1, key);
			try (ResultSet rs = st.executeQuery()) {
				if (rs.next() && rs.getBoolean(1)) {
					return;
				}
			}
		}
		catch (SQLException ex) {
			log.warn("Không mở được khoá {}: {}", key, ex.getMessage());
		}
		try {
			c.abort(Runnable::run);
		}
		catch (SQLException ex) {
			log.warn("Không huỷ được kết nối giữ khoá {}: {}", key, ex.getMessage());
		}
	}

}

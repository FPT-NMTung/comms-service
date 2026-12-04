package vn.com.boltx.comms.integration.cms;

import java.util.function.Supplier;

/** Runs work while no other instance of the service runs work under the same key. */
public interface CmsLocks {

	<T> T withLock(String key, Supplier<T> work);

}

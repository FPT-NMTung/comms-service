package vn.com.boltx.comms.common.web;

import org.slf4j.MDC;

/** Current request's txId, set in MDC by {@link TxIdFilter}. */
public final class TxId {

	public static final String HEADER = "X-Request-Id";
	public static final String MDC_KEY = "txId";

	private TxId() {
	}

	public static String current() {
		return MDC.get(MDC_KEY);
	}

}

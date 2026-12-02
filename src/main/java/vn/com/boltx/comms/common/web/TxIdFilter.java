package vn.com.boltx.comms.common.web;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Assigns a txId per request (client's X-Request-Id or a new UUID) and writes an access log line. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TxIdFilter extends OncePerRequestFilter {

	private static final Logger log = LoggerFactory.getLogger(TxIdFilter.class);

	// Prevents log injection via the header.
	private static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String incoming = request.getHeader(TxId.HEADER);
		String txId = incoming != null && SAFE_ID.matcher(incoming).matches() ? incoming : UUID.randomUUID().toString();

		MDC.put(TxId.MDC_KEY, txId);
		response.setHeader(TxId.HEADER, txId);
		long start = System.nanoTime();
		try {
			chain.doFilter(request, response);
		}
		finally {
			long ms = (System.nanoTime() - start) / 1_000_000;
			// Actuator is polled constantly, so log it at debug only.
			boolean actuator = request.getRequestURI().startsWith("/actuator");
			if (actuator ? log.isDebugEnabled() : log.isInfoEnabled()) {
				String line = "%s %s -> %d (%d ms)".formatted(request.getMethod(), request.getRequestURI(),
						response.getStatus(), ms);
				if (actuator) {
					log.debug(line);
				}
				else {
					log.info(line);
				}
			}
			MDC.remove(TxId.MDC_KEY);
		}
	}

}

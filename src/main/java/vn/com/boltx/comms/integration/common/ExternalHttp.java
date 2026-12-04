package vn.com.boltx.comms.integration.common;

import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON over HTTP to one outside service, with a bearer token. Logs each call to the logger "{name}.http" (never the
 * token) and turns a failure into IntegrationException saying whether a retry can help.
 */
public class ExternalHttp {

	private static final int LOG_LIMIT = 4000;

	private final Logger log;
	private final Logger http;
	private final String name;
	private final String token;
	private final RestClient rest;
	private final JsonMapper json;

	public ExternalHttp(String name, String baseUrl, String token, Duration connectTimeout, Duration readTimeout,
			JsonMapper json) {
		this(name, baseUrl, token, RestClient.builder().requestFactory(factory(connectTimeout, readTimeout)), json);
	}

	public ExternalHttp(String name, String baseUrl, String token, RestClient.Builder builder, JsonMapper json) {
		this.name = name;
		this.token = token;
		this.rest = builder.baseUrl(baseUrl).build();
		this.json = json;
		this.log = LoggerFactory.getLogger(ExternalHttp.class.getName() + "." + name);
		this.http = LoggerFactory.getLogger(name + ".http");
	}

	private static JdkClientHttpRequestFactory factory(Duration connectTimeout, Duration readTimeout) {
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
				HttpClient.newBuilder().connectTimeout(connectTimeout).build());
		factory.setReadTimeout(readTimeout);
		return factory;
	}

	public JsonNode send(HttpMethod method, Function<UriBuilder, java.net.URI> uri, Object body) {
		String sent = body == null ? null : json.writeValueAsString(body);
		RestClient.RequestBodySpec spec = request(method, uri);
		if (sent != null) {
			spec.contentType(MediaType.APPLICATION_JSON).body(sent);
		}
		return exchange(spec, method, sent);
	}

	/** Multipart upload of one file in the form field {@code field}. */
	public JsonNode upload(Function<UriBuilder, java.net.URI> uri, String field, String filename, byte[] content) {
		MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
		form.add(field, new ByteArrayResource(content) {
			@Override
			public String getFilename() {
				return filename;
			}
		});
		RestClient.RequestBodySpec spec = request(HttpMethod.POST, uri);
		spec.contentType(MediaType.MULTIPART_FORM_DATA).body(form);
		return exchange(spec, HttpMethod.POST, "<file " + filename + ", " + content.length + " bytes>");
	}

	private RestClient.RequestBodySpec request(HttpMethod method, Function<UriBuilder, java.net.URI> uri) {
		RestClient.RequestBodySpec spec = rest.method(method).uri(uri).accept(MediaType.APPLICATION_JSON);
		if (token != null && !token.isBlank()) {
			spec.headers(h -> h.setBearerAuth(token));
		}
		return spec;
	}

	private JsonNode exchange(RestClient.RequestBodySpec spec, HttpMethod method, String sent) {
		long started = System.nanoTime();
		try {
			return spec.exchange((req, res) -> {
				int status = res.getStatusCode().value();
				String text = new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8);
				long ms = (System.nanoTime() - started) / 1_000_000;
				log.info("{} {} {} -> {} ({} ms)", name, method, req.getURI().getPath(), status, ms);
				http.info("{} {} -> {} ({} ms) request: {} response: {}", method, req.getURI(), status, ms,
						sent == null ? "-" : cut(sent), text.isBlank() ? "-" : cut(text));
				JsonNode node = parse(text);
				if (res.getStatusCode().is2xxSuccessful()) {
					return node;
				}
				throw failure(status, node, text);
			});
		} catch (ResourceAccessException ex) {
			long ms = (System.nanoTime() - started) / 1_000_000;
			log.warn("{} unreachable: {} {}", name, method, ex.getMessage());
			http.info("{} -> unreachable ({} ms) request: {} error: {}", method, ms, sent == null ? "-" : cut(sent),
					ex.getMessage());
			boolean readTimeout = ex.getCause() instanceof HttpTimeoutException
					&& !(ex.getCause() instanceof HttpConnectTimeoutException);
			throw new IntegrationException(name + ": không kết nối được" + (readTimeout ? " (hết giờ chờ trả lời)" : ""),
					true, readTimeout, ex);
		}
	}

	private IntegrationException failure(int status, JsonNode node, String raw) {
		String detail = node.path("error").asString(null);
		if (detail == null) {
			detail = node.path("errors").path(0).path("message").asString(null);
		}
		if (detail == null) {
			detail = raw.isBlank() ? "HTTP " + status : "HTTP " + status + ": " + abbreviate(raw);
		}
		boolean retryable = status >= 500 || status == 401 || status == 403 || status == 408 || status == 429;
		return new IntegrationException(name + ": " + detail, retryable, false, null);
	}

	private JsonNode parse(String text) {
		if (text.isBlank()) {
			return json.missingNode();
		}
		try {
			return json.readTree(text);
		} catch (JacksonException ex) {
			return json.missingNode();
		}
	}

	private static String cut(String s) {
		return s.length() > LOG_LIMIT ? s.substring(0, LOG_LIMIT) + "…" : s;
	}

	private static String abbreviate(String s) {
		String oneLine = s.replaceAll("\\s+", " ").strip();
		return oneLine.length() > 200 ? oneLine.substring(0, 200) + "…" : oneLine;
	}

}

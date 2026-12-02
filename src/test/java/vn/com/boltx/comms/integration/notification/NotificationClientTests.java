package vn.com.boltx.comms.integration.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.com.boltx.comms.integration.common.IntegrationException;

class NotificationClientTests {

	private final JsonMapper json = JsonMapper.builder().build();
	private final AtomicReference<String> lastBody = new AtomicReference<>();
	private final AtomicReference<String> lastAuth = new AtomicReference<>();
	private volatile int status = 200;
	private volatile String response = "{}";
	private volatile long delayMs = 0;

	private HttpServer server;
	private NotificationClient client;

	@BeforeEach
	void start() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", ex -> {
			lastBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			lastAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
			try {
				Thread.sleep(delayMs);
			}
			catch (InterruptedException ignored) {
			}
			byte[] out = response.getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().add("Content-Type", "application/json");
			ex.sendResponseHeaders(status, out.length);
			ex.getResponseBody().write(out);
			ex.close();
		});
		server.start();
		client = new NotificationClient(new NotificationProperties("http://127.0.0.1:" + server.getAddress().getPort(),
				"secret", "comms", Duration.ofSeconds(1), Duration.ofMillis(300)), json);
	}

	@AfterEach
	void stop() {
		server.stop(0);
	}

	@Test
	void emailSendsKeyAndDefaultsSourceServiceAndDropsDryRun() {
		response = "{\"ok\":true,\"sent\":true,\"log_id\":\"L1\",\"log_error\":null}";
		String logId = client.sendEmail(json.readTree("{\"to\":\"a@x.vn\",\"template\":\"t\",\"dry_run\":true}"));

		assertThat(logId).isEqualTo("L1");
		assertThat(lastAuth.get()).isEqualTo("Bearer secret");
		JsonNode sent = json.readTree(lastBody.get());
		assertThat(sent.path("source_service").asString()).isEqualTo("comms");
		assertThat(sent.has("dry_run")).isFalse();
	}

	@Test
	void emailKeepsCallersSourceService() {
		response = "{\"ok\":true,\"sent\":true}";
		client.sendEmail(json.readTree("{\"to\":\"a@x.vn\",\"source_service\":\"hrm\"}"));
		assertThat(json.readTree(lastBody.get()).path("source_service").asString()).isEqualTo("hrm");
	}

	@Test
	void emailBusinessErrorIsFinal() {
		response = "{\"ok\":false,\"sent\":false,\"error\":\"Không tìm thấy mẫu thư\"}";
		assertThatThrownBy(() -> client.sendEmail(json.readTree("{\"to\":\"a@x.vn\"}")))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse())
				.hasMessageContaining("Không tìm thấy mẫu thư");
	}

	@Test
	void emailNotSentIsFinal() {
		response = "{\"ok\":true,\"sent\":false}";
		assertThatThrownBy(() -> client.sendEmail(json.readTree("{\"to\":\"a@x.vn\"}")))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse());
	}

	@Test
	void emailLostAnswerIsNeverResent() {
		response = "{\"ok\":true,\"sent\":true}";
		delayMs = 1000;
		assertThatThrownBy(() -> client.sendEmail(json.readTree("{\"to\":\"a@x.vn\"}")))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse())
				.hasMessageContaining("có thể đã gửi");
	}

	@Test
	void badKeyAndServerErrorAreRetryable() {
		status = 401;
		assertThatThrownBy(() -> client.sendEmail(json.readTree("{\"to\":\"a@x.vn\"}")))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isTrue());
		status = 503;
		assertThatThrownBy(() -> client.sendNotification(json.readTree("{\"recipient\":\"u\"}"), "id"))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isTrue());
	}

	@Test
	void nonObjectPayloadIsFinal() {
		assertThatThrownBy(() -> client.sendEmail(json.readTree("[1]")))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse());
	}

	@Test
	void notificationUsesRowIdAsMessageIdOnlyWhenAbsent() {
		response = "{\"ok\":true,\"ket_qua\":[]}";
		client.sendNotification(json.readTree("{\"recipient\":\"u\",\"subject\":\"s\"}"), "row-1");
		assertThat(json.readTree(lastBody.get()).path("message_id").asString()).isEqualTo("row-1");

		client.sendNotification(json.readTree("{\"recipient\":\"u\",\"message_id\":\"mine\"}"), "row-1");
		assertThat(json.readTree(lastBody.get()).path("message_id").asString()).isEqualTo("mine");

		client.sendNotification(json.readTree("{\"items\":[{\"recipient\":\"u\"}]}"), "row-1");
		assertThat(json.readTree(lastBody.get()).has("message_id")).isFalse();
	}

	@Test
	void notificationRejectedInputIsFinalOtherFailuresRetry() {
		response = "{\"ok\":false,\"error\":\"Có tin không hợp lệ\",\"loi_tung_tin\":[\"tin 1: thiếu `subject` / `message`\"]}";
		assertThatThrownBy(() -> client.sendNotification(json.readTree("{\"recipient\":\"u\"}"), "id"))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse())
				.hasMessageContaining("tin 1");

		response = "{\"ok\":false,\"error\":null,\"push_error\":\"push down\"}";
		assertThatThrownBy(() -> client.sendNotification(json.readTree("{\"recipient\":\"u\"}"), "id"))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isTrue())
				.hasMessageContaining("push down");
	}

}

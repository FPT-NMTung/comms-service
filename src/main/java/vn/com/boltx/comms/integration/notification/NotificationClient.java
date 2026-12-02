package vn.com.boltx.comms.integration.notification;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.com.boltx.comms.integration.common.ExternalHttp;
import vn.com.boltx.comms.integration.common.IntegrationException;

/**
 * The notification service's send doors (see approval/doc "Tích hợp gửi thư và thông báo"). Once the key is accepted
 * both answer HTTP 200 with {@code ok}; 401 (bad key) and 5xx arrive as retryable IntegrationException from
 * {@link ExternalHttp}.
 */
@Component
@ConditionalOnExpression(NotificationProperties.ENABLED)
public class NotificationClient {

	private static final Logger log = LoggerFactory.getLogger(NotificationClient.class);

	private final ExternalHttp http;
	private final String sourceService;

	public NotificationClient(NotificationProperties props, JsonMapper json) {
		this.http = new ExternalHttp("notification", props.url(), props.key(), props.connectTimeout(),
				props.readTimeout(), json);
		this.sourceService = props.sourceService();
	}

	/**
	 * POST /worker/notification/email: waits for the mail server and answers with the send log id. {@code dry_run} is
	 * dropped (a preview would look like a success) and {@code source_service} defaults to this service. A false
	 * {@code ok} is final (no template, missing variable, bad address). A lost answer is final too: the mail may
	 * already be out and the door has no de-duplication, so sending again could deliver it twice.
	 */
	public String sendEmail(JsonNode payload) {
		ObjectNode body = copyOf(payload, "gửi thư");
		body.remove("dry_run");
		if (!body.hasNonNull("source_service")) {
			body.put("source_service", sourceService);
		}
		JsonNode res;
		try {
			res = http.send(HttpMethod.POST, b -> b.path("/worker/notification/email").build(), body);
		}
		catch (IntegrationException ex) {
			if (ex.outcomeUnknown()) {
				throw IntegrationException.permanent(ex.getMessage()
						+ "; thư có thể đã gửi, tra sổ gửi thư của notification trước khi gửi lại");
			}
			throw ex;
		}
		if (res.isMissingNode()) {
			throw IntegrationException.permanent("notification: phản hồi gửi thư không đọc được, thư có thể đã gửi");
		}
		if (!res.path("ok").asBoolean(false)) {
			throw IntegrationException.permanent("notification: " + res.path("error").asString("gửi thư không thành công"));
		}
		if (!res.path("sent").asBoolean(false)) {
			throw IntegrationException.permanent("notification: thư không được gửi (sent=false)");
		}
		String logError = res.path("log_error").asString(null);
		if (logError != null) {
			log.warn("notification: thư đã gửi nhưng sổ thiếu dòng: {}", logError);
		}
		return res.path("log_id").asString(null);
	}

	/**
	 * POST /worker/notification/send. {@code messageId} becomes the dedup key of a single message that has none, so
	 * a retry after a lost answer makes no second inbox row. A rejected input (loi_tung_tin) is final; any other
	 * failure can be retried.
	 */
	public void sendNotification(JsonNode payload, String messageId) {
		ObjectNode body = copyOf(payload, "gửi thông báo");
		if (!body.has("items") && !body.hasNonNull("message_id")) {
			body.put("message_id", messageId);
		}
		JsonNode res = http.send(HttpMethod.POST, b -> b.path("/worker/notification/send").build(), body);
		if (res.isMissingNode()) {
			throw IntegrationException.retryable("notification: phản hồi gửi thông báo không đọc được");
		}
		if (res.path("ok").asBoolean(false)) {
			logUnknownRecipients(res);
			return;
		}
		JsonNode invalid = res.path("loi_tung_tin");
		if (invalid.isArray() && !invalid.isEmpty()) {
			List<String> lines = new ArrayList<>();
			invalid.forEach(n -> lines.add(n.asString("")));
			throw IntegrationException.permanent("notification: " + String.join("; ", lines));
		}
		String error = res.path("error").asString(null);
		if (error == null) {
			error = res.path("push_error").asString("gửi thông báo không thành công");
		}
		throw IntegrationException.retryable("notification: " + error);
	}

	private static ObjectNode copyOf(JsonNode payload, String what) {
		if (payload instanceof ObjectNode object) {
			return object.deepCopy();
		}
		throw IntegrationException.permanent("notification: payload " + what + " phải là object JSON");
	}

	// Unknown ids are skipped by the service without failing the call; the row is DONE but someone should know.
	private static void logUnknownRecipients(JsonNode res) {
		res.path("ket_qua").forEach(r -> {
			JsonNode missing = r.path("khong_tim_thay");
			if (missing.isArray() && !missing.isEmpty()) {
				log.warn("notification: {} không tìm thấy người nhận {}", r.path("message_id").asString(""), missing);
			}
		});
	}

}

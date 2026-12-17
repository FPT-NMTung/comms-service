package vn.com.boltx.comms.outbox.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.com.boltx.comms.document.TestTemplates;
import vn.com.boltx.comms.integration.common.IntegrationException;
import vn.com.boltx.comms.mail.MailProperties;
import vn.com.boltx.comms.mail.MailTemplates;

class EmailHandlerTests {

	static final JsonMapper JSON = JsonMapper.builder().build();

	static EmailHandler handler(boolean demo) {
		return handler(demo, null);
	}

	static EmailHandler handler(boolean demo, List<String> demoCc) {
		MailProperties mail = new MailProperties(demo, demoCc, "https://onebolt-uat.ufznwr.easypanel.host");
		return new EmailHandler(null, JSON, new MailTemplates(mail, TestTemplates.files()), mail);
	}

	static ObjectNode rendered() {
		ObjectNode payload = (ObjectNode) JSON.readTree("""
				{"to": ["nam@test.vn"], "cc": ["bao@test.vn", "anh@test.vn"], "from_name": "Trần Quốc Bảo",
				 "reply_to": "bao@test.vn", "render": {"template": "email_buoc_cuoi", "version": 1}}""");
		((ObjectNode) payload.get("render")).set("data",
				JSON.readTree(TestTemplates.text("mail/email_buoc_cuoi/v1.sample.json")));
		return payload;
	}

	@Test
	void aPayloadWithoutRenderGoesAsItIs() {
		JsonNode payload = JSON.readTree("{\"to\":\"a@x.vn\",\"template\":\"thong_bao_chung\",\"fill\":{\"tieu_de\":\"x\"}}");

		assertThat(handler(true).body(payload)).isSameAs(payload);
	}

	@Test
	void renderBecomesSubjectAndHtmlAndTheRestIsKept() {
		JsonNode body = handler(true).body(rendered());

		assertThat(body.has("render")).isFalse();
		assertThat(body.path("subject").asString()).startsWith("[DEMO] Phiếu PD2026-000132 chờ Anh/Chị phê duyệt");
		assertThat(body.path("html").asString()).contains("Kính gửi <b>Kế toán trưởng Trần Văn B</b>,");
		assertThat(body.path("to").toString()).isEqualTo("[\"nam@test.vn\"]");
		assertThat(body.path("cc").toString()).isEqualTo("[\"bao@test.vn\",\"anh@test.vn\"]");
		assertThat(body.path("from_name").asString()).isEqualTo("Trần Quốc Bảo");
		assertThat(body.path("reply_to").asString()).isEqualTo("bao@test.vn");
	}

	@Test
	void renderNextToTheServicesOwnTemplateOrSubjectIsAFinalError() {
		ObjectNode withTemplate = rendered().put("template", "thong_bao_chung");
		ObjectNode withSubject = rendered().put("subject", "x");

		assertThatThrownBy(() -> handler(false).body(withTemplate)).isInstanceOfSatisfying(IntegrationException.class,
				ex -> assertThat(ex.retryable()).isFalse());
		assertThatThrownBy(() -> handler(false).body(withSubject)).isInstanceOf(IntegrationException.class);
	}

	@Test
	void demoCcIsAddedToEveryEmailOnADemoEnvironment() {
		JsonNode rendered = handler(true, List.of(" debug@test.vn ", "", "debug@test.vn")).body(rendered());
		JsonNode plain = handler(true, List.of("debug@test.vn"))
			.body(JSON.readTree("{\"to\":\"a@x.vn\",\"cc\":\"b@x.vn\",\"template\":\"t\",\"fill\":{}}"));
		JsonNode noCc = handler(true, List.of("debug@test.vn")).body(JSON.readTree("{\"to\":\"a@x.vn\",\"subject\":\"s\"}"));

		assertThat(rendered.path("cc").toString()).isEqualTo("[\"bao@test.vn\",\"anh@test.vn\",\"debug@test.vn\"]");
		assertThat(plain.path("cc").toString()).isEqualTo("[\"b@x.vn\",\"debug@test.vn\"]");
		assertThat(noCc.path("cc").toString()).isEqualTo("[\"debug@test.vn\"]");
	}

	@Test
	void demoCcAlreadyARecipientIsNotAddedTwice() {
		JsonNode body = handler(true, List.of("NAM@test.vn", "bao@test.vn")).body(rendered());

		assertThat(body.path("cc").toString()).isEqualTo("[\"bao@test.vn\",\"anh@test.vn\"]");
	}

	@Test
	void demoCcGoesToBccWhenCcIsFull() {
		ObjectNode payload = (ObjectNode) JSON.readTree("{\"to\":\"a@x.vn\",\"subject\":\"s\"}");
		var cc = payload.putArray("cc");
		for (int i = 0; i < 50; i++) {
			cc.add("p" + i + "@x.vn");
		}

		JsonNode body = handler(true, List.of("debug@test.vn")).body(payload);

		assertThat(body.path("cc").size()).isEqualTo(50);
		assertThat(body.path("bcc").toString()).isEqualTo("[\"debug@test.vn\"]");
	}

	@Test
	void demoCcIsIgnoredOutsideDemo() {
		JsonNode payload = JSON.readTree("{\"to\":\"a@x.vn\",\"subject\":\"s\"}");

		assertThat(handler(false, List.of("debug@test.vn")).body(payload)).isSameAs(payload);
	}

}

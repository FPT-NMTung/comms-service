package vn.com.boltx.comms.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.com.boltx.comms.document.TestTemplates;
import vn.com.boltx.comms.integration.common.IntegrationException;

class MailTemplatesTests {

	static final JsonMapper JSON = JsonMapper.builder().build();
	static final String NOTICE = "Hệ thống Phê duyệt đang trong giai đoạn chạy thử";

	static MailTemplates templates(boolean demo) {
		return new MailTemplates(new MailProperties(demo, null, "https://onebolt-uat.ufznwr.easypanel.host"), TestTemplates.files());
	}

	static ObjectNode sample() {
		return (ObjectNode) JSON.readTree(TestTemplates.text("mail/email_buoc_cuoi/v1.sample.json"));
	}

	@Test
	void writesTheLastStepMailWithEscapedValues() {
		MailTemplates.Mail mail = templates(false).render("email_buoc_cuoi", 1, sample());

		assertThat(mail.subject()).isEqualTo("Phiếu PD2026-000132 chờ Anh/Chị phê duyệt – Đề nghị thanh toán hợp đồng ABC");
		assertThat(mail.html())
				.contains("Kính gửi <b>Kế toán trưởng Trần Văn B</b>,")
				.contains("Tôi là <b>Nguyễn Văn A</b> (<span>Phòng Tài chính</span>). Phiếu dưới đây đã được các cấp liên quan")
				.contains("125.000.000 VND")
				.contains("theo tiến độ &lt;hợp đồng&gt; &amp; phụ lục")
				.contains("<span>Lê Văn C</span> – <span>03/12/2026</span>: <i>Đồng ý.</i>")
				.contains("<span>Phạm Thị D</span> – <span>04/12/2026</span></li>")
				.contains("href=\"https://onebolt-uat.ufznwr.easypanel.host/approval/approval-boxes\"")
				.contains("Xin trân trọng cảm ơn Anh/Chị.")
				.contains("Thư gửi tự động từ hệ thống Phê duyệt.")
				.doesNotContain(NOTICE).doesNotContain("Trả lời thư này");
	}

	@Test
	void demoMarksTheSubjectAndAddsTheRedNotice() throws Exception {
		MailTemplates.Mail mail = templates(true).render("email_buoc_cuoi", 1, sample());
		Path out = Files.createDirectories(Path.of("target/preview"));
		Files.writeString(out.resolve("email_buoc_cuoi-v1.html"), mail.html());

		assertThat(mail.subject()).startsWith("[DEMO] Phiếu PD2026-000132");
		assertThat(mail.html()).contains("color:#dc2626\">" + NOTICE
				+ ". Email này chỉ nhằm mục đích kiểm tra, không yêu cầu Anh/Chị xử lý.</td>");
	}

	@Test
	void withoutNamesOrDepartmentTheGreetingStaysShort() {
		ObjectNode data = sample().put("to_names", "").put("greeting", "").put("department", "");
		data.remove("steps");

		String html = templates(false).render("email_buoc_cuoi", 1, data).html();

		assertThat(html).contains("Kính gửi Anh/Chị,").contains("Tôi là <b>Nguyễn Văn A</b>. Phiếu")
				.doesNotContain("Các bước đã duyệt");
	}

	@Test
	void aMissingFieldOrTemplateIsAFinalError() {
		MailTemplates templates = templates(false);
		JsonNode noSubject = sample().put("subject", " ");

		assertThatThrownBy(() -> templates.render("email_buoc_cuoi", 1, noSubject)).isInstanceOfSatisfying(
				IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse()).hasMessageContaining("subject");
		assertThatThrownBy(() -> templates.render("khong_co", 1, sample())).isInstanceOfSatisfying(
				IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse());
		assertThatThrownBy(() -> templates.render("../pdf", 1, sample())).isInstanceOf(IntegrationException.class);
	}

	@Test
	void aDescriptionMarkedHtmlKeepsItsFormattingButNothingUnsafe() {
		ObjectNode data = sample();
		ObjectNode field = ((tools.jackson.databind.node.ArrayNode) data.get("fields")).addObject();
		field.put("label", "Nội dung, lý do").put("html", true).put("value",
				"<p>Thanh toán <b>đợt 2</b></p><script>alert(1)</script><p onclick=\"x()\" style=\"color:red\">theo "
						+ "<a href=\"javascript:x()\">tiến độ</a></p><ul><li>Hợp đồng</li></ul><img src=\"http://x/y.png\">");

		for (String code : new String[] { "email_buoc_cuoi", "email_phieu_da_duyet" }) {
			ObjectNode d = code.equals("email_buoc_cuoi") ? data
					: (ObjectNode) JSON.readTree(TestTemplates.text("mail/" + code + "/v1.sample.json"));
			if (d != data) {
				((tools.jackson.databind.node.ArrayNode) d.get("fields")).add(field.deepCopy());
			}
			String html = templates(false).render(code, 1, d).html();

			assertThat(html).as(code)
					.contains("<p style=\"margin:0 0 6px\">Thanh toán <b>đợt 2</b></p>")
					.contains("<ul style=\"margin:0 0 6px;padding-left:20px\"><li>Hợp đồng</li></ul>")
					.contains("theo <a rel=\"nofollow\">tiến độ</a>")
					.doesNotContain("<script", "alert(1)", "onclick", "color:red", "javascript:", "<img")
					.contains("theo tiến độ &lt;hợp đồng&gt; &amp; phụ lục");
		}
	}

	@Test
	void cleaningLeavesNothingForAnEmptyEditor() {
		assertThat(MailHtml.clean("<p><br></p>")).isEmpty();
		assertThat(MailHtml.clean(null)).isEmpty();
		assertThat(MailHtml.clean("Chỉ chữ & ký hiệu <")).isEqualTo("Chỉ chữ &amp; ký hiệu &lt;");
	}


	static ObjectNode mailSample(String template) {
		return (ObjectNode) JSON.readTree(TestTemplates.text("mail/" + template + "/v1.sample.json"));
	}

	static MailTemplates.Mail preview(String template, ObjectNode data) throws Exception {
		MailTemplates.Mail mail = templates(false).render(template, 1, data);
		Files.writeString(Files.createDirectories(Path.of("target/preview")).resolve(template + "-v1.html"), mail.html());
		return mail;
	}

	@Test
	void theTurnMailSaysWhetherEarlierStepsApproved() throws Exception {
		ObjectNode data = mailSample("email_den_luot_duyet");
		assertThat(preview("email_den_luot_duyet", data).html())
				.contains("đã được các cấp liên quan xem xét và thông qua", "Các bước đã duyệt:", "Xem và phê duyệt")
				.doesNotContain("Tôi xin kính trình");

		data.putArray("steps");
		assertThat(templates(false).render("email_den_luot_duyet", 1, data).html())
				.contains("Tôi xin kính trình Anh/Chị xem xét và phê duyệt phiếu dưới đây.")
				.doesNotContain("các cấp liên quan", "Các bước đã duyệt:");
	}

	@Test
	void theDailyReminderListsRequestsAndTasks() throws Exception {
		ObjectNode data = mailSample("email_nhac_viec");
		MailTemplates.Mail mail = preview("email_nhac_viec", data);

		assertThat(mail.subject()).isEqualTo("Nhắc việc ngày 09/12/2026: 2 phiếu chờ duyệt, 3 công việc chưa xong");
		assertThat(mail.html())
				.contains("Kính gửi <b>Trưởng phòng Nguyễn Văn A</b>", "Phiếu chờ Anh/Chị duyệt (<span>2</span>)",
						"Tạm ứng công tác &lt;Hà Nội&gt; &amp; Đà Nẵng", "Công việc chưa xong (<span>3</span>)",
						"<span>01/12/2026</span> (quá hạn)", "/approval/approval-boxes")
				.doesNotContain("phiếu khác", "công việc khác");

		data.put("request_count", 0).putArray("requests");
		data.put("more_tasks", 5);
		assertThat(templates(false).render("email_nhac_viec", 1, data).html())
				.doesNotContain("Phiếu chờ Anh/Chị duyệt", "/approval/approval-boxes")
				.contains("Và <span>5</span> công việc khác.");
	}

	@Test
	void theWebUrlComesFromSettingsAndBlankLeavesTheButtonOut() throws Exception {
		MailTemplates other = new MailTemplates(new MailProperties(false, null, " https://onebolt.vn/ "), TestTemplates.files());
		assertThat(other.render("email_den_luot_duyet", 1, mailSample("email_den_luot_duyet")).html())
				.contains("href=\"https://onebolt.vn/approval/approval-boxes\"").doesNotContain("easypanel");

		MailTemplates none = new MailTemplates(new MailProperties(false, null, null), TestTemplates.files());
		for (String code : new String[] { "email_buoc_cuoi", "email_den_luot_duyet", "email_nhac_viec", "email_phieu_da_duyet" }) {
			assertThat(none.render(code, 1, mailSample(code)).html()).as(code).doesNotContain("<a ", "/approval/");
		}
	}

	@Test
	void withoutAGreetingTheOldPayloadStillGreetsByName() throws Exception {
		for (String code : new String[] { "email_buoc_cuoi", "email_den_luot_duyet" }) {
			ObjectNode data = mailSample(code);
			data.remove("greeting");
			assertThat(templates(false).render(code, 1, data).html()).as(code).contains("Kính gửi Anh/Chị <b>Trần Văn B</b>,");
		}
		ObjectNode reminder = mailSample("email_nhac_viec");
		reminder.remove("greeting");
		assertThat(templates(false).render("email_nhac_viec", 1, reminder).html()).contains("Kính gửi Anh/Chị <b>Nguyễn Văn A</b>,");
		ObjectNode approved = mailSample("email_phieu_da_duyet");
		approved.remove("greeting");
		assertThat(templates(false).render("email_phieu_da_duyet", 1, approved).html()).contains("Kính gửi Anh/Chị <b>Nguyễn Văn A</b>,");
	}

}

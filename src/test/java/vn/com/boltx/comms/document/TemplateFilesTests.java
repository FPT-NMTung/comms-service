package vn.com.boltx.comms.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.FileSystemUtils;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.com.boltx.comms.integration.common.IntegrationException;
import vn.com.boltx.comms.mail.MailProperties;
import vn.com.boltx.comms.mail.MailTemplates;

class TemplateFilesTests {

	static final JsonMapper JSON = JsonMapper.builder().build();
	static final String MAIL = "mail/email_buoc_cuoi/v1.html";

	static JsonNode mailSample() {
		return JSON.readTree(TestTemplates.text("mail/email_buoc_cuoi/v1.sample.json"));
	}

	/** A copy of the repo's templates in dir, to change freely. */
	static TemplateFiles copy(Path dir) throws Exception {
		FileSystemUtils.copyRecursively(TestTemplates.DIR, dir);
		return new TemplateFiles(new TemplateProperties(dir.toString()));
	}

	static MailTemplates mail(TemplateFiles files) {
		return new MailTemplates(new MailProperties(false, null, "https://onebolt-uat.ufznwr.easypanel.host"), files);
	}

	@Test
	void aChangedTemplateCountsAtTheNextRender(@TempDir Path dir) throws Exception {
		MailTemplates mail = mail(copy(dir));
		assertThat(mail.render("email_buoc_cuoi", 1, mailSample()).html()).contains("Kính gửi <b>Kế toán trưởng Trần Văn B</b>");

		Files.writeString(dir.resolve(MAIL), "<p>Bản sửa: <b th:text=\"${d.requester}\"></b></p>");
		assertThat(mail.render("email_buoc_cuoi", 1, mailSample()).html()).isEqualTo("<p>Bản sửa: <b>Nguyễn Văn A</b></p>");

		Files.delete(dir.resolve(MAIL));
		assertThatThrownBy(() -> mail.render("email_buoc_cuoi", 1, mailSample()))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse())
				.hasMessageContaining("Không có mẫu thư email_buoc_cuoi v1");
	}

	@Test
	void theRequiredFieldsAreReadFromTheFolderToo(@TempDir Path dir) throws Exception {
		MailTemplates mail = mail(copy(dir));
		JsonNode noSubject = ((ObjectNode) mailSample()).put("subject", "");
		assertThatThrownBy(() -> mail.render("email_buoc_cuoi", 1, noSubject)).hasMessageContaining("subject");

		Files.writeString(dir.resolve("mail/email_buoc_cuoi/v1.required.txt"), "requester\n");
		assertThat(mail.render("email_buoc_cuoi", 1, noSubject).subject()).isEmpty();
	}

	@Test
	void theApprovedMailListsTheRequestAndItsSteps(@TempDir Path dir) throws Exception {
		MailTemplates mail = mail(copy(dir));
		ObjectNode data = (ObjectNode) JSON.readTree(TestTemplates.text("mail/email_phieu_da_duyet/v1.sample.json"));
		MailTemplates.Mail sent = mail.render("email_phieu_da_duyet", 1, data);
		assertThat(sent.subject()).isEqualTo("Phiếu PD2026-000132 đã được phê duyệt – Đề nghị thanh toán hợp đồng ABC");
		assertThat(sent.html()).contains("Kính gửi <b>Chuyên viên mua hàng Nguyễn Văn A</b>", "phê duyệt hoàn tất", "Ngày hoàn tất",
				"Trần Văn B", "Thanh toán đợt 2 theo tiến độ &lt;hợp đồng&gt; &amp; phụ lục", "Tờ trình (PDF)",
				"href=\"https://onebolt-uat.ufznwr.easypanel.host/approval/file/28f6d362-9a6a-4963-bf1e-f203f696e5d4\"");

		data.putNull("file_id");
		assertThat(mail.render("email_phieu_da_duyet", 1, data).html())
				.doesNotContain("Tờ trình (PDF)", "/approval/file/", "/approval/approval-boxes", "<a ");
	}

	@Test
	void aBrokenTemplateIsAFinalError(@TempDir Path dir) throws Exception {
		MailTemplates mail = mail(copy(dir));
		Files.writeString(dir.resolve(MAIL), "<p th:text=\"${d.requester\"></p>");

		assertThatThrownBy(() -> mail.render("email_buoc_cuoi", 1, mailSample()))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse())
				.hasMessageContaining("email_buoc_cuoi/v1");
	}

	@Test
	void aPdfTakesTheFoldersSharedPiecesStylesheetAndLogo(@TempDir Path dir) throws Exception {
		TemplateFiles files = copy(dir);
		Files.writeString(dir.resolve("pdf/_shared/base.css"), "/* css-cua-thu-muc */");
		Files.writeString(dir.resolve("pdf/_shared/parts.html"), """
				<html xmlns:th="http://www.thymeleaf.org"><body>
				<div th:fragment="header">phan-dau-cua-thu-muc</div><div th:fragment="nation"></div><div th:fragment="signers"></div>
				</body></html>""");
		Files.write(dir.resolve("logo/bolt-holdings.png"), new byte[] { 1, 2, 3 });

		String html = new PdfTemplates(files).render("to_trinh", 1, JSON.readTree(TestTemplates.text("pdf/to_trinh/v1.sample.json")));

		assertThat(html).contains("css-cua-thu-muc").contains("phan-dau-cua-thu-muc");
		assertThat(files.read("logo/bolt-holdings.png")).containsExactly(1, 2, 3);
	}

	@Test
	void onlyFilesInsideTheFolderAreRead(@TempDir Path root) throws Exception {
		Files.writeString(root.resolve("secret.txt"), "x");
		TemplateFiles files = copy(root.resolve("templates"));

		assertThat(files.exists("../secret.txt")).isFalse();
		assertThat(files.exists(MAIL)).isTrue();
	}

	@Test
	void commsDoesNotStartWithoutTheFolder(@TempDir Path root) {
		assertThatThrownBy(() -> new TemplateFiles(new TemplateProperties(root.resolve("khong-co").toString())))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("TEMPLATE_DIR");
		assertThatThrownBy(() -> new TemplateFiles(new TemplateProperties(" "))).isInstanceOf(IllegalStateException.class);
	}

}

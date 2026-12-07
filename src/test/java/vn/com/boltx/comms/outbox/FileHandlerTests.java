package vn.com.boltx.comms.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tools.jackson.databind.json.JsonMapper;
import vn.com.boltx.comms.document.DocumentPdfTests;
import vn.com.boltx.comms.document.DocumentService;
import vn.com.boltx.comms.document.PdfTemplates;
import vn.com.boltx.comms.document.TestTemplates;
import vn.com.boltx.comms.file.FileProperties;
import vn.com.boltx.comms.integration.common.IntegrationException;
import vn.com.boltx.comms.outbox.handler.FileHandler;

class FileHandlerTests {

	static final JsonMapper JSON = JsonMapper.builder().build();

	private static OutboxMessage row(String type, String payload) {
		return new OutboxMessage(UUID.randomUUID(), "FILE", type, "request", UUID.randomUUID(), payload, "{}", 1);
	}

	private static String payload(String fileName) throws Exception {
		var sample = JSON.readTree(TestTemplates.text("pdf/to_trinh_ho_so/v1.sample.json"));
		return JSON.writeValueAsString(JSON.createObjectNode().put("template", "to_trinh_ho_so").put("version", 1)
				.put("file_name", fileName).set("data", sample));
	}

	private static FileHandler handler(Path dir) {
		return new FileHandler(new DocumentService(new PdfTemplates(TestTemplates.files()), DocumentPdfTests.pdf()),
				JSON, new FileProperties(dir.toString()), new OutboxProcessorTests.FakeStore(), Optional.empty());
	}

	@Test
	void writesThePdfAndSanitisesTheName(@TempDir Path dir) throws Exception {
		FileHandler handler = handler(dir);

		handler.handle(row("GENERATE_PDF", payload("PD2026/000001.pdf")));
		handler.handle(row("GENERATE_PDF", payload("PD2026/000001.pdf")));

		try (var files = Files.list(dir)) {
			assertThat(files.map(p -> p.getFileName().toString())).containsExactly("PD2026_000001.pdf");
		}
		assertThat(Files.readAllBytes(dir.resolve("PD2026_000001.pdf"))).startsWith("%PDF-".getBytes());
	}

	@Test
	void anUnknownTypeOrTemplateIsAFinalError(@TempDir Path dir) throws Exception {
		FileHandler handler = handler(dir);

		assertThatThrownBy(() -> handler.handle(row("OTHER", payload("a.pdf")))).isInstanceOfSatisfying(
				IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse());
		assertThatThrownBy(() -> handler.handle(row("GENERATE_PDF", "{\"template\":\"khong_co\",\"version\":1,\"data\":{}}")))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse());
	}

}

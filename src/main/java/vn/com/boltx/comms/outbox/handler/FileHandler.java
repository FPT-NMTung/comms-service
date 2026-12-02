package vn.com.boltx.comms.outbox.handler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.com.boltx.comms.document.DocumentService;
import vn.com.boltx.comms.file.FileProperties;
import vn.com.boltx.comms.integration.common.IntegrationException;
import vn.com.boltx.comms.outbox.OutboxHandler;
import vn.com.boltx.comms.outbox.OutboxMessage;

/**
 * Channel FILE, type GENERATE_PDF: payload {template, version, file_name, data}. The PDF is written to the output
 * folder (same name again overwrites it, so a retry is harmless); sending it on comes later.
 */
@Component
public class FileHandler implements OutboxHandler {

	private final DocumentService documents;
	private final JsonMapper json;
	private final Path dir;

	public FileHandler(DocumentService documents, JsonMapper json, FileProperties properties) {
		this.documents = documents;
		this.json = json;
		this.dir = Path.of(properties.outputDir());
	}

	@Override
	public String channel() {
		return "FILE";
	}

	@Override
	public void handle(OutboxMessage message) {
		if (!"GENERATE_PDF".equals(message.type())) {
			throw IntegrationException.permanent("Loại việc FILE không hỗ trợ: " + message.type());
		}
		JsonNode payload = json.readTree(message.payload());
		byte[] pdf = documents.render(payload.path("template").asString(""), payload.path("version").asInt(0),
				payload.path("data"));
		String name = payload.path("file_name").asString("").replaceAll("[^A-Za-z0-9._-]", "_");
		if (name.isBlank() || name.startsWith(".")) {
			name = message.id() + ".pdf";
		}
		try {
			Files.createDirectories(dir);
			Path tmp = Files.createTempFile(dir, "pdf-", ".tmp");
			Files.write(tmp, pdf);
			Files.move(tmp, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException ex) {
			throw IntegrationException.retryable("Không ghi được file " + name + ": " + ex.getMessage());
		}
	}

}

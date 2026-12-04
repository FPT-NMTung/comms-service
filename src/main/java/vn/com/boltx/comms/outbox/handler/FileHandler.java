package vn.com.boltx.comms.outbox.handler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.com.boltx.comms.document.DocumentService;
import vn.com.boltx.comms.file.FileProperties;
import vn.com.boltx.comms.integration.cms.CmsDocuments;
import vn.com.boltx.comms.integration.cms.CmsFolders;
import vn.com.boltx.comms.integration.cms.CmsFolders.Level;
import vn.com.boltx.comms.integration.common.IntegrationException;
import vn.com.boltx.comms.outbox.OutboxHandler;
import vn.com.boltx.comms.outbox.OutboxMessage;
import vn.com.boltx.comms.outbox.OutboxStore;

/**
 * Channel FILE, type GENERATE_PDF: payload {template, version, file_name, data, cms?}. With CMS configured the PDF
 * becomes a document there, in the folders {@code cms.folder} names (see README); a row without {@code cms} goes to
 * "Chưa phân loại" / month. Without CMS the PDF is written to the output folder (same name again overwrites it, so a retry
 * is harmless).
 */
@Component
public class FileHandler implements OutboxHandler {

	private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
	private static final String UNSORTED = "Chưa phân loại";

	private final DocumentService documents;
	private final JsonMapper json;
	private final Path dir;
	private final OutboxStore store;
	private final CmsDocuments cms;
	private final Clock clock;

	@Autowired
	public FileHandler(DocumentService documents, JsonMapper json, FileProperties properties, OutboxStore store,
			Optional<CmsDocuments> cms) {
		this(documents, json, properties, store, cms.orElse(null), Clock.system(ZONE));
	}

	public FileHandler(DocumentService documents, JsonMapper json, FileProperties properties, OutboxStore store,
			CmsDocuments cms, Clock clock) {
		this.documents = documents;
		this.json = json;
		this.dir = Path.of(properties.outputDir());
		this.store = store;
		this.cms = cms;
		this.clock = clock;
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
		String fileName = payload.path("file_name").asString("");
		if (cms != null && isDone(message)) {
			return;
		}
		byte[] pdf = documents.render(payload.path("template").asString(""), payload.path("version").asInt(0),
				payload.path("data"));
		if (cms != null) {
			cms.store(request(payload, fileName), pdf, new RowProgress(message));
			return;
		}
		writeToDisk(message, fileName, pdf);
	}

	private boolean isDone(OutboxMessage message) {
		return json.readTree(message.state() == null ? "{}" : message.state()).hasNonNull(CmsDocuments.DOCUMENT_ID);
	}

	private CmsDocuments.Request request(JsonNode payload, String fileName) {
		JsonNode block = payload.path("cms");
		String base = fileName.replaceFirst("\\.[A-Za-z0-9]{1,5}$", "");
		if (block.isObject()) {
			List<Level> folder = CmsFolders.levels(block.path("folder"));
			ObjectNode fields = block.path("fields").isObject() ? (ObjectNode) block.path("fields").deepCopy() : null;
			return new CmsDocuments.Request(folder, block.path("name").asString(base), fileName,
					block.path("doc_type").asString(null), fields);
		}
		// Until approval sends its tree: one plainly temporary bucket, never a folder that could clash with the tree's
		// own legal entity folders later.
		String month = YearMonth.now(clock).toString();
		ObjectNode fields = json.createObjectNode().put("document_number", base);
		String subject = payload.path("data").path("subject").asString("").strip();
		if (!subject.isEmpty()) {
			fields.put("summary", subject);
		}
		return new CmsDocuments.Request(
				List.of(new Level("UNSORTED", null, UNSORTED), new Level("MONTH:" + month, month, month)),
				base, fileName, null, fields);
	}

	private void writeToDisk(OutboxMessage message, String fileName, byte[] pdf) {
		String name = fileName.replaceAll("[^A-Za-z0-9._-]", "_");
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

	private final class RowProgress implements CmsDocuments.Progress {

		private final OutboxMessage message;
		private final Map<String, String> state = new HashMap<>();

		RowProgress(OutboxMessage message) {
			this.message = message;
			json.readTree(message.state() == null ? "{}" : message.state()).properties()
					.forEach(e -> state.put(e.getKey(), e.getValue().asString(null)));
		}

		@Override
		public String get(String key) {
			return state.get(key);
		}

		@Override
		public void save(Map<String, String> changes) {
			ObjectNode patch = json.createObjectNode();
			changes.forEach((k, v) -> {
				if (v == null) {
					patch.putNull(k);
				}
				else {
					patch.put(k, v);
				}
			});
			if (!store.saveState(message, json.writeValueAsString(patch))) {
				throw IntegrationException.retryable("Dòng outbox " + message.id() + " không còn là của mình (hết khoá)");
			}
			state.putAll(changes);
			changes.forEach((k, v) -> {
				if (v == null) {
					state.remove(k);
				}
			});
		}

	}

}

package vn.com.boltx.comms.integration.cms;

import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.com.boltx.comms.integration.cms.CmsFolders.Level;
import vn.com.boltx.comms.integration.common.IntegrationException;

/**
 * Puts one file into CMS as a document: folder path, upload, then create or update the document. Every id CMS hands
 * back is saved to {@link Progress} at once, so a retry carries on where the last try stopped instead of uploading or
 * creating twice. A document is one per folder and name: an existing one gets the new file (CMS moves the old file to
 * its trash). The find-then-create runs under a lock on that folder and name. A file is deleted again only when CMS
 * clearly refuses the document (4xx).
 */
@Component
@ConditionalOnExpression(CmsProperties.ENABLED)
public class CmsDocuments {

	/**
	 * What to store. {@code folder} below the root; {@code name} of the document; {@code fileName} of the file;
	 * {@code fields} extra document fields (document_number, summary, issued_date, uploaded_by_department).
	 */
	public record Request(List<Level> folder, String name, String fileName, String docType, ObjectNode fields) {
	}

	public record Result(String folderId, String fileId, String documentId) {
	}

	/** Where the ids of one piece of work are kept between tries (the outbox row's state). */
	public interface Progress {

		String get(String key);

		/** A null value removes the key. */
		void save(ObjectNode changes);

	}

	public static final String FOLDER_ID = "cms_folder_id";
	/** Every level's folder, [{key, id}]: approval keeps the ids it needs (a legal entity's folder). */
	public static final String FOLDER_PATH = "cms_folder_path";
	public static final String FILE_ID = "cms_file_id";
	public static final String DOCUMENT_ID = "cms_document_id";

	private static final Logger log = LoggerFactory.getLogger(CmsDocuments.class);

	private final CmsClient client;
	private final CmsFolders folders;
	private final CmsLocks locks;
	private final JsonMapper json;
	private final String defaultDocType;

	public CmsDocuments(CmsClient client, CmsFolders folders, CmsLocks locks, JsonMapper json, CmsProperties props) {
		this.client = client;
		this.folders = folders;
		this.locks = locks;
		this.json = json;
		this.defaultDocType = props.docType();
	}

	public Result store(Request request, byte[] content, Progress progress) {
		String done = progress.get(DOCUMENT_ID);
		if (done != null) {
			return new Result(progress.get(FOLDER_ID), progress.get(FILE_ID), done);
		}
		String name = CmsNames.document(request.name());
		if (name.isEmpty()) {
			throw IntegrationException.permanent("cms: văn bản không có tên");
		}
		String fileName = CmsNames.file(request.fileName());
		if (fileName.isEmpty()) {
			fileName = CmsNames.file(name + ".pdf");
		}
		// A retry keeps the folder of the first try, even when the path would now resolve elsewhere (a new month).
		String folderId = progress.get(FOLDER_ID);
		if (folderId == null) {
			List<CmsFolders.Resolved> path;
			try {
				path = folders.resolve(request.folder(), false);
			}
			catch (IntegrationException ex) {
				folders.forget();
				throw ex;
			}
			folderId = path.getLast().id();
			ObjectNode changes = json.createObjectNode().put(FOLDER_ID, folderId);
			changes.set(FOLDER_PATH, CmsFolders.pathNode(json, path));
			progress.save(changes);
		}
		String fileId = progress.get(FILE_ID);
		if (fileId == null) {
			fileId = client.uploadFile(fileName, content);
			progress.save(json.createObjectNode().put(FILE_ID, fileId));
		}
		// Only the CMS calls run under the lock; progress is saved outside it, so a lock never waits for a second
		// database connection. A crash before DOCUMENT_ID is saved is found again by name on the retry.
		String folder = folderId;
		String file = fileId;
		Saved saved;
		try {
			saved = locks.withLock("cms-doc:" + folderId + "/" + name,
					() -> save(request, name, folder, file));
		}
		catch (IntegrationException ex) {
			// A lost answer or a CMS error may come after the document took the file; only a clear refusal frees it.
			if (!ex.outcomeUnknown() && !ex.retryable()) {
				dropFile(fileId, progress);
				folders.forget();
			}
			throw ex;
		}
		progress.save(json.createObjectNode().put(DOCUMENT_ID, saved.documentId()));
		log.info("CMS: {} văn bản {} ({}) trong thư mục {}, file {}", saved.updated() ? "cập nhật" : "tạo", name,
				saved.documentId(), folderId, fileId);
		return new Result(folderId, fileId, saved.documentId());
	}

	private record Saved(String documentId, boolean updated) {
	}

	private Saved save(Request request, String name, String folderId, String fileId) {
		Optional<String> existing = client.findDocument(folderId, name);
		ObjectNode body = json.createObjectNode();
		existing.ifPresent(id -> body.put("id", id));
		if (request.fields() != null) {
			body.setAll(request.fields());
		}
		body.put("menu_item", folderId)
				.put("name", name)
				.put("doc_type", request.docType() == null || request.docType().isBlank() ? defaultDocType
						: request.docType())
				.put("file", fileId);
		return new Saved(client.saveDocument(body), existing.isPresent());
	}

	private void dropFile(String fileId, Progress progress) {
		try {
			client.deleteFile(fileId);
		}
		catch (IntegrationException ex) {
			log.warn("CMS: không xoá được file {}: {}", fileId, ex.getMessage());
			return;
		}
		progress.save(json.createObjectNode().putNull(FILE_ID).putNull(FOLDER_ID).putNull(FOLDER_PATH));
	}

}

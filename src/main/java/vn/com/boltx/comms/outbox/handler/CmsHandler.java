package vn.com.boltx.comms.outbox.handler;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;
import vn.com.boltx.comms.integration.cms.CmsDocuments;
import vn.com.boltx.comms.integration.cms.CmsFolders;
import vn.com.boltx.comms.integration.cms.CmsProperties;
import vn.com.boltx.comms.integration.common.IntegrationException;
import vn.com.boltx.comms.outbox.OutboxHandler;
import vn.com.boltx.comms.outbox.OutboxMessage;
import vn.com.boltx.comms.outbox.OutboxStore;

/**
 * Channel CMS, type ENSURE_FOLDER: payload {cms: {folder: [...]}}. Finds or makes (or renames) the folder path and
 * writes the last folder's id to the row's state (cms_folder_id); approval copies it to its own row when the row is
 * DONE (a project's folder: project.cms_folder_id). Without CMS configured the channel is not served and rows wait.
 */
@Component
@ConditionalOnExpression(CmsProperties.ENABLED)
public class CmsHandler implements OutboxHandler {

	private final CmsFolders folders;
	private final OutboxStore store;
	private final JsonMapper json;

	public CmsHandler(CmsFolders folders, OutboxStore store, JsonMapper json) {
		this.folders = folders;
		this.store = store;
		this.json = json;
	}

	@Override
	public String channel() {
		return "CMS";
	}

	@Override
	public void handle(OutboxMessage message) {
		if (!"ENSURE_FOLDER".equals(message.type())) {
			throw IntegrationException.permanent("Loại việc CMS không hỗ trợ: " + message.type());
		}
		var levels = CmsFolders.levels(json.readTree(message.payload()).path("cms").path("folder"));
		String folderId;
		try {
			folderId = folders.resolve(levels, true);
		}
		catch (IntegrationException ex) {
			folders.forget();
			throw ex;
		}
		String patch = json.writeValueAsString(json.createObjectNode().put(CmsDocuments.FOLDER_ID, folderId));
		if (!store.saveState(message, patch)) {
			throw IntegrationException.retryable("Dòng outbox " + message.id() + " không còn là của mình (hết khoá)");
		}
	}

}

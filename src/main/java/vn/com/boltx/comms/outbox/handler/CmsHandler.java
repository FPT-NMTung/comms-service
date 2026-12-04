package vn.com.boltx.comms.outbox.handler;

import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.com.boltx.comms.integration.cms.CmsDocuments;
import vn.com.boltx.comms.integration.cms.CmsFolders;
import vn.com.boltx.comms.integration.cms.CmsProperties;
import vn.com.boltx.comms.integration.common.IntegrationException;
import vn.com.boltx.comms.outbox.OutboxHandler;
import vn.com.boltx.comms.outbox.OutboxMessage;
import vn.com.boltx.comms.outbox.OutboxStore;

/**
 * Channel CMS, type ENSURE_FOLDER: payload {cms: {folder: [...]}}. Finds or makes the folder path, renames its last
 * folder, and writes that folder's id (cms_folder_id) and every level's id (cms_folder_path) to the row's state;
 * approval copies them to its own rows when the row is DONE (project.cms_folder_id, chain.cms_folder_id, a legal
 * entity's folder). Without CMS configured the channel is not served and rows wait.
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
		List<CmsFolders.Resolved> path;
		try {
			path = folders.resolve(levels, true);
		}
		catch (IntegrationException ex) {
			folders.forget();
			throw ex;
		}
		ObjectNode patch = json.createObjectNode().put(CmsDocuments.FOLDER_ID, path.getLast().id());
		patch.set(CmsDocuments.FOLDER_PATH, CmsFolders.pathNode(json, path));
		if (!store.saveState(message, json.writeValueAsString(patch))) {
			throw IntegrationException.retryable("Dòng outbox " + message.id() + " không còn là của mình (hết khoá)");
		}
	}

}

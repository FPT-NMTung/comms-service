package vn.com.boltx.comms.integration.cms;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import vn.com.boltx.comms.integration.cms.CmsClient.Folder;
import vn.com.boltx.comms.integration.common.IntegrationException;

/**
 * Finds or creates a path of folders under the root, one level at a time, each under a lock on the path so far: two
 * files for the same new folder make it once, files for other folders do not wait. CMS itself is the record of what
 * exists (no mapping table yet); a level is found by its exact name, or by its code at the start of the name, in which
 * case the name is brought up to date when the caller names folders. Found folders are remembered until a later step
 * fails.
 */
@Component
@ConditionalOnExpression(CmsProperties.ENABLED)
public class CmsFolders {

	/** One level of the path. {@code key} is stable (ids, not names); {@code code} is optional. */
	public record Level(String key, String code, String name) {
	}

	private static final Logger log = LoggerFactory.getLogger(CmsFolders.class);

	private final CmsClient client;
	private final CmsLocks locks;
	private final String rootId;
	private final Map<String, Folder> known = new ConcurrentHashMap<>();
	private volatile Integer rootLevel;

	public CmsFolders(CmsClient client, CmsLocks locks, CmsProperties props) {
		this.client = client;
		this.locks = locks;
		this.rootId = props.rootFolderId();
	}

	/** A level of a resolved path and the id of its folder. */
	public record Resolved(String key, String id) {
	}

	/**
	 * The folder of every level of the path, top level first. {@code rename}: the last folder, when found by its code,
	 * takes the name asked for. Only the work that names that folder (ENSURE_FOLDER) renames it, and never the levels
	 * above: those names were taken when the row was queued and may be older than the folders' current names.
	 */
	public List<Resolved> resolve(List<Level> path, boolean rename) {
		String parentId = rootId;
		int parentLevel = rootLevel();
		StringBuilder key = new StringBuilder();
		List<Resolved> out = new ArrayList<>(path.size());
		for (int i = 0; i < path.size(); i++) {
			Level level = path.get(i);
			boolean renameThis = rename && i == path.size() - 1;
			key.append('/').append(level.key());
			String pathKey = key.toString();
			String name = CmsNames.folder(level.name());
			Folder folder = known.get(pathKey);
			if (folder == null || (renameThis && !folder.name().equals(name))) {
				String pid = parentId;
				int plevel = parentLevel;
				folder = locks.withLock("cms-folder:" + pathKey,
						() -> findOrCreate(pid, plevel, level, name, renameThis));
				known.put(pathKey, folder);
			}
			out.add(new Resolved(level.key(), folder.id()));
			parentId = folder.id();
			parentLevel = folder.level();
		}
		return out;
	}

	/** The path's ids as the outbox row keeps them (cms_folder_path): [{key, id}], top level first. */
	public static ArrayNode pathNode(JsonMapper json, List<Resolved> path) {
		ArrayNode out = json.createArrayNode();
		path.forEach(r -> out.addObject().put("key", r.key()).put("id", r.id()));
		return out;
	}

	/** The levels of a payload's {@code cms.folder}: [{key, code?, name}], top level first. */
	public static List<Level> levels(JsonNode folder) {
		List<Level> out = new ArrayList<>();
		for (JsonNode n : folder) {
			String name = n.path("name").asString("");
			out.add(new Level(n.path("key").asString(name), n.path("code").asString(null), name));
		}
		if (out.isEmpty()) {
			throw IntegrationException.permanent("cms.folder trống");
		}
		return out;
	}

	/** Forgets what was found, so the next file looks again (a folder may have been deleted in CMS). */
	public void forget() {
		known.clear();
	}

	private Folder findOrCreate(String parentId, int parentLevel, Level level, String name, boolean rename) {
		List<Folder> children = client.children(parentId);
		Folder found = children.stream().filter(f -> CmsNames.same(f.name(), name)).findFirst()
				.or(() -> children.stream().filter(f -> CmsNames.startsWithCode(f.name(), level.code())).findFirst())
				.orElse(null);
		int childLevel = parentLevel + 1;
		if (found == null) {
			Folder created = client.createFolder(parentId, childLevel, name);
			log.info("CMS: tạo thư mục {} ({}) trong {}", name, created.id(), parentId);
			return new Folder(created.id(), name, created.level() > 0 ? created.level() : childLevel);
		}
		int foundLevel = found.level() > 0 ? found.level() : childLevel;
		if (found.name().equals(name) || !rename) {
			return new Folder(found.id(), found.name(), foundLevel);
		}
		client.renameFolder(found.id(), name);
		log.info("CMS: đổi tên thư mục {} từ {} thành {}", found.id(), found.name(), name);
		return new Folder(found.id(), name, foundLevel);
	}

	private int rootLevel() {
		Integer level = rootLevel;
		if (level == null) {
			level = client.folder(rootId).level();
			rootLevel = level;
		}
		return level;
	}

}

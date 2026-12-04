package vn.com.boltx.comms.integration.cms;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.com.boltx.comms.integration.common.ExternalHttp;
import vn.com.boltx.comms.integration.common.IntegrationException;

/**
 * The CMS calls approval needs (approval/doc/API Folder.xlsx). Folders are Directus items (menu_items) and files are
 * Directus files, both answering {@code {data: …}}; documents go through the CMS's own /worker flows, whose answers are
 * not documented, so their ids are looked for in more than one place. Never reads a document by id: that counts a view.
 */
@Component
@ConditionalOnExpression(CmsProperties.ENABLED)
public class CmsClient {

	public record Folder(String id, String name, int level) {
	}

	private final ExternalHttp http;
	private final JsonMapper json;

	public CmsClient(CmsProperties props, JsonMapper json) {
		this.http = new ExternalHttp("cms", props.url(), props.token(), props.connectTimeout(), props.readTimeout(),
				json);
		this.json = json;
	}

	public Folder folder(String id) {
		JsonNode res = http.send(HttpMethod.GET,
				b -> b.path("/items/menu_items/{id}").queryParam("fields", "id,name,level").build(id), null);
		return folderOf(res.path("data"), 0, "đọc thư mục " + id);
	}

	public List<Folder> children(String parentId) {
		JsonNode res = http.send(HttpMethod.GET, b -> b.path("/items/menu_items")
				.queryParam("fields", "id,name,level")
				.queryParam("filter[parent][_eq]", "{parent}")
				.queryParam("sort", "sort,name")
				.queryParam("limit", "-1")
				.build(Map.of("parent", parentId)), null);
		List<Folder> out = new ArrayList<>();
		res.path("data").forEach(n -> {
			if (n.hasNonNull("id")) {
				out.add(new Folder(n.path("id").asString(), n.path("name").asString(""), n.path("level").asInt(0)));
			}
		});
		return out;
	}

	public Folder createFolder(String parentId, int level, String name) {
		ObjectNode body = json.createObjectNode()
				.put("name", name)
				.put("parent", parentId)
				.put("level", level)
				.put("menu_flag", 1)
				.put("view_flag", 1)
				.put("update_flag", 1)
				.put("status", "published")
				.put("sort", 1);
		JsonNode res = http.send(HttpMethod.POST, b -> b.path("/items/menu_items").build(), body);
		return folderOf(res.path("data"), level, "tạo thư mục " + name);
	}

	public void renameFolder(String id, String name) {
		http.send(HttpMethod.PATCH, b -> b.path("/items/menu_items/{id}").build(id),
				json.createObjectNode().put("name", name));
	}

	public String uploadFile(String fileName, byte[] content) {
		JsonNode res = http.upload(b -> b.path("/files").build(), "file", fileName, content);
		return idOf(res, "tải file " + fileName);
	}

	public void deleteFile(String id) {
		http.send(HttpMethod.DELETE, b -> b.path("/files/{id}").build(id), null);
	}

	/** Creates a document, or changes the one named by {@code body.id} (its old file goes to the CMS trash). */
	public String saveDocument(ObjectNode body) {
		JsonNode res = http.send(HttpMethod.POST, b -> b.path("/worker/update-document").build(), body);
		if (res.hasNonNull("ok") && !res.path("ok").asBoolean()) {
			throw IntegrationException.permanent("cms: " + res.path("error").asString("lưu văn bản không thành công"));
		}
		String id = findId(res);
		if (id == null && body.hasNonNull("id")) {
			return body.path("id").asString();
		}
		if (id == null) {
			throw new IntegrationException("cms: lưu văn bản xong nhưng không đọc được id văn bản", true, true, null);
		}
		return id;
	}

	public Optional<String> findDocument(String folderId, String name) {
		JsonNode res = http.send(HttpMethod.GET, b -> b.path("/worker/documents")
				.queryParam("main_menu", "{folder}")
				.queryParam("name", "{name}")
				.queryParam("page", 1)
				.queryParam("record_per_page", 50)
				.build(Map.of("folder", folderId, "name", name)), null);
		JsonNode rows = res.isArray() ? res : firstArray(res, "data", "items", "documents", "rows");
		for (JsonNode n : rows) {
			if (name.equals(n.path("name").asString(null)) && n.hasNonNull("id")) {
				return Optional.of(n.path("id").asString());
			}
		}
		return Optional.empty();
	}

	private static JsonNode firstArray(JsonNode res, String... fields) {
		for (String f : fields) {
			JsonNode n = res.path(f);
			if (n.isArray()) {
				return n;
			}
			if (n.path("items").isArray()) {
				return n.path("items");
			}
		}
		return res.path("__none__");
	}

	private static Folder folderOf(JsonNode n, int level, String what) {
		if (!n.hasNonNull("id")) {
			throw new IntegrationException("cms: " + what + " xong nhưng không đọc được id", true, true, null);
		}
		return new Folder(n.path("id").asString(), n.path("name").asString(""), n.path("level").asInt(level));
	}

	private static String idOf(JsonNode res, String what) {
		String id = findId(res);
		if (id == null) {
			throw new IntegrationException("cms: " + what + " xong nhưng không đọc được id", true, true, null);
		}
		return id;
	}

	private static String findId(JsonNode res) {
		for (JsonNode n : List.of(res.path("data"), res, res.path("data").path("document"), res.path("document"))) {
			if (n.hasNonNull("id") && !n.path("id").isContainer()) {
				return n.path("id").asString();
			}
		}
		return null;
	}

}

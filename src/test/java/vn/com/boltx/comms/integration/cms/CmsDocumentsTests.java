package vn.com.boltx.comms.integration.cms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import javax.sql.DataSource;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariDataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import vn.com.boltx.comms.document.DocumentPdfTests;
import vn.com.boltx.comms.document.DocumentService;
import vn.com.boltx.comms.document.PdfTemplates;
import vn.com.boltx.comms.document.TestTemplates;
import vn.com.boltx.comms.file.FileProperties;
import vn.com.boltx.comms.integration.cms.CmsFolders.Level;
import vn.com.boltx.comms.integration.common.IntegrationException;
import vn.com.boltx.comms.outbox.OutboxMessage;
import vn.com.boltx.comms.outbox.OutboxStore;
import vn.com.boltx.comms.outbox.handler.CmsHandler;
import vn.com.boltx.comms.outbox.handler.FileHandler;

/** Against a small in-memory stand-in for CMS (Directus items and files, worker document flows). */
class CmsDocumentsTests {

	static final String ROOT = "root";
	final JsonMapper json = JsonMapper.builder().build();

	record F(String id, String name, String parent, int level) {
	}

	final Map<String, F> folders = new ConcurrentHashMap<>();
	final Map<String, Integer> files = new ConcurrentHashMap<>();
	final Map<String, ObjectNode> documents = new ConcurrentHashMap<>();
	final List<String> calls = Collections.synchronizedList(new ArrayList<>());
	final Map<String, Integer> failNext = new ConcurrentHashMap<>();
	volatile long listDelayMs;

	HttpServer server;
	CmsDocuments cms;
	CmsFolders cmsFolders;

	@BeforeEach
	void start() throws IOException {
		folders.put(ROOT, new F(ROOT, "Hồ sơ phê duyệt", null, 2));
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/", this::serve);
		server.start();
		CmsProperties props = new CmsProperties("http://127.0.0.1:" + server.getAddress().getPort(), "token", ROOT,
				"PUBLIC", Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(5));
		CmsClient client = new CmsClient(props, json);
		CmsLocks locks = new JvmLocks();
		cmsFolders = new CmsFolders(client, locks, props);
		cms = new CmsDocuments(client, cmsFolders, locks, json, props);
	}

	@AfterEach
	void stop() {
		server.stop(0);
	}

	static class JvmLocks implements CmsLocks {

		final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

		@Override
		public <T> T withLock(String key, Supplier<T> work) {
			ReentrantLock lock = locks.computeIfAbsent(key, k -> new ReentrantLock());
			lock.lock();
			try {
				return work.get();
			}
			finally {
				lock.unlock();
			}
		}

	}

	static class MapProgress implements CmsDocuments.Progress {

		final Map<String, String> state = new HashMap<>();

		@Override
		public String get(String key) {
			return state.get(key);
		}

		@Override
		public void save(ObjectNode changes) {
			changes.properties().forEach(e -> {
				if (e.getValue().isNull()) {
					state.remove(e.getKey());
				}
				else {
					state.put(e.getKey(), e.getValue().isString() ? e.getValue().asString() : e.getValue().toString());
				}
			});
		}

	}

	static List<Level> path(String project) {
		return List.of(new Level("LE:1", "BOLTX", "BOLTX – Công ty Bolt X"), new Level("PROJECTS", null, "Dự án"),
				new Level("PRJ:7", "DA07", project));
	}

	CmsDocuments.Request request(String project, String name) {
		return new CmsDocuments.Request(path(project), name, name + ".pdf", null,
				json.createObjectNode().put("document_number", name));
	}

	long count(String call) {
		synchronized (calls) {
			return calls.stream().filter(call::equals).count();
		}
	}

	@Test
	void firstFileBuildsThePathUploadsAndCreatesTheDocument() {
		MapProgress progress = new MapProgress();
		CmsDocuments.Result r = cms.store(request("DA07 – Nhà máy A", "PD2026-000110"), "%PDF-1".getBytes(), progress);

		assertThat(folders.values()).extracting(F::name).contains("BOLTX – Công ty Bolt X", "Dự án", "DA07 – Nhà máy A");
		F project = folders.get(r.folderId());
		assertThat(project.name()).isEqualTo("DA07 – Nhà máy A");
		assertThat(project.level()).isEqualTo(5);
		ObjectNode doc = documents.get(r.documentId());
		assertThat(doc.path("menu_item").asString()).isEqualTo(r.folderId());
		assertThat(doc.path("doc_type").asString()).isEqualTo("PUBLIC");
		assertThat(doc.path("file").asString()).isEqualTo(r.fileId());
		assertThat(doc.path("document_number").asString()).isEqualTo("PD2026-000110");
		assertThat(progress.state).containsEntry(CmsDocuments.DOCUMENT_ID, r.documentId())
				.containsEntry(CmsDocuments.FILE_ID, r.fileId());
		JsonNode savedPath = json.readTree(progress.state.get(CmsDocuments.FOLDER_PATH));
		assertThat(savedPath).hasSize(3);
		assertThat(savedPath.get(0).path("key").asString()).isEqualTo("LE:1");
		assertThat(folders.get(savedPath.get(0).path("id").asString()).name()).isEqualTo("BOLTX – Công ty Bolt X");
		assertThat(savedPath.get(2).path("id").asString()).isEqualTo(r.folderId());
	}

	@Test
	void aSecondFileReusesTheFoldersAndTheSameNameUpdatesTheDocument() {
		CmsDocuments.Result a = cms.store(request("DA07 – Nhà máy A", "PD1"), new byte[] { 1 }, new MapProgress());
		cmsFolders.forget();
		CmsDocuments.Result b = cms.store(request("DA07 – Nhà máy A", "PD1"), new byte[] { 2 }, new MapProgress());

		assertThat(folders).hasSize(4);
		assertThat(b.folderId()).isEqualTo(a.folderId());
		assertThat(b.documentId()).isEqualTo(a.documentId());
		assertThat(documents).hasSize(1);
		assertThat(documents.get(a.documentId()).path("file").asString()).isEqualTo(b.fileId());
	}

	@Test
	void aFileFindsItsFolderByCodeButNeverRenamesIt() {
		CmsDocuments.Result a = cms.store(request("DA07 – Nhà máy A", "PD1"), new byte[] { 1 }, new MapProgress());
		CmsDocuments.Result b = cms.store(request("DA07 – Nhà máy A mở rộng", "PD2"), new byte[] { 1 },
				new MapProgress());

		assertThat(b.folderId()).isEqualTo(a.folderId());
		assertThat(folders.get(a.folderId()).name()).isEqualTo("DA07 – Nhà máy A");
		assertThat(calls).noneMatch(c -> c.startsWith("PATCH"));
	}

	@Test
	void aFileQueuedBeforeARenameDoesNotRenameTheFolderBack() {
		CmsHandler handler = new CmsHandler(cmsFolders, store(new ArrayList<>()), json);
		String row = """
				{"cms": {"folder": [{"key": "LE:1", "code": "BOLTX", "name": "BOLTX – Công ty Bolt X"},
				                    {"key": "PROJECTS", "name": "Dự án"},
				                    {"key": "PRJ:7", "code": "DA07", "name": "DA07 – %s"}]}}""";
		handler.handle(new OutboxMessage(UUID.randomUUID(), "CMS", "ENSURE_FOLDER", "project", UUID.randomUUID(),
				row.formatted("Nhà máy A"), "{}", 1));
		handler.handle(new OutboxMessage(UUID.randomUUID(), "CMS", "ENSURE_FOLDER", "project", UUID.randomUUID(),
				row.formatted("Nhà máy B"), "{}", 1));
		F project = folders.values().stream().filter(f -> f.name().startsWith("DA07")).findFirst().orElseThrow();
		cmsFolders.forget();

		CmsDocuments.Result r = cms.store(request("DA07 – Nhà máy A", "PD1"), new byte[] { 1 }, new MapProgress());

		assertThat(r.folderId()).isEqualTo(project.id());
		assertThat(folders.get(project.id()).name()).isEqualTo("DA07 – Nhà máy B");
	}

	@Test
	void aCodeThatStartsALongerCodeDoesNotTakeItsFolder() {
		cms.store(request("DA07 – Nhà máy A", "PD1"), new byte[] { 1 }, new MapProgress());
		F longer = folders.values().stream().filter(f -> f.name().equals("DA07 – Nhà máy A")).findFirst().orElseThrow();
		folders.put(longer.id(), new F(longer.id(), "DA07-2 – Nhà máy B", longer.parent(), longer.level()));
		cmsFolders.forget();

		CmsDocuments.Result r = cms.store(request("DA07 – Nhà máy A", "PD2"), new byte[] { 1 }, new MapProgress());

		assertThat(r.folderId()).isNotEqualTo(longer.id());
		assertThat(folders.get(longer.id()).name()).isEqualTo("DA07-2 – Nhà máy B");
		assertThat(folders.get(r.folderId()).name()).isEqualTo("DA07 – Nhà máy A");
		assertThat(CmsNames.startsWithCode("DA07 - gõ tay", "DA07")).isTrue();
		assertThat(CmsNames.startsWithCode("DA07", "da07")).isTrue();
		assertThat(CmsNames.startsWithCode("DA07_X", "DA07")).isFalse();
	}

	@Test
	void aRetryAfterTheUploadDoesNotUploadAgain() {
		failNext.put("POST /worker/update-document", 503);
		MapProgress progress = new MapProgress();
		assertThatThrownBy(() -> cms.store(request("DA07 – Nhà máy A", "PD1"), new byte[] { 1 }, progress))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isTrue());
		String kept = progress.state.get(CmsDocuments.FILE_ID);
		assertThat(kept).isNotNull();
		assertThat(files).containsKey(kept);

		failNext.put("POST /worker/update-document", -1);
		assertThatThrownBy(() -> cms.store(request("DA07 – Nhà máy A", "PD1"), new byte[] { 1 }, progress))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.outcomeUnknown()).isTrue());
		assertThat(progress.state).containsEntry(CmsDocuments.FILE_ID, kept);

		CmsDocuments.Result r = cms.store(request("DA07 – Nhà máy A", "PD1"), new byte[] { 1 }, progress);
		assertThat(r.fileId()).isEqualTo(kept);
		assertThat(count("POST /files")).isEqualTo(1);
		assertThat(documents).hasSize(1);
		assertThat(files).containsOnlyKeys(kept);
	}

	@Test
	void aDoneRowCallsNothing() {
		MapProgress progress = new MapProgress();
		cms.store(request("DA07 – Nhà máy A", "PD1"), new byte[] { 1 }, progress);
		calls.clear();
		cms.store(request("DA07 – Nhà máy A", "PD1"), new byte[] { 1 }, progress);
		assertThat(calls).isEmpty();
	}

	@Test
	void aRefusedDocumentDeletesTheUploadedFileAndIsFinal() {
		failNext.put("POST /worker/update-document", 400);
		MapProgress progress = new MapProgress();
		assertThatThrownBy(() -> cms.store(request("DA07 – Nhà máy A", "PD1"), new byte[] { 1 }, progress))
				.isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse())
				.hasMessageContaining("menu_item không hợp lệ");
		assertThat(files).isEmpty();
		assertThat(count("POST /files")).isEqualTo(1);
		assertThat(progress.state).doesNotContainKeys(CmsDocuments.FILE_ID, CmsDocuments.FOLDER_ID,
				CmsDocuments.FOLDER_PATH);
	}

	@Test
	void aRetryKeepsTheFolderOfTheFirstTry() {
		MapProgress progress = new MapProgress();
		failNext.put("POST /worker/update-document", 503);
		assertThatThrownBy(() -> cms.store(request("DA07 – Nhà máy A", "PD1"), new byte[] { 1 }, progress));
		String first = progress.state.get(CmsDocuments.FOLDER_ID);

		CmsDocuments.Request elsewhere = new CmsDocuments.Request(List.of(new Level("X", null, "Khác")), "PD1",
				"PD1.pdf", null, null);
		assertThat(cms.store(elsewhere, new byte[] { 1 }, progress).folderId()).isEqualTo(first);
	}

	@Test
	void theCmsBlockApprovalSendsPlacesTheDocument() throws Exception {
		FileHandler handler = handler(new ArrayList<>());
		JsonNode sample = json.readTree(TestTemplates.text("pdf/to_trinh_ho_so/v1.sample.json"));
		// As approval.request__queue_document writes it (levels without a code have none).
		JsonNode cmsBlock = json.readTree("""
				{"folder": [{"key": "LE:e1f6", "code": "BOLTX", "name": "BOLTX – BoltX"},
				            {"key": "PROJECTS", "name": "Dự án"},
				            {"key": "PRJ:f5d7", "code": "DEMO-27", "name": "DEMO-27 – Dự án thử"},
				            {"key": "CHAIN:a844", "code": "LU2026-000020", "name": "LU2026-000020 – Chuỗi A"},
				            {"key": "NODE:9c1e", "code": "DG.02", "name": "DG.02 – Concept"}],
				 "name": "Tờ trình PD2026-000075 – Chốt Concept", "doc_type": "PUBLIC",
				 "fields": {"document_number": "PD2026-000075", "summary": "V/v Chốt Concept",
				            "issued_date": "2026-12-04", "uploaded_by_department": "Phòng Thiết kế"}}
				""");
		String payload = json.writeValueAsString(json.createObjectNode().put("template", "to_trinh_ho_so")
				.put("version", 1).put("file_name", "PD2026-000075.pdf").<ObjectNode>set("data", sample)
				.set("cms", cmsBlock));

		handler.handle(new OutboxMessage(UUID.randomUUID(), "FILE", "GENERATE_PDF", "request", UUID.randomUUID(),
				payload, "{}", 1));

		F node = folders.values().stream().filter(f -> f.name().equals("DG.02 – Concept")).findFirst().orElseThrow();
		assertThat(node.level()).isEqualTo(7);
		assertThat(folders.get(folders.get(node.parent()).parent()).name()).isEqualTo("DEMO-27 – Dự án thử");
		ObjectNode doc = documents.values().iterator().next();
		assertThat(doc.path("name").asString()).isEqualTo("Tờ trình PD2026-000075 – Chốt Concept");
		assertThat(doc.path("menu_item").asString()).isEqualTo(node.id());
		assertThat(doc.path("issued_date").asString()).isEqualTo("2026-12-04");
		assertThat(doc.path("uploaded_by_department").asString()).isEqualTo("Phòng Thiết kế");
	}

	FileHandler handler(List<String> saved) {
		return new FileHandler(new DocumentService(new PdfTemplates(TestTemplates.files()), DocumentPdfTests.pdf()), json,
				new FileProperties("unused"), store(saved), cms,
				Clock.fixed(Instant.parse("2026-12-04T03:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh")));
	}

	static OutboxStore store(List<String> saved) {
		return new OutboxStore() {

			@Override
			public List<OutboxMessage> claim(java.util.Collection<String> c, int l, long s) {
				return List.of();
			}

			@Override
			public boolean markDone(OutboxMessage m) {
				return true;
			}

			@Override
			public boolean markRetry(OutboxMessage m, long d, String e) {
				return true;
			}

			@Override
			public boolean markFailed(OutboxMessage m, String e) {
				return true;
			}

			@Override
			public boolean saveState(OutboxMessage m, String patch) {
				saved.add(patch);
				return true;
			}

		};
	}

	@Test
	void aRowWithoutTheCmsBlockGoesToTheUnsortedMonthFolderOnce() throws Exception {
		List<String> saved = Collections.synchronizedList(new ArrayList<>());
		FileHandler handler = handler(saved);
		JsonNode sample = json.readTree(TestTemplates.text("pdf/to_trinh_ho_so/v1.sample.json"));
		String payload = json.writeValueAsString(json.createObjectNode().put("template", "to_trinh_ho_so")
				.put("version", 1).put("file_name", "PD2026-000110.pdf").set("data", sample));

		handler.handle(new OutboxMessage(UUID.randomUUID(), "FILE", "GENERATE_PDF", "request", UUID.randomUUID(),
				payload, "{}", 1));

		F month = folders.values().stream().filter(f -> f.name().equals("2026-12")).findFirst().orElseThrow();
		assertThat(folders.get(month.parent()).name()).isEqualTo("Chưa phân loại");
		assertThat(folders.get(month.parent()).parent()).isEqualTo(ROOT);
		ObjectNode doc = documents.values().iterator().next();
		assertThat(doc.path("name").asString()).isEqualTo("PD2026-000110");
		assertThat(doc.path("menu_item").asString()).isEqualTo(month.id());
		assertThat(String.join(" ", saved)).contains(CmsDocuments.DOCUMENT_ID);

		calls.clear();
		handler.handle(new OutboxMessage(UUID.randomUUID(), "FILE", "GENERATE_PDF", "request", UUID.randomUUID(),
				payload, "{\"cms_document_id\":\"" + doc.path("id").asString() + "\"}", 2));
		assertThat(calls).isEmpty();
	}

	@Test
	void aProjectFolderIsMadeThenRenamedAndItsIdSaved() {
		List<String> saved = Collections.synchronizedList(new ArrayList<>());
		CmsHandler handler = new CmsHandler(cmsFolders, store(saved), json);
		String row = """
				{"cms": {"folder": [{"key": "LE:1", "code": "BOLTX", "name": "BOLTX – BoltX"},
				                    {"key": "PROJECTS", "name": "Dự án"},
				                    {"key": "PRJ:9", "code": "SLV-02", "name": "SLV-02 – %s"}]}}""";

		handler.handle(new OutboxMessage(UUID.randomUUID(), "CMS", "ENSURE_FOLDER", "project", UUID.randomUUID(),
				row.formatted("Stellar Park"), "{}", 1));
		F project = folders.values().stream().filter(f -> f.name().startsWith("SLV-02")).findFirst().orElseThrow();
		JsonNode state = json.readTree(saved.getFirst());
		assertThat(state.path(CmsDocuments.FOLDER_ID).asString()).isEqualTo(project.id());
		assertThat(state.path(CmsDocuments.FOLDER_PATH).findValuesAsString("key")).containsExactly("LE:1", "PROJECTS",
				"PRJ:9");
		assertThat(state.path(CmsDocuments.FOLDER_PATH).get(2).path("id").asString()).isEqualTo(project.id());

		handler.handle(new OutboxMessage(UUID.randomUUID(), "CMS", "ENSURE_FOLDER", "project", UUID.randomUUID(),
				row.formatted("Stellar Park 2"), "{}", 1));
		assertThat(folders).hasSize(4);
		assertThat(folders.get(project.id()).name()).isEqualTo("SLV-02 – Stellar Park 2");
		assertThat(saved).hasSize(2).allMatch(s -> s.contains(project.id()));

		assertThatThrownBy(() -> handler.handle(new OutboxMessage(UUID.randomUUID(), "CMS", "OTHER", null, null, "{}",
				"{}", 1))).isInstanceOfSatisfying(IntegrationException.class, ex -> assertThat(ex.retryable()).isFalse());
	}

	@Test
	void aChainFolderRenamesOnlyItselfNotTheProjectAbove() {
		List<String> saved = Collections.synchronizedList(new ArrayList<>());
		CmsHandler handler = new CmsHandler(cmsFolders, store(saved), json);
		String project = """
				{"cms": {"folder": [{"key": "LE:1", "code": "BOLTX", "name": "BOLTX – BoltX"},
				                    {"key": "PROJECTS", "name": "Dự án"},
				                    {"key": "PRJ:9", "code": "SLV-02", "name": "SLV-02 – %s"}]}}""";
		String chain = """
				{"cms": {"folder": [{"key": "LE:1", "code": "BOLTX", "name": "BOLTX – BoltX"},
				                    {"key": "PROJECTS", "name": "Dự án"},
				                    {"key": "PRJ:9", "code": "SLV-02", "name": "SLV-02 – %s"},
				                    {"key": "CHAIN:4", "code": "LU2026-000004", "name": "LU2026-000004 – %s"}]}}""";
		handler.handle(new OutboxMessage(UUID.randomUUID(), "CMS", "ENSURE_FOLDER", "project", UUID.randomUUID(),
				project.formatted("Stellar Park 2"), "{}", 1));
		cmsFolders.forget();

		handler.handle(new OutboxMessage(UUID.randomUUID(), "CMS", "ENSURE_FOLDER", "chain", UUID.randomUUID(),
				chain.formatted("Stellar Park", "Chuỗi A"), "{}", 1));
		handler.handle(new OutboxMessage(UUID.randomUUID(), "CMS", "ENSURE_FOLDER", "chain", UUID.randomUUID(),
				chain.formatted("Stellar Park", "Chuỗi B"), "{}", 1));

		assertThat(folders.values()).extracting(F::name).contains("SLV-02 – Stellar Park 2", "LU2026-000004 – Chuỗi B")
				.doesNotContain("SLV-02 – Stellar Park", "LU2026-000004 – Chuỗi A");
		assertThat(folders).hasSize(5);
		JsonNode last = json.readTree(saved.getLast());
		F chainFolder = folders.values().stream().filter(f -> f.name().startsWith("LU2026")).findFirst().orElseThrow();
		assertThat(last.path(CmsDocuments.FOLDER_ID).asString()).isEqualTo(chainFolder.id());
		assertThat(last.path(CmsDocuments.FOLDER_PATH).findValuesAsString("key")).containsExactly("LE:1", "PROJECTS",
				"PRJ:9", "CHAIN:4");
	}

	@Test
	void manyFilesAtOnceForTheSameNewFolderMakeItOnce() throws Exception {
		listDelayMs = 30;
		int n = 8;
		CountDownLatch go = new CountDownLatch(1);
		List<Future<CmsDocuments.Result>> results = new ArrayList<>();
		try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int i = 0; i < n; i++) {
				String name = "PD" + i;
				results.add(pool.submit(() -> {
					go.await();
					return cms.store(request("DA07 – Nhà máy A", name), new byte[] { 1 }, new MapProgress());
				}));
			}
			go.countDown();
		}
		assertThat(results.stream().map(f -> {
			try {
				return f.get().folderId();
			}
			catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		}).distinct()).hasSize(1);
		assertThat(folders).hasSize(4);
		assertThat(documents).hasSize(n);
	}

	/**
	 * Real advisory locks on a pool of two connections, with progress written through the same pool the way the outbox
	 * row is: many files at once must neither wait on the pool nor make a folder twice. Needs a Postgres
	 * (COMMS_TEST_DB_URL, default the local one); skipped without it.
	 */
	@Test
	void advisoryLocksOnATinyPoolNeitherStallNorDuplicate() throws Exception {
		HikariDataSource ds = new HikariDataSource();
		ds.setJdbcUrl(System.getenv().getOrDefault("COMMS_TEST_DB_URL", "jdbc:postgresql://127.0.0.1:5432/phantich"));
		ds.setUsername(System.getenv().getOrDefault("COMMS_TEST_DB_USERNAME", "postgres"));
		ds.setPassword(System.getenv().getOrDefault("COMMS_TEST_DB_PASSWORD", "postgres"));
		ds.setMaximumPoolSize(2);
		ds.setConnectionTimeout(3000);
		ds.setInitializationFailTimeout(-1);
		try (var probe = ds.getConnection()) {
		}
		catch (Exception ex) {
			ds.close();
			Assumptions.abort("no Postgres for the lock test: " + ex.getMessage());
		}
		try (ds) {
			CmsProperties props = new CmsProperties("http://127.0.0.1:" + server.getAddress().getPort(), "token", ROOT,
					"PUBLIC", Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(10));
			CmsClient client = new CmsClient(props, json);
			PgCmsLocks locks = new PgCmsLocks(ds, props);
			CmsDocuments real = new CmsDocuments(client, new CmsFolders(client, locks, props), locks, json, props);
			listDelayMs = 30;
			int n = 12;
			CountDownLatch go = new CountDownLatch(1);
			List<Future<CmsDocuments.Result>> results = new ArrayList<>();
			long started = System.nanoTime();
			try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
				for (int i = 0; i < n; i++) {
					String name = "PD" + i;
					results.add(pool.submit(() -> {
						go.await();
						return real.store(request("DA07 – Nhà máy A", name), new byte[] { 1 }, new DbProgress(ds));
					}));
				}
				go.countDown();
			}
			for (Future<CmsDocuments.Result> f : results) {
				f.get();
			}
			assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(10));
			assertThat(folders).hasSize(4);
			assertThat(documents).hasSize(n);
		}
	}

	static class DbProgress extends MapProgress {

		final DataSource ds;

		DbProgress(DataSource ds) {
			this.ds = ds;
		}

		@Override
		public void save(ObjectNode changes) {
			try (var c = ds.getConnection(); var st = c.createStatement()) {
				st.execute("select 1");
			}
			catch (java.sql.SQLException ex) {
				throw new IllegalStateException(ex);
			}
			super.save(changes);
		}

	}

	// ---- stand-in CMS ----

	void serve(HttpExchange ex) throws IOException {
		String method = ex.getRequestMethod();
		String path = ex.getRequestURI().getPath();
		String call = method + " " + path;
		calls.add(call);
		byte[] in = ex.getRequestBody().readAllBytes();
		Map<String, String> q = query(ex.getRequestURI().getQuery());
		Integer fail = failNext.remove(method + " " + path.replaceAll("/[0-9a-f-]{36}$", ""));
		if (fail != null && fail > 0) {
			reply(ex, fail, fail == 400 ? "{\"errors\":[{\"message\":\"menu_item không hợp lệ\"}]}" : "{}");
			return;
		}
		ObjectNode out = json.createObjectNode();
		if (method.equals("GET") && path.startsWith("/items/menu_items/")) {
			F f = folders.get(path.substring("/items/menu_items/".length()));
			out.set("data", node(f));
		}
		else if (method.equals("GET") && path.equals("/items/menu_items")) {
			sleep(listDelayMs);
			ArrayNode data = out.putArray("data");
			folders.values().stream().filter(f -> q.get("filter[parent][_eq]").equals(f.parent()))
					.forEach(f -> data.add(node(f)));
		}
		else if (method.equals("POST") && path.equals("/items/menu_items")) {
			JsonNode b = json.readTree(in);
			F f = new F(UUID.randomUUID().toString(), b.path("name").asString(), b.path("parent").asString(),
					b.path("level").asInt());
			folders.put(f.id(), f);
			out.set("data", node(f));
		}
		else if (method.equals("PATCH") && path.startsWith("/items/menu_items/")) {
			String id = path.substring("/items/menu_items/".length());
			F f = folders.get(id);
			f = new F(id, json.readTree(in).path("name").asString(), f.parent(), f.level());
			folders.put(id, f);
			out.set("data", node(f));
		}
		else if (method.equals("POST") && path.equals("/files")) {
			String id = UUID.randomUUID().toString();
			files.put(id, in.length);
			out.putObject("data").put("id", id);
		}
		else if (method.equals("DELETE") && path.startsWith("/files/")) {
			files.remove(path.substring("/files/".length()));
			reply(ex, 204, "");
			return;
		}
		else if (method.equals("POST") && path.equals("/worker/update-document")) {
			ObjectNode b = (ObjectNode) json.readTree(in);
			String id = b.hasNonNull("id") ? b.path("id").asString() : UUID.randomUUID().toString();
			ObjectNode doc = documents.computeIfAbsent(id, k -> json.createObjectNode());
			doc.setAll(b);
			doc.put("id", id);
			if (fail != null) {
				reply(ex, 200, "{\"ok\":true}");
				return;
			}
			out.put("ok", true).put("id", id);
		}
		else if (method.equals("GET") && path.equals("/worker/documents")) {
			ArrayNode data = out.putArray("data");
			documents.values().stream().filter(d -> d.path("menu_item").asString().equals(q.get("main_menu"))
					&& d.path("name").asString().contains(q.get("name"))).forEach(data::add);
		}
		else {
			reply(ex, 404, "{}");
			return;
		}
		reply(ex, 200, json.writeValueAsString(out));
	}

	ObjectNode node(F f) {
		return json.createObjectNode().put("id", f.id()).put("name", f.name()).put("level", f.level());
	}

	static Map<String, String> query(String raw) {
		Map<String, String> q = new LinkedHashMap<>();
		if (raw != null) {
			for (String part : raw.split("&")) {
				int i = part.indexOf('=');
				q.put(i < 0 ? part : part.substring(0, i), i < 0 ? "" : part.substring(i + 1));
			}
		}
		return q;
	}

	static void sleep(long ms) {
		try {
			Thread.sleep(ms);
		}
		catch (InterruptedException ignored) {
		}
	}

	static void reply(HttpExchange ex, int status, String body) throws IOException {
		byte[] out = body.getBytes(StandardCharsets.UTF_8);
		ex.getResponseHeaders().add("Content-Type", "application/json");
		ex.sendResponseHeaders(status, status == 204 ? -1 : out.length);
		if (status != 204) {
			ex.getResponseBody().write(out);
		}
		ex.close();
	}

}

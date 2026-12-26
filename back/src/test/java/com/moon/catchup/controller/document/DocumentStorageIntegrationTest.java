package com.moon.catchup.controller.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.document.DocumentEditVo;
import com.moon.catchup.domain.document.DocumentImageVo;
import com.moon.catchup.repository.document.DocumentAssetRepository;
import com.moon.catchup.service.document.DocumentImageCleanup;
import com.moon.catchup.service.document.DocumentService;
import com.moon.catchup.storage.source.S3AttachmentSettings;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 HTTP 인증과 PostgreSQL을 사용하고 외부 이미지 저장소만 대체한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"catchup.documents.enabled=true", "catchup.test.legacy=false"})
public class DocumentStorageIntegrationTest {
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private DocumentService documentService;
    @Autowired private DocumentAssetRepository documentAssetRepository;
    @Autowired private S3AttachmentSettings settings;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private TransactionTemplate transactionTemplate;
    @MockitoBean private SourceAttachmentStorage sourceAttachmentStorage;
    @LocalServerPort private int port;
    private final HttpClient client = HttpClient.newHttpClient();
    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
    private final String email = UUID.randomUUID() + "@example.org";
    private String cookie;
    private UUID ownerId;
    private byte[] png;
    private volatile int failAt = -1;
    private volatile boolean failDelete;
    private final CountDownLatch uploadStarted = new CountDownLatch(1);
    private volatile CountDownLatch allowUpload = new CountDownLatch(0);

    @BeforeEach
    public void prepare() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", output);
        this.png = output.toByteArray();
        doAnswer(call -> {
            InputStream stream = call.getArgument(3);
            this.objects.put(call.getArgument(0), stream.readAllBytes());
            this.uploadStarted.countDown();
            if (!this.allowUpload.await(15, TimeUnit.SECONDS)) throw new IOException("Upload gate timed out");
            if (this.objects.size() == this.failAt) throw new IOException("Interrupted upload");
            return null;
        }).when(this.sourceAttachmentStorage).put(anyString(), anyString(), anyLong(), any());
        when(this.sourceAttachmentStorage.read(anyString(), isNull())).thenAnswer(call ->
                new ByteArrayInputStream(this.objects.get((String) call.getArgument(0))));
        doAnswer(call -> {
            if (this.failDelete) throw new IllegalStateException("Simulated delete failure");
            return this.objects.remove((String) call.getArgument(0));
        }).when(this.sourceAttachmentStorage).delete(anyString());
        Map<String, Object> credentials = Map.of("email", this.email, "password", UUID.randomUUID().toString());
        this.json("POST", "/api/auth/signup", credentials, 201);
        HttpResponse<byte[]> login = this.send("POST", "/api/auth/login", "application/json",
                JsonMapper.shared().writeValueAsBytes(credentials), 200);
        this.cookie = login.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
        this.ownerId = UUID.fromString(JsonMapper.shared().readTree(login.body()).at("/response/user_id").asString());
    }

    @AfterEach
    public void cleanup() {
        this.jdbcTemplate.update("DELETE FROM documents WHERE owner_id = ?", this.ownerId);
        this.jdbcTemplate.update("DELETE FROM sources WHERE owner_id = ?", this.ownerId);
        this.jdbcTemplate.update("DELETE FROM templates_v2 WHERE owner_id = ?", this.ownerId);
        this.jdbcTemplate.update("DELETE FROM catchup_users WHERE email = ?", this.email);
    }

    private Long createReference(boolean template) {
        String insert = template ? """
                INSERT INTO templates_v2(owner_id, title, document_type, content)
                VALUES (?, '기본', 'RESUME', '{"schemaVersion":1,"pages":[]}') RETURNING template_id
                """ : "INSERT INTO sources(owner_id,source_type,name,details) VALUES (?, 'OTHER_TEXT', '자료', '{}') RETURNING source_id";
        return this.jdbcTemplate.queryForObject(insert, Long.class, this.ownerId);
    }

    private int deleteReference(boolean template, Long id) {
        return this.jdbcTemplate.update(template ? "DELETE FROM templates_v2 WHERE template_id = ?"
                : "DELETE FROM sources WHERE source_id = ?", id);
    }

    private Map<String, Object> referenceEdit(boolean template, Long id, boolean create, String... images) {
        Map<String, Object> edit = new HashMap<>(this.edit(images));
        if (create) {
            edit.remove("revision");
            edit.put("documentType", "RESUME");
        }
        if (template) edit.put("templateId", id);
        else edit.put("sourceIds", List.of(id));
        return edit;
    }

    /** 별도 DB 세션에서 참조 삭제가 커밋될 때까지 저장을 대기시키고 전체 취소를 확인한다. */
    @ParameterizedTest
    @CsvSource({"true,UPDATE", "false,UPDATE", "true,CREATE", "false,CREATE", "true,COPY", "false,COPY"})
    public void cancelsSaveWhenReferenceIsDeleted(boolean template, String operation) throws Exception {
        Long referenceId = this.createReference(template);
        JsonNode created = this.json("POST", "/api/documents", Map.of("title", "원본", "documentType", "RESUME"), 201);
        String path = "/api/documents/" + created.path("documentId").asLong();
        boolean create = "CREATE".equals(operation);
        String target = create ? "/api/documents" : "COPY".equals(operation) ? path + "/copies" : path;
        String method = "UPDATE".equals(operation) ? "PUT" : "POST";
        Map<String, Object> edit = this.referenceEdit(template, referenceId, create);
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<HttpResponse<byte[]>> result = this.transactionTemplate.execute(status -> {
                this.deleteReference(template, referenceId);
                Future<HttpResponse<byte[]>> pending = executor.submit(() -> this.send(method, target, "application/json",
                        JsonMapper.shared().writeValueAsBytes(edit), 404));
                Integer deletingSession = this.jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
                await().atMost(Duration.ofSeconds(8)).until(() -> Boolean.TRUE.equals(this.jdbcTemplate.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                        Boolean.class, deletingSession)));
                return pending;
            });
            assertThat(JsonMapper.shared().readTree(result.get(10, TimeUnit.SECONDS).body()).path("error").asString())
                    .isEqualTo(template ? "TEMPLATE_NOT_FOUND" : "SOURCE_NOT_FOUND");
        }
        JsonNode loaded = this.json("GET", path, null, 200);
        assertThat(loaded.path("title").asString()).isEqualTo("원본");
        assertThat(loaded.path("revision").asLong()).isZero();
        assertThat(loaded.path("content")).isEqualTo(created.path("content"));
        assertThat(loaded.path("sourceIds").size()).isZero();
        assertThat(loaded.path("templateId").isNull()).isTrue();
        assertThat(this.json("GET", "/api/documents", null, 200).path("totalElements").asLong()).isOne();
    }

    /** 등록과 복사가 참조를 먼저 잠그면 삭제는 저장 확정 뒤에 연결만 해제한다. */
    @ParameterizedTest
    @CsvSource({"true,true", "false,true", "true,false", "false,false"})
    public void deletesReferenceAfterSaveCommits(boolean template, boolean create) throws Exception {
        Long referenceId = this.createReference(template);
        String target = "/api/documents";
        if (!create) {
            JsonNode original = this.json("POST", target, Map.of("title", "원본", "documentType", "RESUME"), 201);
            target += "/" + original.path("documentId").asLong() + "/copies";
        }
        String path = target;
        String local = UUID.randomUUID().toString();
        Map<String, Object> edit = this.referenceEdit(template, referenceId, create, local);
        this.allowUpload = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<JsonNode> saving = executor.submit(() -> this.multipart(path, edit, local, 201));
            CompletableFuture<Integer> deletingSession = new CompletableFuture<>();
            Future<Integer> deleting;
            try {
                assertThat(this.uploadStarted.await(8, TimeUnit.SECONDS)).isTrue();
                deleting = executor.submit(() -> this.transactionTemplate.execute(status -> {
                    deletingSession.complete(this.jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    return this.deleteReference(template, referenceId);
                }));
                Integer pid = deletingSession.get(5, TimeUnit.SECONDS);
                await().atMost(Duration.ofSeconds(5)).until(() -> Boolean.TRUE.equals(this.jdbcTemplate.queryForObject(
                        "SELECT cardinality(pg_blocking_pids(?)) > 0", Boolean.class, pid)));
            } finally {
                this.allowUpload.countDown();
            }
            JsonNode saved = saving.get(10, TimeUnit.SECONDS);
            assertThat(deleting.get(10, TimeUnit.SECONDS)).isOne();
            assertThat(template ? saved.path("templateId").asLong() : saved.at("/sourceIds/0").asLong())
                    .isEqualTo(referenceId);
            JsonNode loaded = this.json("GET", "/api/documents/" + saved.path("documentId").asLong(), null, 200);
            assertThat(loaded.path("templateId").isNull()).isTrue();
            assertThat(loaded.path("sourceIds").size()).isZero();
            assertThat(loaded.path("content")).isEqualTo(saved.path("content"));
            assertThat(this.objects).hasSize(1);
        }
    }

    /** 삭제 대상이 첨부와 예약에 동시에 연결된 경우 마지막 참조가 사라져야 정리한다. */
    @Test
    public void protectsAttachmentAndMultilineUploadReservationUntilBothAreReleased() throws Exception {
        JsonNode created = this.json("POST", "/api/documents", Map.of("title", "원본", "documentType", "RESUME"), 201);
        Long id = created.path("documentId").asLong();
        String path = "/api/documents/" + id;
        String asset = this.multipart(path + "/assets", null, "file", 201).path("assetId").asString();
        String key = "document-images/" + id + "/" + asset;
        Long sourceId = this.createReference(false);
        UUID attachmentId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        DocumentImageCleanup cleanup = new DocumentImageCleanup(this.sourceAttachmentStorage,
                this.documentAssetRepository, this.settings, this.transactionManager);
        try {
            this.jdbcTemplate.update("""
                    INSERT INTO attachments(attachment_id, source_id, original_name, content_type, size_bytes, object_key)
                    VALUES (?, ?, 'image.png', 'image/png', ?, ?)
                    """, attachmentId, sourceId, this.png.length, key);
            this.json("DELETE", path + "?revision=0", null, 200);
            assertThat(this.objects.get(key)).isEqualTo(this.png);
            this.jdbcTemplate.update("INSERT INTO upload_attempts(request_id, object_keys, owner_id) VALUES (?, ?, ?)",
                    requestId, UUID.randomUUID() + "\n" + key + "\n" + UUID.randomUUID(), this.ownerId);
            this.jdbcTemplate.update("DELETE FROM attachments WHERE attachment_id = ?", attachmentId);
            cleanup.reconcile();
            assertThat(this.objects.get(key)).isEqualTo(this.png);
            assertThat(this.documentAssetRepository.findCleanupKeys(this.settings.getBucket(), this.settings.getPrefix()))
                    .contains(key);
            this.jdbcTemplate.update("UPDATE upload_attempts SET object_keys = ? WHERE request_id = ?", key + "-suffix", requestId);
            cleanup.reconcile();
            assertThat(this.objects).isEmpty();
            assertThat(this.documentAssetRepository.findCleanupKeys(this.settings.getBucket(), this.settings.getPrefix()))
                    .doesNotContain(key);
        } finally {
            this.jdbcTemplate.update("DELETE FROM attachments WHERE attachment_id = ?", attachmentId);
            this.jdbcTemplate.update("DELETE FROM upload_attempts WHERE request_id = ?", requestId);
            this.jdbcTemplate.update("DELETE FROM document_image_cleanup WHERE object_key = ?", key);
        }
    }

    /** 실패한 PUT의 보상 삭제도 실패하면 새 정리기 인스턴스가 원본을 보존하고 사본만 제거한다. */
    @Test
    public void reconcilesOrphanWithNewCleanerAndProtectsActiveUpload() throws Exception {
        JsonNode created = this.json("POST", "/api/documents", Map.of("title", "원본", "documentType", "RESUME"), 201);
        Long id = created.path("documentId").asLong();
        String path = "/api/documents/" + id;
        String asset = this.multipart(path + "/assets", null, "file", 201).path("assetId").asString();
        String original = "document-images/" + id + "/" + asset;
        this.failAt = 2;
        this.failDelete = true;
        this.json("POST", path + "/copies", this.edit(asset), 503);
        assertThat(this.objects).hasSize(2);
        this.failDelete = false;
        this.failAt = -1;
        assertThat(this.documentAssetRepository.findCleanupKeys(this.settings.getBucket(), this.settings.getPrefix()))
                .hasSize(1);
        DocumentImageCleanup restarted = new DocumentImageCleanup(this.sourceAttachmentStorage,
                this.documentAssetRepository, this.settings, this.transactionManager);
        restarted.reconcile();
        assertThat(this.documentAssetRepository.findCleanupKeys(this.settings.getBucket(), this.settings.getPrefix()))
                .isEmpty();
        assertThat(this.objects).containsOnlyKeys(original);
        assertThat(this.objects.get(original)).isEqualTo(this.png);
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            CurrentUser.runAs(this.ownerId, () -> this.transactionTemplate.executeWithoutResult(status -> {
                this.documentService.createAsset(id, DocumentImageVo.of("new.png", "image/png", this.png));
                try {
                    executor.submit(restarted::reconcile).get(5, TimeUnit.SECONDS);
                } catch (Exception exception) {
                    throw new AssertionError(exception);
                }
                assertThat(this.objects).hasSize(2);
            }));
        }
        restarted.reconcile();
        assertThat(this.objects).hasSize(2);
    }

    /** 기본 검증 스키마에 들어온 다른 스키마의 예약과 다른 S3 경로, 미확인 키 및 공유 원본을 보호한다. */
    @Test
    public void ignoresForeignReservationsUnknownObjectsAndSharedOriginals() throws Exception {
        String other = "document-images/10/" + UUID.randomUUID();
        String unknown = "document-images/10/" + UUID.randomUUID();
        String shared = UUID.randomUUID().toString();
        String otherPrefix = "document-images/11/" + UUID.randomUUID();
        String otherBucket = "document-images/12/" + UUID.randomUUID();
        JsonNode created = this.json("POST", "/api/documents", Map.of("title", "보존", "documentType", "RESUME"), 201);
        Long id = created.path("documentId").asLong();
        String asset = this.multipart("/api/documents/" + id + "/assets", null, "file", 201).path("assetId").asString();
        String active = "document-images/" + id + "/" + asset;
        for (String key : List.of(other, unknown, shared, otherPrefix, otherBucket)) this.objects.put(key, this.png);
        String bucket = this.settings.getBucket();
        String prefix = this.settings.getPrefix();
        try {
            this.transactionTemplate.executeWithoutResult(status -> {
                this.jdbcTemplate.update("""
                        INSERT INTO document_image_cleanup (object_key, schema_name, bucket, key_prefix)
                        VALUES (?, 'source_type_schema', ?, ?)
                        """, other, bucket, prefix);
                this.documentAssetRepository.enqueueCleanup(active, bucket, prefix);
                this.documentAssetRepository.enqueueCleanup(otherPrefix, bucket, prefix + "other/");
                this.documentAssetRepository.enqueueCleanup(otherBucket, bucket + "-other", prefix);
            });
            DocumentImageCleanup restarted = new DocumentImageCleanup(this.sourceAttachmentStorage,
                    this.documentAssetRepository, this.settings, this.transactionManager);
            restarted.reconcile();
            restarted.retry(other);
            restarted.retry(unknown);
            restarted.retry(shared);
            assertThat(this.objects).containsOnlyKeys(active, other, unknown, shared, otherPrefix, otherBucket);
            assertThat(this.jdbcTemplate.queryForObject(
                    "SELECT schema_name FROM document_image_cleanup WHERE object_key = ?", String.class, other))
                    .isEqualTo("source_type_schema");
        } finally {
            this.jdbcTemplate.update("DELETE FROM document_image_cleanup WHERE object_key IN (?, ?, ?, ?)",
                    active, otherPrefix, otherBucket, other);
        }
    }

    @Test
    public void copiesUnsavedImagesAndProtectsOriginalOnPartialFailure() throws Exception {
        JsonNode created = this.json("POST", "/api/documents", Map.of("title", "원본", "documentType", "RESUME"), 201);
        String path = "/api/documents/" + created.path("documentId").asLong();
        assertThat(created.at("/content/pages").size()).isZero();
        String first = this.multipart(path + "/assets", null, "file", 201).path("assetId").asString();
        String second = this.multipart(path + "/assets", null, "file", 201).path("assetId").asString();
        Map<String, Object> edit = this.edit(first, second);
        this.failAt = 4;
        this.json("POST", path + "/copies", edit, 503);
        assertThat(this.objects).hasSize(2);
        assertThat(this.json("GET", "/api/documents", null, 200).path("totalElements").asInt()).isOne();
        this.failAt = -1;
        JsonNode copy = this.json("POST", path + "/copies", edit, 201);
        String copyPath = "/api/documents/" + copy.path("documentId").asLong();
        String copiedId = copy.at("/content/pages/0/blocks/0/assetId").asString();
        assertThat(copiedId).isNotEqualTo(first);
        this.json("GET", copyPath + "/assets/" + first, null, 404);
        this.json("DELETE", copyPath + "/assets/" + copiedId, null, 400);
        assertThat(this.json("GET", path, null, 200).at("/content/pages").size()).isZero();
        this.json("DELETE", path + "?revision=0", null, 200);
        assertThat(this.objects).hasSize(2);
        assertThat(this.send("GET", copyPath + "/assets/" + copiedId, "application/json", new byte[0], 200).body())
                .isEqualTo(this.png);
        assertThat(this.json("GET", copyPath, null, 200).path("content")).isEqualTo(copy.path("content"));
    }

    @Test
    public void replacesLocalImageIdsAndRejectsStaleEdits() throws Exception {
        String local = UUID.randomUUID().toString();
        Map<String, Object> request = Map.of("title", "등록", "documentType", "RESUME",
                "content", this.edit(local).get("content"));
        JsonNode created = this.multipart("/api/documents", request, local, 201);
        assertThat(created.at("/content/pages/0/blocks/0/assetId").asString()).isNotEqualTo(local);
        String path = "/api/documents/" + created.path("documentId").asLong();
        Long sourceId = this.jdbcTemplate.queryForObject(
                "INSERT INTO sources(owner_id,source_type,name,details) VALUES (?, 'OTHER_TEXT', '자료', '{}') RETURNING source_id",
                Long.class, this.ownerId);
        Map<String, Object> edit = Map.of("title", "등록", "revision", 0, "sourceIds", List.of(sourceId),
                "content", created.path("content"));
        assertThat(this.json("PUT", path, edit, 200).path("revision").asLong()).isOne();
        this.json("PUT", path, edit, 409);
        this.json("POST", path + "/copies", edit, 409);
        this.json("DELETE", path + "?revision=0", null, 409);
        assertThat(this.json("GET", path, null, 200).at("/sourceIds/0").asLong()).isEqualTo(sourceId);
    }

    @Test
    public void protectsOwnershipAndCompensatesDatabaseFailure() throws Exception {
        JsonNode created = this.json("POST", "/api/documents", Map.of("title", "원본", "documentType", "RESUME"), 201);
        Long id = created.path("documentId").asLong();
        CurrentUser.runAs(UUID.randomUUID(), () -> {
            assertThatThrownBy(() -> this.documentService.get(id)).isInstanceOfSatisfying(ApiException.class,
                    error -> assertThat(error.getCode()).isEqualTo(ErrorCode.DOCUMENT_NOT_FOUND));
            assertThatThrownBy(() -> this.documentService.delete(id, 0L)).isInstanceOf(ApiException.class);
        });
        CurrentUser.runAs(this.ownerId, () -> assertThatThrownBy(() ->
                this.transactionTemplate.executeWithoutResult(transaction -> {
                    this.documentService.createAsset(id, DocumentImageVo.of("test.png", "image/png", this.png));
                    assertThat(this.objects).hasSize(1);
                    this.jdbcTemplate.update("INSERT INTO catchup_users(user_id) VALUES (?)", this.ownerId);
                })).isInstanceOf(DataIntegrityViolationException.class));
        assertThat(this.objects).isEmpty();
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM document_assets WHERE document_id = ?",
                Integer.class, id)).isZero();
    }

    @Test
    public void verifiesTemplateTypeAndKeepsIndependentContentAfterDeletion() throws Exception {
        Long templateId = this.jdbcTemplate.queryForObject("""
                INSERT INTO templates_v2(owner_id, title, document_type, content)
                VALUES (?, '기본', 'RESUME', '{"schemaVersion":1,"pages":[
                    {"pageId":"12345678-1234-1234-1234-123456789abc","blocks":[]}]}'::jsonb) RETURNING template_id
                """, Long.class, this.ownerId);
        this.json("POST", "/api/documents", Map.of("title", "실패", "documentType", "PORTFOLIO",
                "templateId", templateId), 400);
        Map<String, Object> request = Map.of("title", "사본", "documentType", "RESUME", "templateId", templateId);
        JsonNode created = this.json("POST", "/api/documents", request, 201);
        JsonNode another = this.json("POST", "/api/documents", request, 201);
        assertThat(created.at("/content/pages/0/pageId").asString())
                .isNotEqualTo("12345678-1234-1234-1234-123456789abc")
                .isNotEqualTo(another.at("/content/pages/0/pageId").asString());
        this.jdbcTemplate.update("DELETE FROM templates_v2 WHERE template_id = ?", templateId);
        JsonNode loaded = this.json("GET", "/api/documents/" + created.path("documentId").asLong(), null, 200);
        assertThat(loaded.path("templateId").isNull()).isTrue();
        assertThat(loaded.path("content")).isEqualTo(created.path("content"));
    }

    @Test
    public void checksGuideCountAndPreservesSharedSources() throws Exception {
        String insert = "INSERT INTO sources(owner_id,source_type,name,details) VALUES (?, ?, '자료', '{}') RETURNING source_id";
        Long first = this.jdbcTemplate.queryForObject(insert, Long.class, this.ownerId, "GUIDE");
        Long second = this.jdbcTemplate.queryForObject(insert, Long.class, this.ownerId, "GUIDE");
        Long reference = this.jdbcTemplate.queryForObject(insert, Long.class, this.ownerId, "REFERENCE");
        this.json("POST", "/api/documents", Map.of("title", "실패", "documentType", "RESUME",
                "sourceIds", List.of(first, second)), 400);
        JsonNode created = this.json("POST", "/api/documents", Map.of("title", "등록", "documentType", "RESUME",
                "sourceIds", List.of(reference, first)), 201);
        String path = "/api/documents/" + created.path("documentId").asLong();
        this.json("PUT", path, Map.of("title", "등록", "revision", 0, "sourceIds", List.of(first, reference),
                "content", created.path("content")), 200);
        assertThat(this.json("GET", path, null, 200).at("/sourceIds/0").asLong()).isEqualTo(first);
        this.json("DELETE", path + "?revision=1", null, 200);
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM sources WHERE owner_id = ?",
                Integer.class, this.ownerId)).isEqualTo(3);
    }

    @Test
    public void acceptsOnlyOneConcurrentUpdateWithSameRevision() throws Exception {
        JsonNode created = this.json("POST", "/api/documents", Map.of("title", "원본", "documentType", "RESUME"), 201);
        Long id = created.path("documentId").asLong();
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<String> first = executor.submit(() -> this.saveTitle(id, "첫 번째"));
            Future<String> second = executor.submit(() -> this.saveTitle(id, "두 번째"));
            String savedTitle = this.jsonAfterUpdates(id, first, second);
            assertThat(savedTitle).isIn("첫 번째", "두 번째");
        }
    }

    private String jsonAfterUpdates(Long id, Future<String> first, Future<String> second) throws Exception {
        List<String> results = List.of(first.get(), second.get());
        JsonNode document = this.json("GET", "/api/documents/" + id, null, 200);
        assertThat(document.path("revision").asLong()).isOne();
        String savedTitle = document.path("title").asString();
        assertThat(results).containsExactlyInAnyOrder(savedTitle, ErrorCode.DOCUMENT_REVISION_CONFLICT.name());
        return savedTitle;
    }

    private String saveTitle(Long id, String title) {
        try {
            DocumentEditVo edit = DocumentEditVo.of(title, null, Map.of("schemaVersion", 1, "pages", List.of()), List.of());
            CurrentUser.runAs(this.ownerId, () -> this.documentService.update(id, 0L, edit, Map.of()));
            return title;
        } catch (ApiException exception) {
            return exception.getCode().name();
        }
    }

    private Map<String, Object> edit(String... ids) {
        List<Map<String, Object>> blocks = List.of(ids).stream().map(id -> Map.<String, Object>of(
                "blockId", UUID.randomUUID().toString(), "type", "IMAGE", "assetId", id,
                "x", 0, "y", 0, "width", 10, "height", 10)).toList();
        return Map.of("title", "사본", "revision", 0, "sourceIds", List.of(), "content", Map.of("schemaVersion", 1,
                "pages", List.of(Map.of("pageId", UUID.randomUUID().toString(), "blocks", blocks))));
    }

    private JsonNode multipart(String path, Object request, String part, int status) throws Exception {
        String boundary = UUID.randomUUID().toString();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (request != null) {
            output.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"document\"; filename=\"blob\""
                    + "\r\nContent-Type: application/json\r\n\r\n" + JsonMapper.shared().writeValueAsString(request)
                    + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        output.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + part
                + "\"; filename=\"image.png\"\r\nContent-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        output.write(this.png);
        output.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return JsonMapper.shared().readTree(this.send("POST", path, "multipart/form-data; boundary=" + boundary,
                output.toByteArray(), status).body()).path("response");
    }

    private JsonNode json(String method, String path, Object request, int status) throws Exception {
        byte[] bytes = request == null ? new byte[0] : JsonMapper.shared().writeValueAsBytes(request);
        return JsonMapper.shared().readTree(this.send(method, path, "application/json", bytes, status).body())
                .path("response");
    }

    private HttpResponse<byte[]> send(String method, String path, String type, byte[] body, int status) throws Exception {
        String origin = "http://127.0.0.1:" + this.port;
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(origin + path))
                .header("Content-Type", type).header("Origin", origin).header("X-Catchup-Request", "1")
                .method(method, HttpRequest.BodyPublishers.ofByteArray(body));
        if (this.cookie != null) request.header("Cookie", this.cookie);
        HttpResponse<byte[]> response = this.client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(status);
        return response;
    }
}

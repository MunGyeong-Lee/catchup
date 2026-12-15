package com.moon.catchup.controller.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import com.moon.catchup.common.storage.s3.S3ObjectStorage;
import com.moon.catchup.service.guid.GuidImageStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 HTTP, PostgreSQL과 메모리 S3 대역으로 표와 사본의 수명을 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"catchup.attachments.bucket=guide-test", "catchup.attachments.prefix=attachments/"})
public class GuidGridIntegrationTest {
    private static final String PAGE = """
            {"orientation":"PORTRAIT","blocks":[
              {"id":1,"type":"TABLE","title":null,"placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}},
              {"id":2,"type":"IMAGE_PLACEHOLDER","title":null,"placement":{"row":2,"column":1,"columnSpan":12,"rowSpan":1}}]}
            """;
    private final HttpClient client = HttpClient.newHttpClient();
    private final Map<String, byte[]> files = new ConcurrentHashMap<>();
    private final UUID attachmentId = UUID.randomUUID();
    private final CountDownLatch readStarted = new CountDownLatch(1);
    private final CountDownLatch releaseRead = new CountDownLatch(1);
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private GuidImageStorage guidImageStorage;
    @MockitoBean private S3ObjectStorage s3ObjectStorage;
    private long guidId;
    private long sourceId;
    private volatile boolean pauseRead;
    private volatile boolean failRead;
    private volatile boolean failDelete;
    private volatile boolean failPut;

    @BeforeEach
    public void createGuide() throws Exception {
        this.guidId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type,title,status,content) VALUES ('RESUME','검증','DRAFT',CAST(? AS jsonb))
                RETURNING guid_id
                """, Long.class, """
                {"templateStructure":{"pages":[%s,%s]},"pages":[
                  {"pageNumber":1,"blocks":[{"blockId":1},{"blockId":2}]},
                  {"pageNumber":2,"blocks":[{"blockId":1},{"blockId":2}]}]}
                """.formatted(PAGE, PAGE));
        this.sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources (source_type,name,details) VALUES ('OTHER_TEXT','사본','{"content":"원본"}')
                RETURNING source_id
                """, Long.class);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(7, 5, BufferedImage.TYPE_INT_RGB), "jpeg", output);
        this.files.put("attachments/" + this.attachmentId, output.toByteArray());
        this.jdbcTemplate.update("""
                INSERT INTO attachments (attachment_id,source_id,original_name,content_type,size_bytes,object_key)
                VALUES (?,?,'원본.jpg','image/jpeg',?,?)
                """, this.attachmentId, this.sourceId, output.size(), this.attachmentId.toString());
        when(this.s3ObjectStorage.read(eq("guide-test"), anyString(), isNull())).thenAnswer(call -> {
            String key = call.getArgument(1);
            if (key.contains("guid-images/") && this.pauseRead) {
                this.readStarted.countDown();
                assertThat(this.releaseRead.await(10, TimeUnit.SECONDS)).isTrue();
            }
            if (this.failRead) {
                return new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new IOException("Read failed");
                    }
                };
            }
            byte[] bytes = this.files.get(key);
            if (bytes == null) {
                throw new IllegalStateException("Missing object");
            }
            return new ByteArrayInputStream(bytes);
        });
        doAnswer(call -> {
            InputStream stream = call.getArgument(4);
            this.files.put(call.getArgument(1), stream.readAllBytes());
            if (this.failPut) {
                throw new IllegalStateException("Upload failed");
            }
            return null;
        }).when(this.s3ObjectStorage).put(eq("guide-test"), anyString(), eq("image/png"), anyLong(), any());
        doAnswer(call -> {
            if (this.failDelete) {
                throw new IllegalStateException("Delete failed");
            }
            this.files.remove((String) call.getArgument(1));
            return null;
        }).when(this.s3ObjectStorage).delete(eq("guide-test"), anyString());
        when(this.s3ObjectStorage.listKeys(eq("guide-test"), anyString()))
                .thenAnswer(call -> this.files.keySet().stream());
    }

    @AfterEach
    public void removeData() {
        this.releaseRead.countDown();
        this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id=?", this.guidId);
        this.jdbcTemplate.update("DELETE FROM attachments WHERE source_id=?", this.sourceId);
        this.jdbcTemplate.update("DELETE FROM sources WHERE source_id=?", this.sourceId);
        this.jdbcTemplate.update("DELETE FROM upload_attempts WHERE object_keys LIKE ?", "guid-images/" + this.guidId + "/%");
    }

    @Test
    public void restoresTablesAndRejectsInvalidTargetsAndStaleWrites() throws Exception {
        String initial = this.version();
        String first = this.target(1, 1, initial) + ",\"header\":[\"가\",\"나\"],\"rows\":[[\"  \",\"\"],[\"2\",\"1\"]]}";
        JsonNode saved = this.json("PUT", "/tables", first, 200);
        assertThat(saved.path("updated_at").asString()).isEqualTo(this.version());
        this.json("PUT", "/tables", first, 409);
        String unchanged = this.version();
        this.json("PUT", "/tables", first.replace(initial, unchanged), 200);
        assertThat(this.version()).isEqualTo(unchanged);
        this.json("PUT", "/tables", this.target(2, 1, this.version()) + ",\"rows\":[[\"둘\"]]}", 200);
        JsonNode tables = this.detail().path("tables");
        assertThat(tables.size()).isEqualTo(2);
        assertThat(tables.at("/0/header/1").asString()).isEqualTo("나");
        assertThat(tables.at("/0/rows").toString()).isEqualTo("[[\"  \",\"\"],[\"2\",\"1\"]]");
        assertThat(tables.at("/1/page_number").asInt()).isEqualTo(2);
        assertThat(tables.at("/1/header").isEmpty()).isTrue();
        this.json("PUT", "/tables", this.target(1, 2, this.version()) + ",\"rows\":[[\"x\"]]}", 400);
        this.json("PUT", "/tables", this.target(1, 1, this.version()) + ",\"header\":null,\"rows\":[[\"x\"]]}", 400);
        this.json("PUT", "/bodies", "{\"page_number\":1,\"block_id\":1,\"content\":\"x\"}", 400);
        this.json("DELETE", "/tables", this.target(1, 1, this.version()) + "}", 200);
        assertThat(this.detail().at("/tables/0/rows/0/0").asString()).isEqualTo("둘");
    }

    @Test
    public void keepsPngAfterSourceRemovalAndReportsMissingAndUnreadableCopies() throws Exception {
        assertThat(this.detail().path("images").isEmpty()).isTrue();
        String path = this.saveImage(2);
        JsonNode image = this.detail().at("/images/0");
        assertThat(image.path("page_number").asInt()).isEqualTo(2);
        assertThat(image.path("block_id").asInt()).isEqualTo(2);
        assertThat(image.path("alt").asString()).isEqualTo("설명");
        assertThat(image.path("width").asInt()).isEqualTo(7);
        assertThat(image.path("height").asInt()).isEqualTo(5);
        this.files.put("attachments/" + this.attachmentId, new byte[]{1});
        byte[] png = this.readPng(path);
        assertThat(ImageIO.read(new ByteArrayInputStream(png)).getWidth()).isEqualTo(7);
        HttpResponse<byte[]> deleted = this.client.send(HttpRequest.newBuilder(this.uri("/api/sources/" + this.sourceId))
                .DELETE().build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(deleted.statusCode()).isEqualTo(200);
        this.files.remove("attachments/" + this.attachmentId);
        assertThat(this.readPng(path)).isEqualTo(png);
        this.failRead = true;
        this.json("GET", path, "", 500);
        this.failRead = false;
        this.files.clear();
        this.json("GET", path, "", 500);
        this.json("GET", "/images/" + UUID.randomUUID(), "", 404);
    }

    /** 입력과 픽셀 한도를 지킨 JPEG도 PNG가 20 MiB를 넘으면 저장 흔적을 남기지 않는다. */
    @Test
    public void rejectsOversizedReencodedPngWithoutLeavingReferencesOrReservations() throws Exception {
        int maxBytes = 20 * 1024 * 1024;
        byte[] jpeg = this.createNoisyJpeg();
        assertThat(jpeg.length).isBetween(1, maxBytes);
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(jpeg));
        assertThat((long) decoded.getWidth() * decoded.getHeight()).isLessThanOrEqualTo(16_000_000L);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        assertThat(ImageIO.write(decoded, "png", png)).isTrue();
        assertThat(png.size()).isGreaterThan(maxBytes);

        String originalKey = "attachments/" + this.attachmentId;
        this.files.put(originalKey, jpeg);
        this.jdbcTemplate.update("UPDATE attachments SET size_bytes=? WHERE attachment_id=?", jpeg.length, this.attachmentId);
        String version = this.version();
        HttpResponse<String> response = this.client.send(this.request("PUT", "/images", this.imageRequest(1, version)),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(this.jsonMapper.readTree(response.body()).path("error").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(this.version()).isEqualTo(version);
        assertThat(this.detail().path("images").isEmpty()).isTrue();
        assertThat(this.jdbcTemplate.queryForObject("""
                SELECT count(*) FROM upload_attempts WHERE object_keys LIKE ?
                """, Integer.class, "guid-images/" + this.guidId + "/%")).isZero();
        assertThat(this.files).containsOnlyKeys(originalKey);
        assertThat(this.files.get(originalKey)).isEqualTo(jpeg);
    }

    /**
     * 고정된 난수로 무손실 압축률이 낮은 RGB 이미지를 만든 뒤 손실 압축한다.
     *
     * @return 실제 JPEG 첨부 바이트
     * @throws IOException JPEG 인코딩에 실패한 경우
     */
    private byte[] createNoisyJpeg() throws IOException {
        BufferedImage image = new BufferedImage(3200, 3000, BufferedImage.TYPE_3BYTE_BGR);
        DataBufferByte pixels = (DataBufferByte) image.getRaster().getDataBuffer();
        new Random(21L).nextBytes(pixels.getData());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertThat(ImageIO.write(image, "jpeg", output)).isTrue();
        return output.toByteArray();
    }

    @Test
    public void rollsBackFailedUploadAndReconcilesOnlyUnreferencedCopies() throws Exception {
        String original = this.saveImage(1);
        String version = this.version();
        this.failPut = true;
        this.json("PUT", "/images", this.imageRequest(1, version), 500);
        this.failPut = false;
        assertThat(this.version()).isEqualTo(version);
        assertThat(this.files).hasSize(2);
        this.failDelete = true;
        String replacement = this.saveImage(1);
        this.json("GET", original, "", 404);
        this.guidImageStorage.reconcile();
        assertThat(this.files).hasSize(3);
        this.failDelete = false;
        this.guidImageStorage.reconcile();
        assertThat(this.files).hasSize(2);
        this.readPng(replacement);
        this.json("DELETE", "/images", this.target(1, 2, this.version()) + "}", 200);
        assertThat(this.detail().path("images").isEmpty()).isTrue();
        this.guidImageStorage.reconcile();
        assertThat(this.files).containsOnlyKeys("attachments/" + this.attachmentId);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void waitsForReaderBeforeDeletingOrReplacing(boolean deleteGuide) throws Exception {
        String path = this.saveImage(1);
        HttpRequest write = deleteGuide ? this.request("DELETE", "", "")
                : this.request("PUT", "/images", this.imageRequest(1, this.version()));
        this.pauseRead = true;
        CompletableFuture<HttpResponse<byte[]>> reader = this.client.sendAsync(this.request("GET", path, ""),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(this.readStarted.await(5, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<HttpResponse<byte[]>> writer = this.client.sendAsync(write,
                HttpResponse.BodyHandlers.ofByteArray());
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline && !this.hasBlockedWriter()) {
                Thread.sleep(20);
            }
            assertThat(this.hasBlockedWriter()).isTrue();
            assertThat(writer).isNotDone();
        } finally {
            this.releaseRead.countDown();
        }
        assertThat(reader.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(writer.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        this.json("GET", path, "", 404);
        this.guidImageStorage.reconcile();
        if (deleteGuide) {
            assertThat(this.files).containsOnlyKeys("attachments/" + this.attachmentId);
        } else {
            assertThat(this.files).hasSize(2);
            this.readPng("/images/" + this.detail().at("/images/0/image_id").asString());
        }
    }

    @Test
    public void preservesIndependentPngCopiesAndRejectsInvalidImages() throws Exception {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 3, BufferedImage.TYPE_INT_ARGB), "png", png);
        this.jdbcTemplate.update("UPDATE attachments SET content_type='image/png',size_bytes=? WHERE attachment_id=?",
                png.size(), this.attachmentId);
        this.files.put("attachments/" + this.attachmentId, png.toByteArray());
        String first = this.saveImage(1);
        this.json("PUT", "/images", this.imageRequest(2, this.version()), 200);
        String second = "/images/" + this.detail().at("/images/1/image_id").asString();
        assertThat(first).isNotEqualTo(second);
        assertThat(this.readPng(first)).isEqualTo(this.readPng(second));
        String version = this.version();
        this.json("PUT", "/images", this.imageRequest(1, version).replace("설명", " "), 400);
        this.json("PUT", "/images", this.imageRequest(1, version).replace("설명", "가".repeat(501)), 400);
        this.json("PUT", "/images", this.imageRequest(1, version)
                .replace(this.attachmentId.toString(), UUID.randomUUID().toString()), 404);
        byte[] oversized = png.toByteArray();
        ByteBuffer dimensions = ByteBuffer.wrap(oversized);
        dimensions.putInt(16, 4001).putInt(20, 4000);
        CRC32 checksum = new CRC32();
        checksum.update(oversized, 12, 17);
        dimensions.putInt(29, (int) checksum.getValue());
        this.files.put("attachments/" + this.attachmentId, oversized);
        this.json("PUT", "/images", this.imageRequest(1, version), 400);
        this.files.put("attachments/" + this.attachmentId, new byte[png.size()]);
        this.json("PUT", "/images", this.imageRequest(1, version), 400);
        this.jdbcTemplate.update("UPDATE attachments SET size_bytes=20971521 WHERE attachment_id=?", this.attachmentId);
        this.json("PUT", "/images", this.imageRequest(1, version), 400);
        assertThat(this.version()).isEqualTo(version);
        assertThat(this.readPng(first)).isEqualTo(this.readPng(second));
    }

    @Test
    public void exposesGridOpenApiContracts() throws Exception {
        HttpResponse<String> response = this.client.send(HttpRequest.newBuilder(this.uri("/v3/api-docs")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        JsonNode api = this.jsonMapper.readTree(response.body());
        JsonNode paths = api.path("paths");
        for (String resource : new String[]{"tables", "images"}) {
            JsonNode operations = paths.path("/api/documents/{documentId}/" + resource);
            assertThat(operations.propertyNames()).contains("put", "delete");
            assertThat(operations.at("/put/responses").propertyNames()).contains("200", "400", "404", "409");
        }
        JsonNode read = paths.path("/api/documents/{documentId}/images/{imageId}").path("get");
        assertThat(read.at("/responses/200/content").has("image/png")).isTrue();
        assertThat(read.at("/responses/500/content").has("application/json")).isTrue();
        assertThat(api.at("/components/schemas/GridGuidDetailsResponse/properties").propertyNames())
                .contains("tables", "images");
    }

    private boolean hasBlockedWriter() {
        return Boolean.TRUE.equals(this.jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT FROM pg_stat_activity WHERE datname=current_database()
                    AND query ILIKE '%from guids%' AND cardinality(pg_blocking_pids(pid)) > 0)
                """, Boolean.class));
    }

    private String imageRequest(int page, String version) {
        return this.target(page, 2, version) + ",\"attachment_id\":\"" + this.attachmentId + "\",\"alt\":\"설명\"}";
    }

    private String saveImage(int page) throws Exception {
        this.json("PUT", "/images", this.imageRequest(page, this.version()), 200);
        return "/images/" + this.detail().at("/images/0/image_id").asString();
    }

    private byte[] readPng(String path) throws Exception {
        HttpResponse<byte[]> response = this.client.send(this.request("GET", path, ""), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).contains("image/png");
        return response.body();
    }

    private String target(int page, int block, String version) {
        return "{\"page_number\":" + page + ",\"block_id\":" + block + ",\"expected_updated_at\":\"" + version + "\"";
    }

    private String version() throws Exception {
        return this.detail().path("updated_at").asString();
    }

    private JsonNode detail() throws Exception {
        return this.json("GET", "", "", 200);
    }

    private JsonNode json(String method, String path, String body, int expected) throws Exception {
        HttpResponse<String> response = this.client.send(this.request(method, path, body), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(expected);
        return this.jsonMapper.readTree(response.body()).path("response");
    }

    private HttpRequest request(String method, String path, String body) {
        return HttpRequest.newBuilder(this.uri("/api/documents/" + this.guidId + path)).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body)).build();
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + this.port + path);
    }
}

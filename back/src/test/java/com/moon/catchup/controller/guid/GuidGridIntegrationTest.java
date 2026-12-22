package com.moon.catchup.controller.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;
import java.util.zip.ZipInputStream;

import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.storage.s3.S3ObjectStorage;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TableVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import com.moon.catchup.service.export.DocumentExportInputReader;
import com.moon.catchup.service.guid.GuidImageStorage;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.ContentDisposition;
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
              {"id":3,"type":"TEXT","title":"제외","placement":{"row":3,"column":1,"columnSpan":12,"rowSpan":1}},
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
    @Autowired private DocumentExportInputReader documentExportInputReader;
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
                  {"pageNumber":1,"blocks":[{"blockId":3},{"blockId":1},{"blockId":2}]},
                  {"pageNumber":2,"blocks":[{"blockId":3},{"blockId":1},{"blockId":2}]}]}
                """.formatted(PAGE, PAGE.replace("PORTRAIT", "LANDSCAPE")));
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

    /** 가이드 디자인과 본문을 같은 버전으로 저장하고 잘못된 변경은 모두 되돌린다. */
    @Test
    public void savesPageDesignAndBodyAtomically() throws Exception {
        String version = this.version();
        String design = """
                {"orientation":"LANDSCAPE","margins":{"left":15,"right":15,"top":15,"bottom":15},
                 "blocks":{"1":{"x":1,"y":10,"width":80,"height":20,"zIndex":1},
                           "2":{"x":2,"y":20,"width":80,"height":20,"zIndex":2},
                           "3":{"x":210,"y":15,"width":45,"height":20,"zIndex":3,"mode":"AI"}}}
                """;
        String request = """
                {"expected_updated_at":"%s","designs":{"1":%s},
                 "bodies":[{"page_number":1,"block_id":3,"content":"직접 작성"}]}
                """.formatted(version, design);
        this.json("PATCH", "/design", request.replace("\"x\":210", "\"x\":310"), 400);
        this.json("PATCH", "/design", request.replace("block_id", "paragraph_id"), 400);
        this.json("PATCH", "/design", request.replace("\"block_id\":3", "\"block_id\":2"), 400);
        assertThat(this.version()).isEqualTo(version);
        JsonNode result = this.json("PATCH", "/design", request, 200);
        JsonNode detail = this.detail();
        assertThat(detail.path("updated_at")).isEqualTo(result.path("updated_at"));
        assertThat(detail.at("/template_structure/pages/0/orientation").asString()).isEqualTo("LANDSCAPE");
        assertThat(detail.at("/template_structure/pages/0/design/blocks/3/x").asInt()).isEqualTo(210);
        assertThat(detail.at("/template_structure/pages/1/design").isMissingNode()).isTrue();
        assertThat(detail.at("/bodies/0/content").asString()).isEqualTo("직접 작성");
        this.json("PATCH", "/design", request, 409);
        assertThat(this.detail()).isEqualTo(detail);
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
        long originalVersion = this.json("GET", "/versions", "", 200).at("/items/0/version_id").asLong();
        String replacement = this.saveImage(1);
        this.guidImageStorage.reconcile();
        assertThat(this.files).hasSize(3);
        this.readPng(original);
        this.readPng(replacement);
        this.json("DELETE", "/images", this.target(1, 2, this.version()) + "}", 200);
        assertThat(this.detail().path("images").isEmpty()).isTrue();
        this.guidImageStorage.reconcile();
        assertThat(this.files).hasSize(3);
        String restore = "/versions/" + originalVersion + "/restore";
        String request = "{\"expected_updated_at\":\"" + this.version() + "\"}";
        this.failRead = true;
        this.json("POST", restore, request, 500);
        this.failRead = false;
        assertThat(this.detail().path("images").isEmpty()).isTrue();
        assertThat(this.json("GET", "/versions", "", 200).path("totalElements").asInt()).isEqualTo(4);
        this.json("POST", restore, request, 200);
        assertThat("/images/" + this.detail().at("/images/0/image_id").asString()).isEqualTo(original);
        this.failDelete = true;
        this.json("DELETE", "", "", 200);
        this.failDelete = false;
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
        this.assertWriterWaitsForRead(writer);
        assertThat(reader.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertThat(writer.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        this.guidImageStorage.reconcile();
        if (deleteGuide) {
            this.json("GET", path, "", 404);
            assertThat(this.files).containsOnlyKeys("attachments/" + this.attachmentId);
        } else {
            this.readPng(path);
            assertThat(this.files).hasSize(3);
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
        JsonNode export = paths.path("/api/documents/{documentId}/export").path("post");
        assertThat(export.path("responses").propertyNames()).contains("200", "400", "404", "422", "500", "503", "504");
        assertThat(export.at("/responses/422/headers").has("X-Document-Overflow")).isTrue();
        JsonNode download = paths.path("/api/documents/{documentId}/download").path("get");
        assertThat(download.at("/responses").propertyNames()).contains("200", "400", "404", "500", "503", "504");
        assertThat(download.at("/responses/200/content").propertyNames()).containsExactlyInAnyOrder("application/pdf",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "image/jpeg", "application/zip");
        assertThat(download.at("/responses/200/headers").has("Content-Disposition")).isTrue();
        assertThat(download.at("/parameters/0/schema/format").asString()).isEqualTo("int64");
        assertThat(download.at("/parameters/1/required").asBoolean()).isTrue();
        assertThat(download.at("/parameters/1/schema/enum").toString()).isEqualTo("[\"PDF\",\"DOCX\",\"JPG\"]");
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

    /** 한 저장 버전을 세 형식으로 읽고, 다시 요청하면 수정된 본문을 사용한다. */
    @Test
    public void downloadsCurrentGuideWithTableAndImage() throws Exception {
        this.saveImage(1);
        this.json("PUT", "/tables", this.target(1, 1, this.version())
                + ",\"header\":[\"항목\"],\"rows\":[[\"성공\"]]}", 200);
        this.json("PUT", "/bodies", """
                {"page_number":1,"block_id":3,"content":"저장 본문"}
                """, 200);
        byte[] pdf = this.download("PDF", "application/pdf", ".pdf");
        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertThat(document.getNumberOfPages()).isEqualTo(2);
            assertThat(new PDFTextStripper().getText(document)).contains("저장 본문", "항목", "성공").doesNotContain("설명");
            assertThat(document.getPage(0).getResources().getXObjectNames()).isNotEmpty();
        }
        this.json("PUT", "/bodies", """
                {"page_number":1,"block_id":3,"content":"수정 본문"}
                """, 200);
        byte[] docx = this.download("DOCX", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", ".docx");
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(docx))) {
            assertThat(document.getParagraphs().getFirst().getText()).contains("수정 본문");
            assertThat(document.getTables().getFirst().getText()).contains("항목", "성공");
            assertThat(document.getAllPictures()).hasSize(1);
        }
        byte[] zip = this.download("JPG", "application/zip", ".zip");
        try (ZipInputStream pages = new ZipInputStream(new ByteArrayInputStream(zip))) {
            assertThat(pages.getNextEntry().getName()).isEqualTo("page-0001.jpg");
            assertThat(ImageIO.read(pages).getWidth()).isEqualTo(1240);
            assertThat(pages.getNextEntry().getName()).isEqualTo("page-0002.jpg");
            assertThat(ImageIO.read(pages).getWidth()).isEqualTo(1753);
            assertThat(pages.getNextEntry()).isNull();
        }
        this.failRead = true;
        this.assertDownloadError(this.guidId + "/download?format=JPG", 500, "INTERNAL_ERROR");
    }

    /** 단일 출력 페이지는 압축하지 않은 JPEG로 전송한다. */
    @Test
    public void downloadsSinglePageAsJpeg() throws Exception {
        this.jdbcTemplate.update("""
                UPDATE guids SET content=content #- '{templateStructure,pages,1}' #- '{pages,1}' WHERE guid_id=?
                """, this.guidId);
        byte[] jpg = this.download("JPG", "image/jpeg", ".jpg");
        assertThat(ImageIO.read(new ByteArrayInputStream(jpg)).getWidth()).isEqualTo(1240);
    }

    /** 잘못된 요청은 가이드 조회 전에 공통 입력 오류로 거절한다. */
    @Test
    public void rejectsInvalidDownloadBeforeLookup() throws Exception {
        for (String query : List.of("", "?format=", "?format=pdf", "?format=PDF%20", "?format=PNG")) {
            this.assertDownloadError("9223372036854775807/download" + query, 400, "INVALID_REQUEST");
        }
        this.assertDownloadError("invalid/download?format=PDF", 400, "INVALID_REQUEST");
        this.assertDownloadError("0/download?format=PDF", 400, "INVALID_REQUEST");
        this.assertDownloadError("9223372036854775807/download?format=PDF", 404, "GUID_NOT_FOUND");
    }

    /** 선택한 가로 페이지의 임시 본문은 미리보기와 PDF에서 같고 저장 시각과 원문은 바뀌지 않는다. */
    @Test
    public void previewsWithoutPersistingAndKeepsBlankPages() throws Exception {
        JsonNode original = this.detail();
        String request = """
                {"format":"PDF","preview":true,"pages":[2],"filename":"최종본",
                 "bodies":[{"page_number":2,"block_id":3,"content":"미저장 본문"}]}
                """;
        for (String body : List.of(request, request.replace("true", "false"))) {
            HttpResponse<byte[]> result = this.export(body, 200);
            assertThat(ContentDisposition.parse(result.headers().firstValue("Content-Disposition").orElseThrow())
                    .getFilename()).isEqualTo("최종본.pdf");
            try (PDDocument document = Loader.loadPDF(result.body())) {
                assertThat(document.getNumberOfPages()).isOne();
                assertThat(document.getPage(0).getMediaBox().getWidth()).isGreaterThan(800);
                assertThat(new PDFTextStripper().getText(document).trim()).isEqualTo("미저장 본문");
            }
        }
        assertThat(this.detail()).isEqualTo(original);
        byte[] blank = this.export("""
                {"format":"JPG","dpi":300,"pages":[1]}
                """, 200).body();
        assertThat(ImageIO.read(new ByteArrayInputStream(blank)).getWidth()).isEqualTo(2480);
    }

    /** 초과 안내에는 페이지를 선택하기 전의 위치를 사용하고 잘린 파일은 다운로드할 수 없다. */
    @Test
    public void blocksAllDownloadsUntilTextFitsAgain() throws Exception {
        String content = "너비를 넘는 긴 내용 ".repeat(75);
        this.json("PUT", "/bodies", """
                {"page_number":2,"block_id":3,"content":"%s"}
                """.formatted(content), 200);
        JsonNode original = this.detail();
        HttpResponse<byte[]> preview = this.export("""
                {"format":"PDF","preview":true,"pages":[2]}
                """, 200);
        String overflow = preview.headers().firstValue("X-Document-Overflow").orElseThrow();
        JsonNode item = this.jsonMapper.readTree(overflow).get(0);
        assertThat(item.path("page").asInt()).isEqualTo(2);
        assertThat(item.path("block").asInt()).isEqualTo(3);
        assertThat(item.path("excess").asDouble()).isPositive();
        for (String format : List.of("PDF", "JPG", "DOCX")) {
            this.assertDownloadError(this.guidId + "/download?format=" + format, 422, "DOCUMENT_EXPORT_OVERFLOW");
            HttpResponse<byte[]> failure = this.export("{\"format\":\"" + format + "\"}", 422);
            assertThat(failure.headers().firstValue("X-Document-Overflow")).contains(overflow);
            assertThat(failure.headers().firstValue("Content-Disposition")).isEmpty();
        }
        this.export("{\"format\":\"PDF\",\"pages\":[1]}", 200);
        assertThat(this.detail()).isEqualTo(original);
        this.json("PUT", "/bodies", """
                {"page_number":2,"block_id":3,"content":"짧은 본문"}
                """, 200);
        this.download("PDF", "application/pdf", ".pdf");
    }

    /** 표가 블록을 넘을 때 저장은 허용하고 원문을 보존한다. */
    @Test
    public void reportsOverflowingTableWithoutChangingCells() throws Exception {
        this.json("PUT", "/tables", this.target(1, 1, this.version())
                + ",\"header\":[\"항목\"],\"rows\":[[\"첫째\"],[\"둘째\"],[\"셋째\"],[\"넷째\"]]}", 200);
        JsonNode original = this.detail();
        HttpResponse<byte[]> failure = this.export("{\"format\":\"DOCX\"}", 422);
        JsonNode item = this.jsonMapper.readTree(failure.headers().firstValue("X-Document-Overflow").orElseThrow()).get(0);
        assertThat(item.path("block").asInt()).isOne();
        assertThat(this.detail()).isEqualTo(original);
    }

    /** 원본에 없는 페이지, 중복 대상, 잘못된 출력 옵션과 다른 문서 유형의 본문 키를 거절한다. */
    @Test
    public void rejectsInvalidExportOptions() throws Exception {
        for (String fields : List.of("\"pages\":[0]", "\"pages\":[3]", "\"pages\":[2,2]", "\"pages\":[]",
                "\"dpi\":72", "\"filename\":\" \"", "\"bodies\":[null]",
                "\"bodies\":[{\"page_number\":1,\"block_id\":2,\"content\":\"본문\"}]",
                "\"bodies\":[{\"page_number\":1,\"paragraph_id\":3,\"content\":\"본문\"}]",
                "\"bodies\":[{\"page_number\":1,\"block_id\":3,\"content\":\"a\"},"
                        + "{\"page_number\":1,\"block_id\":3,\"content\":\"b\"}]")) {
            this.export("{\"format\":\"PDF\"," + fields + "}", 400);
        }
        this.export("{\"format\":\"DOCX\",\"preview\":true}", 400);
    }

    /**
     * 미리보기 및 다운로드 API에 요청하고 바이너리 응답을 그대로 반환한다.
     * @param body 출력 요청 JSON
     * @param expected 예상 HTTP 상태
     * @return 서버 응답
     * @throws Exception HTTP 요청 실패 시
     */
    private HttpResponse<byte[]> export(String body, int expected) throws Exception {
        HttpResponse<byte[]> result = this.client.send(this.request("POST", "/export", body),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(result.statusCode()).as(body).isEqualTo(expected);
        return result;
    }

    private byte[] download(String format, String contentType, String extension) throws Exception {
        HttpResponse<byte[]> response = this.client.send(this.request("GET", "/download?format=" + format, ""),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).contains(contentType);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(response.headers().firstValueAsLong("Content-Length")).hasValue(response.body().length);
        ContentDisposition disposition = ContentDisposition.parse(response.headers().firstValue("Content-Disposition").orElseThrow());
        assertThat(disposition.isAttachment()).isTrue();
        assertThat(disposition.getFilename()).isEqualTo("검증" + extension);
        return response.body();
    }

    private void assertDownloadError(String path, int status, String code) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(this.uri("/api/documents/" + path)).GET().build();
        HttpResponse<String> response = this.client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Disposition")).isEmpty();
        assertThat(this.jsonMapper.readTree(response.body()).path("error").asString()).isEqualTo(code);
    }

    /** 실제 저장 API의 본문, 표, PNG를 복사본 순서로 묶고 소스 파일과 독립적으로 읽는다. */
    @Test
    public void readsStoredExportInputInTemplateOrder() throws Exception {
        this.json("PUT", "/bodies", """
                {"page_number":2,"block_id":3,"content":""}
                """, 200);
        String path = this.saveImage(1);
        byte[] png = this.readPng(path);
        this.files.remove("attachments/" + this.attachmentId);
        this.json("PUT", "/tables", this.target(1, 1, this.version())
                + ",\"header\":[\"가\",\"나\"],\"rows\":[[\"  \",\"\"],[\"2\",\"1\"]]}", 200);
        this.json("PUT", "/bodies", """
                {"page_number":1,"block_id":3,"content":"  한글\\n본문 "}
                """, 200);

        DocumentExportInputVo input = this.documentExportInputReader.getInput(this.guidId);

        assertThat(input.getTitle()).isEqualTo("검증");
        assertThat(input.getPages()).hasSize(2);
        assertThat(input.getPages().getFirst().getOrientation()).isEqualTo(TemplatePageOrientation.PORTRAIT);
        assertThat(input.getPages().getLast().getOrientation()).isEqualTo(TemplatePageOrientation.LANDSCAPE);
        List<ElementVo> elementList = input.getPages().getFirst().getElements();
        assertThat(elementList).extracting(element -> element.getPlacement().getRow()).containsExactly(3, 1, 2);
        assertThat(((TextVo) elementList.getFirst()).getText()).isEqualTo("  한글\n본문 ");
        TableVo table = (TableVo) elementList.get(1);
        assertThat(table.getHeader()).containsExactly("가", "나");
        assertThat(table.getRows()).containsExactly(List.of("  ", ""), List.of("2", "1"));
        ImageVo image = (ImageVo) elementList.getLast();
        assertThat(image.getBytes()).isEqualTo(png);
        assertThat(image.getWidth()).isEqualTo(7);
        assertThat(image.getHeight()).isEqualTo(5);
        assertThat(image.getAlt()).isEqualTo("설명");
        assertThat(input.getPages().getLast().getElements()).singleElement()
                .satisfies(element -> assertThat(((TextVo) element).getText()).isEmpty());
    }

    /** 미등록 자리만 생략하고 등록한 PNG 읽기 실패와 문서 삭제를 구분한다. */
    @Test
    public void distinguishesEmptyPagesFromMissingOrUnreadableCopiesAndDeletedGuide() throws Exception {
        assertThat(this.documentExportInputReader.getInput(this.guidId).getPages()).hasSize(2)
                .allSatisfy(page -> assertThat(page.getElements()).isEmpty());
        this.saveImage(1);
        this.failRead = true;
        this.assertExportFailure(ErrorCode.INTERNAL_ERROR);
        this.failRead = false;
        this.files.clear();
        this.assertExportFailure(ErrorCode.INTERNAL_ERROR);
        this.json("DELETE", "", "", 200);
        this.assertExportFailure(ErrorCode.GUID_NOT_FOUND);
    }

    /**
     * 출력 입력을 읽는 동안 편집·교체·삭제가 DB에서 대기하고 이후 재조회가 최신 버전을 읽는지 확인한다.
     *
     * @param operation 읽기 중 요청할 변경
     * @throws Exception HTTP 요청이나 동시 작업이 실패한 경우
     */
    @ParameterizedTest
    @ValueSource(strings = {"edit", "replace", "remove", "delete"})
    public void protectsExportSnapshotUntilPngReadCompletes(String operation) throws Exception {
        String original = """
                {"page_number":1,"block_id":3,"content":"이전"}
                """;
        this.json("PUT", "/bodies", original, 200);
        String path = this.saveImage(1);
        byte[] png = this.readPng(path);
        HttpRequest write = switch (operation) {
            case "edit" -> this.request("PUT", "/bodies", original.replace("이전", "수정"));
            case "replace" -> this.request("PUT", "/images", this.imageRequest(1, this.version()).replace("설명", "교체"));
            case "remove" -> this.request("DELETE", "/images", this.target(1, 2, this.version()) + "}");
            default -> this.request("DELETE", "", "");
        };
        this.pauseRead = true;
        CompletableFuture<DocumentExportInputVo> reader = CompletableFuture.supplyAsync(
                () -> this.documentExportInputReader.getInput(this.guidId));
        assertThat(this.readStarted.await(5, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<HttpResponse<byte[]>> writer = this.client.sendAsync(write, HttpResponse.BodyHandlers.ofByteArray());
        this.assertWriterWaitsForRead(writer);
        DocumentExportInputVo snapshot = reader.get(5, TimeUnit.SECONDS);
        assertThat(writer.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        this.guidImageStorage.reconcile();
        List<ElementVo> previousList = snapshot.getPages().getFirst().getElements();
        assertThat(((TextVo) previousList.getFirst()).getText()).isEqualTo("이전");
        assertThat(((ImageVo) previousList.getLast()).getBytes()).isEqualTo(png);
        assertThat(((ImageVo) previousList.getLast()).getAlt()).isEqualTo("설명");
        if ("delete".equals(operation)) {
            this.assertExportFailure(ErrorCode.GUID_NOT_FOUND);
            return;
        }
        List<ElementVo> currentList = this.documentExportInputReader.getInput(this.guidId)
                .getPages().getFirst().getElements();
        switch (operation) {
            case "edit" -> assertThat(((TextVo) currentList.getFirst()).getText()).isEqualTo("수정");
            case "replace" -> assertThat(((ImageVo) currentList.getLast()).getAlt()).isEqualTo("교체");
            case "remove" -> assertThat(currentList).hasSize(1);
        }
    }

    /**
     * 출력 입력 조회가 지정한 업무 오류로 중단되는지 확인한다.
     *
     * @param expected 예상 오류 코드
     */
    private void assertExportFailure(ErrorCode expected) {
        assertThatThrownBy(() -> this.documentExportInputReader.getInput(this.guidId))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.getCode()).isEqualTo(expected));
    }

    /**
     * PostgreSQL에서 쓰기가 잠금 대기 상태에 진입한 것을 확인한 후 PNG 읽기를 재개한다.
     *
     * @param writer 동시에 실행한 변경 요청
     * @throws InterruptedException 대기 중 인터럽트가 발생한 경우
     */
    private void assertWriterWaitsForRead(CompletableFuture<HttpResponse<byte[]>> writer) throws InterruptedException {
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
    }

    private boolean hasBlockedWriter() {
        return Boolean.TRUE.equals(this.jdbcTemplate.queryForObject("""
                SELECT EXISTS (SELECT FROM pg_stat_activity WHERE datname=current_database()
                    AND (query ILIKE '%from guids%' OR query ILIKE '%update guids%') AND cardinality(pg_blocking_pids(pid)) > 0)
                """, Boolean.class));
    }

    /** 첨부 소스 삭제 후에도 양쪽 파일과 이력은 상대 문서의 삭제와 무관하게 유지된다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void keepsIndependentCopyFiles(boolean deleteOriginal) throws Exception {
        String imagePath = this.saveImage(1);
        byte[] png = this.readPng(imagePath);
        UUID referenceId = UUID.randomUUID();
        this.jdbcTemplate.update("""
                INSERT INTO portfolio_references (reference_id, guid_id, file_name, content_type, byte_size,
                    original, analysis_images) VALUES (?, ?, 'sample.png', 'image/png', ?, ?, ARRAY['preview'])
                """, referenceId, this.guidId, png.length, png);
        this.jdbcTemplate.update("DELETE FROM attachments WHERE source_id=?", this.sourceId);
        this.files.remove("attachments/" + this.attachmentId);
        JsonNode original = this.detail();
        long originalId = this.guidId;
        long copyId = this.json("POST", "/copies?updated_at=" + this.version(), "", 201).path("guid_id").asLong();
        assertThat(this.detail()).isEqualTo(original);
        this.guidId = copyId;
        JsonNode versions = this.json("GET", "/versions", "", 200);
        assertThat(versions.path("totalElements").asInt()).isOne();
        String copyReference = this.json("GET", "/references", "", 200).at("/0/reference_id").asString();
        assertThat(copyReference).isNotEqualTo(referenceId.toString());
        assertThat(this.readPng(imagePath)).isEqualTo(png);
        this.guidId = deleteOriginal ? originalId : copyId;
        this.json("DELETE", "", "", 200);
        this.guidId = deleteOriginal ? copyId : originalId;
        this.guidImageStorage.reconcile();
        assertThat(this.readPng(imagePath)).isEqualTo(png);
        assertThat(this.readPng("/references/" + (deleteOriginal ? copyReference : referenceId))).isEqualTo(png);
        String versionId = this.json("GET", "/versions", "", 200).at("/items/0/version_id").asString();
        this.json("DELETE", "/images", this.target(1, 2, this.version()) + "}", 200);
        this.guidImageStorage.reconcile();
        this.json("POST", "/versions/" + versionId + "/restore",
                "{\"expected_updated_at\":\"" + this.version() + "\"}", 200);
        assertThat(this.readPng(imagePath)).isEqualTo(png);
        assertThat(this.documentExportInputReader.getInput(this.guidId).getPages().getFirst().getElements())
                .anyMatch(ImageVo.class::isInstance);
    }

    /** 복제 중 수정·삭제는 현재 PNG와 최초 이력의 저장이 끝날 때까지 대기한다. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void serializesCopyWithOriginalChanges(boolean deleteOriginal) throws Exception {
        String path = this.saveImage(1);
        byte[] png = this.readPng(path);
        String version = this.version();
        HttpRequest write = deleteOriginal ? this.request("DELETE", "", "")
                : this.request("DELETE", "/images", this.target(1, 2, version) + "}");
        this.pauseRead = true;
        CompletableFuture<HttpResponse<byte[]>> reader = this.client.sendAsync(
                this.request("POST", "/copies?updated_at=" + version, ""), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(this.readStarted.await(5, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<HttpResponse<byte[]>> writer = this.client.sendAsync(write, HttpResponse.BodyHandlers.ofByteArray());
        this.assertWriterWaitsForRead(writer);
        HttpResponse<byte[]> response = reader.get(5, TimeUnit.SECONDS);
        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(writer.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        long originalId = this.guidId;
        try {
            this.guidId = this.jsonMapper.readTree(response.body()).at("/response/guid_id").asLong();
            assertThat(this.readPng(path)).isEqualTo(png);
            this.json("DELETE", "", "", 200);
        } finally {
            this.guidId = originalId;
        }
    }

    /** 업로드 직후 저장소 오류가 나도 새 행과 파일을 남기지 않는다. */
    @Test
    public void rollsBackCopyAndUploadedImage() throws Exception {
        String path = this.saveImage(1);
        byte[] png = this.readPng(path);
        JsonNode original = this.detail();
        int fileCount = this.files.size();
        this.failPut = true;
        this.json("POST", "/copies?updated_at=" + this.version(), "", 500);
        assertThat(this.files).hasSize(fileCount);
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM guids WHERE title='검증 사본'", Long.class)).isZero();
        assertThat(this.detail()).isEqualTo(original);
        assertThat(this.readPng(path)).isEqualTo(png);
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

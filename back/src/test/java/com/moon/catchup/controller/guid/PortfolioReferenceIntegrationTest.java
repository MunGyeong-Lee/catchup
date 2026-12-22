package com.moon.catchup.controller.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.service.guid.PortfolioReferenceService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 실제 HTTP·PostgreSQL에서 레퍼런스 검증, 버전 충돌과 원본 수명을 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class PortfolioReferenceIntegrationTest {
    private static final byte[] WEBP = Base64.getDecoder().decode(
            "UklGRjwAAABXRUJQVlA4IDAAAADQAQCdASoEAAUAAUAmJaACdLoB+AADsAD+8ut//NgVzXPv9//S4P0uD9Lg/9KQAAA=");
    private final HttpClient client = HttpClient.newHttpClient();
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private PortfolioReferenceService portfolioReferenceService;
    @LocalServerPort private int port;
    private long documentId;
    private long otherDocumentId;

    @BeforeEach
    public void createGuides() {
        this.documentId = this.createGuide("PORTFOLIO");
        this.otherDocumentId = this.createGuide("PORTFOLIO");
    }

    @AfterEach
    public void deleteGuides() {
        this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id IN (?, ?)", this.documentId, this.otherDocumentId);
    }

    @Test
    public void preservesOriginalAndRejectsStaleOrForeignVersions() throws Exception {
        Instant initial = this.updatedAt();
        UUID id = this.upload("POST", "", "참고.webp", WEBP);
        List<UUID> before = this.portfolioReferenceService.getReferenceIds(this.documentId);
        assertThat(before).containsExactly(id);
        assertThat(this.fetch(this.documentId, "GET", "").body()).asString(StandardCharsets.UTF_8)
                .contains("참고.webp", "image/webp", id.toString());
        HttpResponse<byte[]> original = this.fetch(this.documentId, "GET", "/" + id);
        assertThat(original.body()).containsExactly(WEBP);
        assertThat(original.headers().firstValue("Content-Disposition")).get().asString().startsWith("attachment");
        assertThat(this.fetch(this.otherDocumentId, "GET", "/" + id).statusCode()).isEqualTo(404);
        assertThat(this.fetch(this.otherDocumentId, "DELETE", "/" + id).statusCode()).isEqualTo(404);
        assertThat(this.multipart("PUT", "/" + id, "broken.png", WEBP).statusCode()).isEqualTo(400);
        assertThat(this.fetch(this.documentId, "GET", "/" + id).body()).containsExactly(WEBP);
        UUID replacement = this.upload("PUT", "/" + id, "new.PDF", pdf(10));
        assertThat(replacement).isNotEqualTo(id);
        assertThat(this.fetch(this.documentId, "GET", "/" + id).statusCode()).isEqualTo(404);
        assertThatThrownBy(() -> this.portfolioReferenceService.getAnalysisImages(this.documentId, before))
                .isInstanceOfSatisfying(ApiException.class, failure -> assertThat(failure.getCode())
                        .isEqualTo(ErrorCode.GUID_BODY_CONFLICT));
        this.upload("POST", "", "another.jpeg", image("jpeg"));
        List<UUID> versions = this.portfolioReferenceService.getReferenceIds(this.documentId);
        List<String> images = this.portfolioReferenceService.getAnalysisImages(this.documentId, versions);
        assertThat(images).hasSize(11);
        for (String data : images) {
            assertThat(data).startsWith("data:image/jpeg;base64,");
            byte[] bytes = Base64.getDecoder().decode(data.substring(data.indexOf(',') + 1));
            assertThat(bytes.length).isLessThanOrEqualTo(150 * 1024);
            BufferedImage page = ImageIO.read(new ByteArrayInputStream(bytes));
            assertThat(Math.max(page.getWidth(), page.getHeight())).isLessThanOrEqualTo(768);
        }
        assertThat(this.fetch(this.documentId, "DELETE", "/" + replacement).statusCode()).isEqualTo(200);
        assertThat(this.portfolioReferenceService.getReferenceIds(this.documentId)).hasSize(1);
        assertThat(this.updatedAt()).isEqualTo(initial);
        this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", this.documentId);
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM portfolio_references WHERE guid_id = ?",
                Long.class, this.documentId)).isZero();
    }

    @Test
    public void enforcesFormatPageSizeAndCountBeforeSaving() throws Exception {
        assertThat(this.multipart("POST", "", "image.svg", WEBP).statusCode()).isEqualTo(400);
        assertThat(this.multipart("POST", "", "not.pdf", WEBP).statusCode()).isEqualTo(400);
        assertThat(this.multipart("POST", "", "eleven.pdf", pdf(11)).statusCode()).isEqualTo(400);
        assertThat(this.multipart("POST", "", "empty.png", new byte[0]).statusCode()).isEqualTo(400);
        assertThat(this.multipart("POST", "", "large.jpg", new byte[20 * 1024 * 1024 + 1]).statusCode()).isEqualTo(413);
        assertThat(this.portfolioReferenceService.getReferenceIds(this.documentId)).isEmpty();
        UUID first = this.upload("POST", "", "first.png", image("png"));
        for (int i = 1; i < 5; i++) {
            this.upload("POST", "", i + ".webp", WEBP);
        }
        assertThat(this.multipart("POST", "", "sixth.webp", WEBP).statusCode()).isEqualTo(400);
        this.upload("PUT", "/" + first, "another.webp", WEBP);
        assertThat(this.portfolioReferenceService.getReferenceIds(this.documentId)).hasSize(5);
        this.jdbcTemplate.update("UPDATE guids SET guid_type = 'COVER_LETTER' WHERE guid_id = ?", this.otherDocumentId);
        assertThat(this.fetch(this.otherDocumentId, "GET", "").statusCode()).isEqualTo(400);
        assertThat(this.fetch(-1, "GET", "").statusCode()).isEqualTo(404);
    }

    /**
     * 테스트 가이드를 저장한다.
     * @param type 문서 유형
     * @return 가이드 식별자
     */
    private long createGuide(String type) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, title, status, content) VALUES (?, '검증', 'DRAFT', '{}')
                RETURNING guid_id
                """, Long.class, type);
    }

    /**
     * 가이드 저장 버전을 읽는다.
     * @return 가이드 수정 시각
     */
    private Instant updatedAt() {
        return this.jdbcTemplate.queryForObject("SELECT updated_at FROM guids WHERE guid_id = ?",
                (result, number) -> result.getTimestamp(1).toInstant(), this.documentId);
    }

    /**
     * 페이지 수 검증용 PDF를 만든다.
     * @param count 페이지 수
     * @return PDF 바이트
     * @throws IOException PDF 생성 실패 시
     */
    private static byte[] pdf(int count) throws IOException {
        try (PDDocument document = new PDDocument()) {
            for (int i = 0; i < count; i++) {
                document.addPage(new PDPage());
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            return output.toByteArray();
        }
    }

    /**
     * 축소 여부를 확인할 원본 이미지를 만든다.
     * @param format 이미지 형식
     * @return 원본 바이트
     * @throws IOException 인코딩 실패 시
     */
    private static byte[] image(String format) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2400, 1600, BufferedImage.TYPE_INT_RGB), format, output);
        return output.toByteArray();
    }

    /**
     * 등록 또는 교체 후 새 버전을 확인한다.
     * @param method 요청 메서드
     * @param suffix 첨부 경로
     * @param name 원본 파일명
     * @param bytes 원본 바이트
     * @return 새 첨부 식별자
     * @throws Exception 요청 실패 시
     */
    private UUID upload(String method, String suffix, String name, byte[] bytes) throws Exception {
        HttpResponse<byte[]> response = this.multipart(method, suffix, name, bytes);
        assertThat(response.statusCode()).as(new String(response.body(), StandardCharsets.UTF_8))
                .isEqualTo(method.equals("POST") ? 201 : 200);
        return UUID.fromString(this.jsonMapper.readTree(response.body()).path("response").path("reference_id").asString());
    }

    /**
     * 실제 multipart 바이트로 요청한다.
     * @param method 요청 메서드
     * @param suffix 첨부 경로
     * @param name 파일명
     * @param bytes 원본 바이트
     * @return 서버 응답
     * @throws Exception 요청 실패 시
     */
    private HttpResponse<byte[]> multipart(String method, String suffix, String name, byte[] bytes) throws Exception {
        HttpRequest.BodyPublisher body = HttpRequest.BodyPublishers.concat(
                HttpRequest.BodyPublishers.ofString("--ref\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                        + name + "\"\r\nContent-Type: application/octet-stream\r\n\r\n"),
                HttpRequest.BodyPublishers.ofByteArray(bytes), HttpRequest.BodyPublishers.ofString("\r\n--ref--\r\n"));
        return this.client.send(HttpRequest.newBuilder(this.uri(this.documentId, suffix))
                .header("Content-Type", "multipart/form-data; boundary=ref").method(method, body).build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    /**
     * 첨부 목록·다운로드·삭제 요청을 보낸다.
     * @param id 가이드 식별자
     * @param method 요청 메서드
     * @param suffix 첨부 경로
     * @return 서버 응답
     * @throws Exception 요청 실패 시
     */
    private HttpResponse<byte[]> fetch(long id, String method, String suffix) throws Exception {
        return this.client.send(HttpRequest.newBuilder(this.uri(id, suffix))
                .method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    /**
     * 테스트 서버의 가이드별 첨부 경로를 만든다.
     * @param id 가이드 식별자
     * @param suffix 첨부 경로
     * @return 전체 URI
     */
    private URI uri(long id, String suffix) {
        return URI.create("http://127.0.0.1:" + this.port + "/api/documents/" + id + "/references" + suffix);
    }
}

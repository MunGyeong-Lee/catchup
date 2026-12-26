package com.moon.catchup.controller.document.export;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;

import com.moon.catchup.domain.document.DocumentType;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 실제 세션과 PostgreSQL에서 문서 소유권, 버전과 출력 파일을 검사한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"catchup.documents.enabled=true", "catchup.test.legacy=false"})
public class DocumentDownloadIntegrationTest {
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    private final HttpClient client = HttpClient.newHttpClient();
    private final String email = UUID.randomUUID() + "@example.org";
    private final String other = UUID.randomUUID() + "@example.org";

    /** 이 테스트에서 만든 문서와 계정만 정리한다. */
    @AfterEach
    public void cleanup() {
        this.jdbcTemplate.update("DELETE FROM documents WHERE owner_id IN (SELECT user_id FROM catchup_users WHERE email=?)",
                this.email);
        this.jdbcTemplate.update("DELETE FROM catchup_users WHERE email IN (?, ?)", this.email, this.other);
    }

    private String login(String account) throws Exception {
        String origin = "http://127.0.0.1:" + this.port;
        String credentials = JsonMapper.shared().writeValueAsString(Map.of("email", account, "password", UUID.randomUUID().toString()));
        HttpRequest.Builder request = HttpRequest.newBuilder().header("Content-Type", "application/json")
                .header("Origin", origin).header("X-Catchup-Request", "1").POST(HttpRequest.BodyPublishers.ofString(credentials));
        HttpResponse<String> signup = this.client.send(request.uri(URI.create(origin + "/api/auth/signup")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(signup.statusCode()).isEqualTo(201);
        return this.client.send(request.uri(URI.create(origin + "/api/auth/login")).build(), HttpResponse.BodyHandlers.ofString())
                .headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    }

    private HttpResponse<byte[]> download(String cookie, long id, String format, int revision) throws Exception {
        URI uri = URI.create("http://127.0.0.1:" + this.port + "/api/documents/" + id
                + "/exports?format=" + format + "&revision=" + revision);
        return this.client.send(HttpRequest.newBuilder(uri).header("Cookie", cookie).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    /** 네 유형의 한글 PDF와 PNG 지원 범위, 다른 계정의 접근 거부를 검증한다. */
    @Test
    public void downloadsOnlySupportedOwnedRevisions() throws Exception {
        String cookie = this.login(this.email);
        String stranger = this.login(this.other);
        for (DocumentType type : DocumentType.values()) {
            boolean letter = type == DocumentType.COVER_LETTER;
            Map<String, Object> block = Map.of("blockId", UUID.randomUUID(), "type", "TEXT", "x", 5, "y", 5,
                    "width", 50, "height", 30, "text", "한글\n출력");
            Object content = letter
                    ? Map.of("schemaVersion", 1, "questions", List.of(Map.of("questionId", UUID.randomUUID(),
                            "question", "한글", "answer", "출력", "maxLength", 100)))
                    : Map.of("schemaVersion", 1, "pages", List.of(Map.of("pageId", UUID.randomUUID(), "blocks", List.of(block))));
            Long id = this.jdbcTemplate.queryForObject("""
                    INSERT INTO documents(owner_id, document_type, title, content)
                    SELECT user_id, ?, '이력서', CAST(? AS jsonb) FROM catchup_users WHERE email=? RETURNING document_id
                    """, Long.class, type.name(), JsonMapper.shared().writeValueAsString(content), this.email);
            HttpResponse<byte[]> response = this.download(cookie, id, "PDF", 0);
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Disposition")).hasValueSatisfying(value -> assertThat(value).contains(".pdf"));
            try (PDDocument pdf = Loader.loadPDF(response.body())) {
                assertThat(new PDFTextStripper().getText(pdf)).contains("한글\n출력");
            }
            assertThat(this.download(stranger, id, "PDF", 0).statusCode()).isEqualTo(404);
            assertThat(this.download(cookie, id, "PDF", 1).statusCode()).isEqualTo(409);
            for (String format : List.of("JPG", "DOCX")) {
                assertThat(this.download(cookie, id, format, 0).statusCode()).isEqualTo(400);
            }
            HttpResponse<byte[]> png = this.download(cookie, id, "PNG", 0);
            assertThat(png.statusCode()).isEqualTo(letter ? 400 : 200);
            if (!letter) assertThat(ImageIO.read(new ByteArrayInputStream(png.body())).getWidth()).isEqualTo(1240);
        }
    }

    /** 같은 혼합 문장을 세 글꼴로 여백 끝에 배치하고 문항형은 46번째 줄을 다음 장에서 확인한다. */
    @Test
    public void comparesMixedTextAcrossDownloads() throws Exception {
        String cookie = this.login(this.email);
        Path artifacts = Files.createDirectories(Path.of("build", "reports", "document-fonts"));
        List<String> fontFamilyList = List.of("sans-serif", "serif", "monospace");
        List<String> fontNameList = List.of("NotoSansKR", "NanumMyeongjo", "NanumGothicCoding");
        List<Map<String, Object>> blockList = fontFamilyList.stream().map(family -> Map.<String, Object>of(
                "blockId", UUID.randomUUID(), "type", "TEXT", "fontFamily", family, "x", fontFamilyList.indexOf(family) * 20,
                "y", 255.35, "width", 9.5, "height", 11.65, "text", "한A1글B2")).toList();
        for (DocumentType type : DocumentType.values()) {
            boolean letter = type == DocumentType.COVER_LETTER;
            Object content = letter
                    ? Map.of("schemaVersion", 1, "questions", List.of(Map.of("questionId", UUID.randomUUID(),
                            "question", "한".repeat(50) + "한A1글B2", "answer", "한A1글B2\n".repeat(43) + "글B2", "maxLength", 500)))
                    : Map.of("schemaVersion", 1, "pages", List.of(Map.of("pageId", UUID.randomUUID(), "blocks", blockList)));
            Long id = this.jdbcTemplate.queryForObject("""
                    INSERT INTO documents(owner_id, document_type, title, content)
                    SELECT user_id, ?, '혼합', CAST(? AS jsonb) FROM catchup_users WHERE email=? RETURNING document_id
                    """, Long.class, type.name(), JsonMapper.shared().writeValueAsString(content), this.email);
            HttpResponse<byte[]> response = this.download(cookie, id, "PDF", 0);
            assertThat(response.statusCode()).isEqualTo(200);
            Files.write(artifacts.resolve(type + ".pdf"), response.body());
            try (PDDocument pdf = Loader.loadPDF(response.body())) {
                assertThat(pdf.getNumberOfPages()).isEqualTo(letter ? 2 : 1);
                PDFTextStripper stripper = new PDFTextStripper() {
                    private int glyphIndex;

                    @Override
                    protected void processTextPosition(TextPosition position) {
                        int family = letter ? 0 : this.glyphIndex / 6;
                        // 180mm에 11pt 한글(0.92em) 50자가 들어가고, 267mm에는 16.5pt 줄 45개가 들어간다.
                        int afterWrap = this.glyphIndex - 50;
                        int letterLine = afterWrap < 0 ? 0 : (1 + afterWrap / 6) % 45;
                        int line = letter ? letterLine : (this.glyphIndex / 3) % 2;
                        float top = letter ? 15 : 270.35f;
                        float baseline = top * 72 / 25.4f + (family == 0 ? 12.43f : 11.55f) + line * 16.5f;
                        assertThat(position.getFont().isEmbedded()).isTrue();
                        assertThat(position.getFont().getName()).contains(fontNameList.get(family)).doesNotContain("Bold");
                        assertThat(position.getYDirAdj()).isBetween(baseline - 0.02f, baseline + 0.02f);
                        boolean lineStart = letter
                                ? this.glyphIndex == 0 || (afterWrap >= 0 && afterWrap % 6 == 0)
                                : this.glyphIndex % 3 == 0;
                        if (lineStart) {
                            float start = (15 + family * 20) * 72 / 25.4f;
                            assertThat(position.getXDirAdj()).isBetween(start - 0.02f, start + 0.02f);
                        }
                        this.glyphIndex++;
                        super.processTextPosition(position);
                    }
                };
                String text = stripper.getText(pdf);
                String expectedText = letter ? "한".repeat(50) + "한A1글B2".repeat(44) + "글B2" : "한A1글B2".repeat(3);
                assertThat(text.replaceAll("\\s", "")).isEqualTo(expectedText);
                if (!letter) {
                    HttpResponse<byte[]> png = this.download(cookie, id, "PNG", 0);
                    assertThat(png.statusCode()).isEqualTo(200);
                    Files.write(artifacts.resolve(type + ".png"), png.body());
                    BufferedImage actual = ImageIO.read(new ByteArrayInputStream(png.body()));
                    BufferedImage expected = new PDFRenderer(pdf).renderImageWithDPI(0, 150);
                    assertThat(actual.getWidth()).isEqualTo(expected.getWidth());
                    assertThat(actual.getHeight()).isEqualTo(expected.getHeight());
                    for (int row = 0; row < expected.getHeight(); row++) {
                        assertThat(actual.getRGB(0, row, actual.getWidth(), 1, null, 0, actual.getWidth()))
                                .isEqualTo(expected.getRGB(0, row, expected.getWidth(), 1, null, 0, expected.getWidth()));
                    }
                }
            }
        }
    }
}

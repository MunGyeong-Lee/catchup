package com.moon.catchup.controller.document.export;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;

import com.moon.catchup.domain.document.DocumentType;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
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
}

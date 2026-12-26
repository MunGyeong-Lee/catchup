package com.moon.catchup.controller.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import com.moon.catchup.common.security.SessionToken;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.service.auth.AuthService;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** #248의 문서 연결 복합 외래 키와 GUIDE 부분 인덱스를 실제 소스 수정 HTTP 요청으로 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "catchup.test.legacy=false")
public class SourceDocumentLinkIntegrationTest {
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private AuthService authService;
    @Autowired private SessionToken sessionToken;
    @MockitoBean private SourceAttachmentStorage storage;
    private final HttpClient client = HttpClient.newHttpClient();
    private UUID ownerId;
    private String cookie;
    private long documentId;

    /** 테스트 계정과 연결할 문서를 생성한다. */
    @BeforeEach
    public void prepare() {
        String email = UUID.randomUUID() + "@example.test";
        String password = UUID.randomUUID().toString();
        this.ownerId = this.authService.signup(email, password, null).getUserId();
        UserSessionVo session = this.authService.login(email, password);
        this.cookie = SessionToken.COOKIE + "=" + this.sessionToken.issue(session);
        this.documentId = this.jdbcTemplate.queryForObject("""
                INSERT INTO documents(owner_id, title, document_type, content)
                VALUES (?, '문서', 'RESUME', '{"schemaVersion":1,"pages":[]}') RETURNING document_id
                """, Long.class, this.ownerId);
    }

    /** 이 테스트 계정에 속한 데이터만 제거한다. */
    @AfterEach
    public void cleanup() {
        this.jdbcTemplate.update("DELETE FROM documents WHERE owner_id = ?", this.ownerId);
        this.jdbcTemplate.update("DELETE FROM upload_attempts WHERE owner_id = ?", this.ownerId);
        this.jdbcTemplate.update("DELETE FROM sources WHERE owner_id = ?", this.ownerId);
        this.jdbcTemplate.update("DELETE FROM catchup_users WHERE user_id = ?", this.ownerId);
    }

    /** 첫 GUIDE가 없어도 연결 중인 유형을 보존하고 연결 해제 후에만 변경한다. */
    @Test
    public void changesTypeOnlyAfterUnlinking() throws Exception {
        long sourceId = this.createSource("OTHER_TEXT");
        this.link(sourceId, 0);
        this.assertConflict(this.update(sourceId, "GUIDE", false));
        this.assertConflict(this.update(sourceId, "REFERENCE", true));
        verify(this.storage, never()).put(anyString(), anyString(), anyLong(), any());
        this.assertSource(sourceId, "OTHER_TEXT", "기존");
        assertThat(this.update(sourceId, "OTHER_TEXT", false).statusCode()).isEqualTo(200);
        this.assertSource(sourceId, "OTHER_TEXT", "수정");
        assertThat(this.jdbcTemplate.update("DELETE FROM document_sources WHERE document_id = ? AND source_id = ?",
                this.documentId, sourceId)).isOne();
        assertThat(this.update(sourceId, "GUIDE", false).statusCode()).isEqualTo(200);
        this.assertSource(sourceId, "GUIDE", "수정");
    }

    /** 유형 변경과 직접 연결 모두 문서당 GUIDE 한 개 제한을 우회하지 못한다. */
    @Test
    public void preservesSingleGuide() throws Exception {
        long guideId = this.createSource("GUIDE");
        long otherId = this.createSource("OTHER_TEXT");
        long secondGuideId = this.createSource("GUIDE");
        this.link(guideId, 0);
        this.link(otherId, 1);
        this.assertConflict(this.update(otherId, "GUIDE", false));
        this.assertConflict(this.update(guideId, "OTHER_TEXT", false));
        this.assertSource(otherId, "OTHER_TEXT", "기존");
        assertThat(this.update(guideId, "GUIDE", false).statusCode()).isEqualTo(200);
        this.assertSource(guideId, "GUIDE", "수정");
        assertThatThrownBy(() -> this.link(secondGuideId, 2)).isInstanceOf(DuplicateKeyException.class);
        assertThat(this.jdbcTemplate.queryForList("""
                SELECT source_type FROM document_sources WHERE document_id = ? ORDER BY sort_order
                """, String.class, this.documentId)).containsExactly("GUIDE", "OTHER_TEXT");
    }

    /** 테스트 계정에 지정한 유형의 소스를 등록하고 식별자를 반환한다. */
    private long createSource(String type) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO sources(owner_id, source_type, name, details)
                VALUES (?, ?, '소스', '{"content":"기존"}') RETURNING source_id
                """, Long.class, this.ownerId, type);
    }

    /** 저장된 소스 유형으로 테스트 문서의 지정한 순서에 연결한다. */
    private void link(long sourceId, int order) {
        this.jdbcTemplate.update("""
                INSERT INTO document_sources(document_id, source_id, owner_id, source_type, sort_order)
                SELECT ?, source_id, owner_id, source_type, ? FROM sources WHERE source_id = ?
                """, this.documentId, order, sourceId);
    }

    /** 테스트 계정의 인증 쿠키와 요청 출처를 포함한 소스 요청을 만든다. */
    private HttpRequest.Builder request(long sourceId) {
        String origin = "http://127.0.0.1:" + this.port;
        return HttpRequest.newBuilder(URI.create(origin + "/api/sources/" + sourceId))
                .header("Origin", origin).header("Cookie", this.cookie).header("X-Catchup-Request", "1");
    }

    /** 같은 본문을 JSON 또는 PDF 첨부 요청으로 수정하고 실제 HTTP 응답을 반환한다. */
    private HttpResponse<String> update(long sourceId, String type, boolean multipart) throws Exception {
        String body = """
                {"source_type":"%s","name":"소스","content":"수정","attachment_ids":[]}
                """.formatted(type);
        String contentType = "application/json";
        if (multipart) {
            String boundary = "source-" + UUID.randomUUID();
            contentType = "multipart/form-data; boundary=" + boundary;
            body = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"source\"\r\n"
                    + "Content-Type: application/json\r\n\r\n" + body + "\r\n--" + boundary
                    + "\r\nContent-Disposition: form-data; name=\"requestId\"\r\n\r\n" + UUID.randomUUID()
                    + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\"new.pdf\"\r\n"
                    + "Content-Type: application/pdf\r\n\r\n%PDF-1.7\nexample\r\n--" + boundary + "--\r\n";
        }
        return this.client.send(this.request(sourceId).header("Content-Type", contentType)
                .PUT(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    /** 충돌 응답에 전용 오류 코드와 연결 해제 안내가 있는지 확인한다. */
    private void assertConflict(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
        JsonNode result = this.objectMapper.readTree(response.body());
        assertThat(result.path("error").asString()).isEqualTo("SOURCE_TYPE_IN_USE");
        assertThat(result.path("error_message").asString()).contains("연결을 해제");
    }

    /** 수정 후 상세 조회로 저장된 유형과 본문을 확인한다. */
    private void assertSource(long sourceId, String type, String content) throws Exception {
        HttpResponse<String> response = this.client.send(this.request(sourceId).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode source = this.objectMapper.readTree(response.body()).path("response");
        assertThat(source.path("sourceType").asString()).isEqualTo(type);
        assertThat(source.path("content").asString()).isEqualTo(content);
    }
}

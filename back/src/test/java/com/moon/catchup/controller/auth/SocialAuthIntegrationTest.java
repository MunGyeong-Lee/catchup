package com.moon.catchup.controller.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.service.auth.SocialProviderClient;
import com.moon.catchup.service.auth.WithdrawalCleanup;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

/** 외부 제공자만 교체하고 실제 보안 필터와 DB를 거쳐 소셜 인증 경계를 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "catchup.test.legacy=false")
public class SocialAuthIntegrationTest {
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private WithdrawalCleanup withdrawalCleanup;
    @MockitoBean private SourceAttachmentStorage attachmentStorage;
    @MockitoBean private SocialProviderClient socialProviderClient;
    private final HttpClient client = HttpClient.newHttpClient();
    private final String email = UUID.randomUUID() + "@example.test";

    /** 발급한 state를 그대로 반환하고 등록된 이메일과 같은 외부 프로필을 제공한다. */
    @BeforeEach
    public void configureProvider() {
        when(this.socialProviderClient.isConfigured(SocialProvider.GOOGLE)).thenReturn(true);
        when(this.socialProviderClient.authorizationUrl(any(), anyString(), anyString(), anyString()))
                .thenAnswer(call -> call.getArgument(2, String.class));
        when(this.socialProviderClient.exchange(any(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(SocialProfileVo.of(UUID.randomUUID().toString(), this.email));
    }

    /** 검증용 계정과 종속 세션 및 연동 정보만 정리한다. */
    @AfterEach
    public void cleanup() {
        this.jdbcTemplate.update("DELETE FROM catchup_users WHERE email = ?", this.email);
    }

    /**
     * 일치하는 이메일로 로그인할 수 없고 명시적으로 연동한 후에만 같은 계정에 접근한다.
     * @throws Exception HTTP 통신 실패
     */
    @Test
    public void requiresExplicitLinkAndMatchingSession() throws Exception {
        String credentials = """
                {"email":"%s","password":"%s"}
                """.formatted(this.email, UUID.randomUUID());
        assertThat(this.post("signup", credentials, "").statusCode()).isEqualTo(201);
        String session = this.cookie(this.post("login", credentials, ""));
        HttpResponse<String> login = this.post("social/google/login", "", "");
        assertThat(this.complete(login, this.cookie(login)).body()).contains("SOCIAL_LINK_REQUIRED");
        assertThat(this.post("social/google/link", "", "").statusCode()).isEqualTo(401);
        HttpResponse<String> stale = this.post("social/google/link", "", session);
        assertThat(this.complete(stale, this.cookie(stale)).body()).contains("SOCIAL_INVALID_STATE");
        HttpResponse<String> link = this.post("social/google/link", "", session);
        String cookies = this.cookie(link) + "; " + session;
        HttpResponse<String> linked = this.complete(link, cookies);
        assertThat(linked.statusCode()).isEqualTo(200);
        assertThat(linked.headers().allValues("Set-Cookie")).noneMatch(value -> value.startsWith("catchup_session="));
        assertThat(this.complete(link, cookies).body()).contains("SOCIAL_INVALID_STATE");
        HttpResponse<String> retry = this.post("social/google/login", "", "");
        HttpResponse<String> result = this.complete(retry, this.cookie(retry));
        assertThat(result.body()).contains(this.email);
        assertThat(this.cookie(result)).startsWith("catchup_session=");
    }

    /**
     * 미설정 제공자와 다른 브라우저의 콜백을 거부하며 취소한 인증은 다시 사용할 수 없다.
     * @throws Exception HTTP 통신 실패
     */
    @Test
    public void bindsBrowserAndConsumesCancellation() throws Exception {
        assertThat(this.post("social/naver/login", "", "").statusCode()).isEqualTo(503);
        HttpResponse<String> start = this.post("social/google/login", "", "");
        assertThat(start.headers().firstValue("Set-Cookie").orElseThrow())
                .contains("HttpOnly", "SameSite=Strict", "Max-Age=300", "Path=/api/auth/social/google/callback");
        assertThat(this.complete(start, "catchup_oauth=other").body()).contains("SOCIAL_INVALID_STATE");
        String cancel = "{\"state\":\"" + this.state(start) + "\",\"error\":\"access_denied\"}";
        assertThat(this.post("social/google/callback", cancel, this.cookie(start)).body()).contains("SOCIAL_CANCELLED");
        assertThat(this.complete(start, this.cookie(start)).body()).contains("SOCIAL_INVALID_STATE");
    }

    /**
     * 다른 세션, 잘못된 동의, 만료, 업로드 진행을 거절하고 성공 후 모든 세션을 폐기한다.
     * @throws Exception HTTP 요청 실패
     */
    @Test
    public void withdrawsOnlyAfterPasswordAndConfirmation() throws Exception {
        String password = UUID.randomUUID().toString();
        String credentials = """
                {"email":"%s","password":"%s"}
                """.formatted(this.email, password);
        this.post("signup", credentials, "");
        String session = this.cookie(this.post("login", credentials, ""));
        String other = this.cookie(this.post("login", credentials, ""));
        String verify = "withdrawal/password";
        String confirm = "withdrawal/confirm";
        String body = "{\"password\":\"" + password + "\"}";
        assertThat(this.post(verify, body, "").statusCode()).isEqualTo(401);
        assertThat(this.post(verify, "{\"password\":\"wrong\"}", session).statusCode()).isEqualTo(403);
        String expired = this.confirmation(this.post(verify, body, session));
        this.jdbcTemplate.update("""
                UPDATE withdrawal_proofs SET expires_at = now() - interval '1 second'
                WHERE session_id IN (SELECT session_id FROM catchup_sessions JOIN catchup_users USING(user_id)
                    WHERE email = ?)
                """, this.email);
        assertThat(this.post(confirm, expired, session).statusCode()).isEqualTo(403);
        String proof = this.confirmation(this.post(verify, body, session));
        assertThat(this.post(confirm, proof, other).statusCode()).isEqualTo(403);
        assertThat(this.post(confirm, proof.replace("DELETE", "NO"), session).statusCode()).isEqualTo(400);
        UUID requestId = UUID.randomUUID();
        this.jdbcTemplate.update("""
                INSERT INTO upload_attempts(request_id, object_keys, owner_id)
                SELECT ?, 'pending', user_id FROM catchup_users WHERE email = ?
                """, requestId, this.email);
        try {
            assertThat(this.post(confirm, proof, session).statusCode()).isEqualTo(409);
        } finally {
            this.jdbcTemplate.update("DELETE FROM upload_attempts WHERE request_id = ?", requestId);
        }
        assertThat(this.post(confirm, proof, session).statusCode()).isEqualTo(200);
        assertThat(this.post(confirm, proof, session).statusCode()).isEqualTo(401);
        assertThat(this.post(verify, body, other).statusCode()).isEqualTo(401);
        assertThat(this.post("login", credentials, "").statusCode()).isEqualTo(401);
    }

    /**
     * 동일 이메일인 다른 제공자 계정을 거부하고 원래 연동으로만 탈퇴한다.
     * @throws Exception HTTP 요청 실패
     */
    @Test
    public void requiresOriginalSocialSubject() throws Exception {
        SocialProfileVo original = SocialProfileVo.of("original", this.email);
        when(this.socialProviderClient.exchange(any(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(original, SocialProfileVo.of("other", this.email), original);
        HttpResponse<String> login = this.post("social/google/login", "", "");
        String session = this.cookie(this.complete(login, this.cookie(login)));
        HttpResponse<String> mismatch = this.post("social/google/withdrawal", "", session);
        assertThat(this.complete(mismatch, this.cookie(mismatch) + "; " + session).statusCode()).isEqualTo(403);
        HttpResponse<String> start = this.post("social/google/withdrawal", "", session);
        String cookies = this.cookie(start) + "; " + session;
        String proof = this.confirmation(this.complete(start, cookies));
        assertThat(this.complete(start, cookies).statusCode()).isEqualTo(400);
        assertThat(this.post("withdrawal/confirm", proof, session).statusCode()).isEqualTo(200);
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM catchup_users WHERE email = ?",
                Integer.class, this.email)).isZero();
    }

    /**
     * 실행 중인 생성 작업을 보호하고 완료 후 본인 자료만 삭제한다. 외부 저장소 실패는 커밋 뒤 재시도한다.
     * @throws Exception HTTP 통신 실패
     */
    @Test
    public void removesOwnedDataAndRetriesStorage() throws Exception {
        String password = UUID.randomUUID().toString();
        String credentials = """
                {"email":"%s","password":"%s"}
                """.formatted(this.email, password);
        this.post("signup", credentials, "");
        String session = this.cookie(this.post("login", credentials, ""));
        String proof = this.confirmation(this.post("withdrawal/password",
                "{\"password\":\"" + password + "\"}", session));
        UUID owner = this.jdbcTemplate.queryForObject("SELECT user_id FROM catchup_users WHERE email = ?",
                UUID.class, this.email);
        UUID other = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String otherKey = UUID.randomUUID().toString();
        this.jdbcTemplate.update("INSERT INTO catchup_users(user_id) VALUES (?)", other);
        try {
            this.createAttachment(owner, key);
            this.createAttachment(other, otherKey);
            Long guidId = this.jdbcTemplate.queryForObject("""
                    INSERT INTO guids(owner_id, guid_type, title, status, content)
                    VALUES (?, 'RESUME', 'sample', 'DRAFT', '{}') RETURNING guid_id
                    """, Long.class, owner);
            UUID imageId = UUID.randomUUID();
            this.jdbcTemplate.update("""
                    INSERT INTO guid_versions(guid_id, title, content, reason, document_updated_at)
                    VALUES (?, 'sample', CAST(? AS jsonb), 'INITIAL', now())
                    """, guidId, "{\"images\":[{\"imageId\":\"" + imageId + "\"}]}");
            this.jdbcTemplate.update("""
                    INSERT INTO generation_jobs(job_id, guid_id, guid_title, requester_id, connection_id,
                        requested_document_updated_at, input_snapshot, target_key, status, revision)
                    VALUES (?, ?, 'sample', ?, ?, now(), '{}', '[1]', 'RUNNING', 1)
                    """, UUID.randomUUID(), guidId, owner, UUID.randomUUID());
            assertThat(this.post("withdrawal/confirm", proof, session).statusCode()).isEqualTo(409);
            verify(this.attachmentStorage, never()).delete(anyString());
            this.jdbcTemplate.update("""
                    UPDATE generation_jobs SET status = 'FAILED', failure_reason = 'GENERATION_FAILED'
                    WHERE requester_id = ?
                    """, owner);
            doThrow(new IllegalStateException()).doNothing().when(this.attachmentStorage).delete(key);
            assertThat(this.post("withdrawal/confirm", proof, session).statusCode()).isEqualTo(202);
            assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM generation_jobs WHERE requester_id = ?",
                    Integer.class, owner)).isZero();
            assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM guid_versions WHERE guid_id = ?",
                    Integer.class, guidId)).isZero();
            assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM attachments WHERE object_key = ?",
                    Integer.class, otherKey)).isOne();
            assertThat(this.withdrawalCleanup.clean(owner)).isTrue();
            verify(this.attachmentStorage, never()).delete(otherKey);
            verify(this.attachmentStorage).delete("guid-images/" + guidId + "/" + imageId + ".png");
        } finally {
            this.jdbcTemplate.update("DELETE FROM generation_jobs WHERE requester_id = ?", owner);
            this.jdbcTemplate.update("DELETE FROM guids WHERE owner_id = ?", owner);
            this.jdbcTemplate.update("DELETE FROM attachments WHERE object_key IN (?, ?)", key, otherKey);
            this.jdbcTemplate.update("DELETE FROM sources WHERE owner_id IN (?, ?)", owner, other);
            this.jdbcTemplate.update("DELETE FROM catchup_users WHERE user_id = ?", other);
            this.jdbcTemplate.update("DELETE FROM withdrawal_cleanup WHERE user_id = ?", owner);
        }
    }

    /** 검증용 소스에 소유자별 원본을 연결한다. */
    private void createAttachment(UUID owner, String key) {
        this.jdbcTemplate.update("""
                WITH created AS (INSERT INTO sources(owner_id, source_type, name, details)
                    VALUES (?, 'OTHER_TEXT', 'sample', '{}') RETURNING source_id)
                INSERT INTO attachments(attachment_id, source_id, original_name, content_type, size_bytes, object_key)
                SELECT ?, source_id, 'sample', 'text/plain', 1, ? FROM created
                """, owner, UUID.randomUUID(), key);
    }

    /** @return 일회성 확인값과 별도의 최종 동의 */
    private String confirmation(HttpResponse<String> result) {
        assertThat(result.statusCode()).as(result.body()).isEqualTo(200);
        String token = JsonMapper.shared().readTree(result.body()).at("/response/token").asString();
        return "{\"token\":\"" + token + "\",\"confirmation\":\"DELETE\"}";
    }

    /** @return 첫 응답 쿠키의 이름과 값 */
    private String cookie(HttpResponse<String> response) {
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    }

    /** @return 테스트용 인가 URL에 전달된 서버 난수 */
    private String state(HttpResponse<String> start) {
        return JsonMapper.shared().readTree(start.body()).at("/response/authorization_url").asString();
    }

    /** @return 지정한 브라우저에서 진행한 인증 결과 */
    private HttpResponse<String> complete(HttpResponse<String> start, String cookies) throws Exception {
        String body = "{\"state\":\"" + this.state(start) + "\",\"code\":\"test-code\"}";
        return this.post("social/google/callback", body, cookies);
    }

    /** @return 로컬 브라우저와 같은 요청 헤더로 받은 인증 API 응답 */
    private HttpResponse<String> post(String path, String body, String cookies) throws Exception {
        String origin = "http://127.0.0.1:" + this.port;
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(origin + "/api/auth/" + path))
                .header("Origin", origin).header("X-Catchup-Request", "1")
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if (!cookies.isEmpty()) request.header("Cookie", cookies);
        return this.client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}

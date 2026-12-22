package com.moon.catchup.controller.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.UUID;

import com.moon.catchup.common.security.SessionToken;
import com.moon.catchup.domain.auth.UserSessionVo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 운영 보안 체인과 PostgreSQL을 거치는 로컬 인증 및 세션 폐기를 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "catchup.test.legacy=false")
public class AuthIntegrationTest {
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private SessionToken sessionToken;
    @LocalServerPort private int port;
    private final HttpClient client = HttpClient.newHttpClient();
    private final String email = UUID.randomUUID() + "@example.org";
    private final String password = UUID.randomUUID().toString();
    private final String credentials = "{\"email\":\"" + this.email + "\",\"password\":\"" + this.password + "\"}";

    /** 등록한 계정과 종속 세션만 삭제한다. */
    @AfterEach
    public void cleanup() {
        this.jdbcTemplate.update("DELETE FROM catchup_users WHERE email = ?", this.email);
    }

    /**
     * 가입 이름의 길이를 제한하고 공백을 제거한 이름을 세션에 반환한다.
     * @throws Exception HTTP 통신 실패
     */
    @Test
    public void validatesAndReturnsProfileName() throws Exception {
        String input = this.credentials.substring(0, this.credentials.length() - 1) + ",\"name\":\"  달  \"}";
        assertThat(this.request("/api/auth/signup", input.replace("달", "가".repeat(51)), null).statusCode())
                .isEqualTo(400);
        assertThat(this.request("/api/auth/signup", input, null).statusCode()).isEqualTo(201);
        HttpResponse<String> login = this.request("/api/auth/login", this.credentials, null);
        String cookie = login.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
        assertThat(this.request("/api/auth/me", null, cookie).body()).contains("\"name\":\"달\"", "profile_image_url");
    }

    /**
     * 자격 증명은 응답에 포함되지 않고 폐기한 쿠키를 다시 전송해도 거절한다.
     * @throws Exception 로컬 HTTP 통신 실패
     */
    @Test
    public void issuesAndRevokesOneHourCookie() throws Exception {
        assertThat(this.request("/api/documents", null, null).statusCode()).isEqualTo(401);
        HttpResponse<String> signup = this.request("/api/auth/signup", this.credentials, null);
        assertThat(signup.statusCode()).isEqualTo(201);
        assertThat(signup.body()).doesNotContain(this.password, "password_hash", "session_id");
        assertThat(this.jdbcTemplate.queryForObject("SELECT password_hash FROM catchup_users WHERE email = ?",
                String.class, this.email)).isNotEqualTo(this.password);
        assertThat(this.request("/api/auth/signup", this.credentials, null).statusCode()).isEqualTo(409);
        assertThat(this.request("/api/auth/login", this.credentials.replace(this.password, "not-the-password"), null)
                .statusCode()).isEqualTo(401);
        HttpResponse<String> login = this.request("/api/auth/login", this.credentials, null);
        assertThat(login.statusCode()).isEqualTo(200);
        String header = login.headers().firstValue("Set-Cookie").orElseThrow();
        assertThat(header).contains("HttpOnly", "SameSite=Strict", "Max-Age=3600", "Path=/api");
        String cookie = header.split(";")[0];
        assertThat(login.body()).doesNotContain(cookie, this.password);
        JsonNode account = JsonMapper.shared().readTree(login.body()).path("response");
        assertThat(Instant.parse(account.path("expires_at").asString())).isBetween(
                Instant.now().plusSeconds(3500), Instant.now().plusSeconds(3601));
        assertThat(this.request("/api/auth/me", null, cookie).body()).contains(this.email);
        assertThat(this.request("/api/auth/me", null, cookie + "x").statusCode()).isEqualTo(401);
        assertThat(this.request("/api/auth/me", null, "catchup_session=invalid").statusCode()).isEqualTo(401);
        UUID userId = UUID.fromString(account.path("user_id").asString());
        UUID sessionId = this.jdbcTemplate.queryForObject(
                "SELECT session_id FROM catchup_sessions WHERE user_id = ?", UUID.class, userId);
        String expired = this.sessionToken.issue(UserSessionVo.of(userId, this.email, sessionId, Instant.now().minusSeconds(1)));
        assertThat(this.request("/api/auth/me", null, "catchup_session=" + expired).statusCode()).isEqualTo(401);
        JsonNode docs = JsonMapper.shared().readTree(this.request("/v3/api-docs", null, cookie).body());
        assertThat(docs.at("/components/securitySchemes/CatchupSession/name").asString()).isEqualTo("catchup_session");
        assertThat(docs.at("/paths/~1api~1documents/get/responses/401").isMissingNode()).isFalse();
        assertThat(this.request("/api/auth/logout", "", cookie).statusCode()).isEqualTo(200);
        assertThat(this.request("/api/documents", null, cookie).statusCode()).isEqualTo(401);
    }

    /**
     * 공개된 가입 경로에도 같은 출처와 변경 요청 헤더가 필요하다.
     * @throws Exception 로컬 HTTP 통신 실패
     */
    @Test
    public void rejectsUntrustedRequestsBeforeSignup() throws Exception {
        for (String origin : new String[]{"https://example.org", this.origin()}) {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(this.origin() + "/api/auth/signup"))
                    .header("Origin", origin).header("Content-Type", "application/json");
            if (!origin.equals(this.origin())) builder.header("X-Catchup-Request", "1");
            HttpResponse<String> reply = this.client.send(builder.POST(HttpRequest.BodyPublishers.ofString(this.credentials))
                    .build(), HttpResponse.BodyHandlers.ofString());
            assertThat(reply.statusCode()).isEqualTo(403);
            assertThat(reply.body()).contains("ACCESS_DENIED").doesNotContain(this.password);
        }
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM catchup_users WHERE email = ?",
                Integer.class, this.email)).isZero();
    }

    /** @return 격리 서버의 로컬 Origin */
    private String origin() {
        return "http://127.0.0.1:" + this.port;
    }

    /**
     * 브라우저와 같은 출처로 요청한다.
     * @param path 로컬 상대 경로
     * @param body POST 본문 또는 GET일 때 null
     * @param cookie 직전 로그인 쿠키 또는 null
     * @return JSON 응답
     * @throws IOException 서버 연결 실패
     * @throws InterruptedException 요청 대기 중 중단
     */
    private HttpResponse<String> request(String path, String body, String cookie) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(this.origin() + path));
        if (cookie != null) request.header("Cookie", cookie);
        if (body != null) {
            request.header("Content-Type", "application/json").header("Origin", this.origin())
                    .header("X-Catchup-Request", "1").POST(HttpRequest.BodyPublishers.ofString(body));
        }
        return this.client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}

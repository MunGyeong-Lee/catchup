package com.moon.catchup.controller.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import com.moon.catchup.service.auth.SocialProviderClient;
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

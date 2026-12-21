package com.moon.catchup.service.auth;

import java.net.http.HttpTimeoutException;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** 외부 제공자 대신 HTTP 대역으로 인가 주소와 코드 교환 및 프로필 응답을 확인한다. */
public class SocialProviderClientTest {
    private static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    private static final String REDIRECT = "https://example.org/callback";
    private final SocialProviderClient client = new SocialProviderClientImpl(
            "google", "test-secret", "kakao", "", "naver", "test-secret");
    private MockRestServiceServer server;

    /** 실제 외부 요청을 차단한다. */
    @BeforeEach
    public void prepareServer() {
        RestClient.Builder builder = RestClient.builder();
        this.server = MockRestServiceServer.bindTo(builder).build();
        ReflectionTestUtils.setField(this.client, "restClient", builder.build());
    }

    @Test
    public void disablesProvidersWithoutRequiredCredentials() {
        SocialProviderClient disabled = new SocialProviderClientImpl("google", "", "", "", "naver", "");
        for (SocialProvider provider : SocialProvider.values()) {
            assertThat(disabled.isConfigured(provider)).isFalse();
            assertThatThrownBy(() -> disabled.authorizationUrl(provider, REDIRECT, "state", VERIFIER))
                    .isInstanceOfSatisfying(ApiException.class,
                            error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SOCIAL_DISABLED));
        }
    }

    @ParameterizedTest
    @EnumSource(SocialProvider.class)
    public void protectsAuthorizationParameters(SocialProvider provider) {
        String url = this.client.authorizationUrl(provider, REDIRECT, "state+value", VERIFIER);
        assertThat(url).startsWith(provider.getAuthorizationEndpoint() + "?")
                .contains("client_id=" + provider.getSlug(), "state=state%2Bvalue", "response_type=code",
                        "redirect_uri=https%3A%2F%2Fexample.org%2Fcallback")
                .doesNotContain(VERIFIER, "test-secret");
        if (provider == SocialProvider.NAVER) {
            assertThat(url).doesNotContain("code_challenge");
        } else {
            assertThat(url).contains("code_challenge_method=S256",
                    "code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
        }
        if (provider == SocialProvider.GOOGLE) {
            assertThat(url).contains("scope=openid%20email%20profile");
        }
    }

    @ParameterizedTest
    @EnumSource(SocialProvider.class)
    public void exchangesCodeAndReadsProviderSubject(SocialProvider provider) {
        String body = "grant_type=authorization_code&client_id=" + provider.getSlug()
                + (provider == SocialProvider.KAKAO ? "" : "&client_secret=test-secret")
                + "&redirect_uri=https%3A%2F%2Fexample.org%2Fcallback&code=a%2Bb"
                + (provider == SocialProvider.NAVER ? "&state=state" : "&code_verifier=" + VERIFIER);
        this.server.expect(requestTo(provider.getTokenEndpoint())).andExpect(method(HttpMethod.POST))
                .andExpect(content().string(body))
                .andRespond(withSuccess("{\"access_token\":\"test-token\"}", MediaType.APPLICATION_JSON));
        String profile = switch (provider) {
            case GOOGLE -> """
                    {"sub":"123","email_verified":true,"email":"test@example.org",
                     "name":"달","picture":"https://lh3.googleusercontent.com/avatar"}
                    """;
            case KAKAO -> """
                    {"id":123,"kakao_account":{"email":"unverified@example.org",
                     "profile":{"nickname":"달","profile_image_url":"http://k.kakaocdn.net/avatar"}}}
                    """;
            case NAVER -> """
                    {"resultcode":"00","response":{"id":"123","nickname":"달",
                     "profile_image":"https://ssl.pstatic.net/avatar"}}
                    """;
        };
        this.server.expect(requestTo(provider.getProfileEndpoint())).andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
                .andRespond(withSuccess(profile, MediaType.APPLICATION_JSON));
        SocialProfileVo result = this.client.exchange(provider, REDIRECT, "state", VERIFIER, "a+b");
        assertThat(result.getName()).isEqualTo("달");
        assertThat(result.getProfileImageUrl()).startsWith("https://").endsWith("/avatar");
        assertThat(result.getSubject()).isEqualTo("123");
        assertThat(result.getEmail()).isEqualTo(provider == SocialProvider.GOOGLE ? "test@example.org" : null);
        this.server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"error\":\"test-secret\"}", "{\"access_token\":123}", "invalid"})
    public void rejectsMalformedTokenWithoutLeakingResponse(String response) {
        this.server.expect(requestTo(SocialProvider.GOOGLE.getTokenEndpoint()))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
        this.assertRejected(SocialProvider.GOOGLE);
    }

    @ParameterizedTest
    @EnumSource(SocialProvider.class)
    public void rejectsMissingSubjectEvenWhenEmailIsPresent(SocialProvider provider) {
        this.server.expect(requestTo(provider.getTokenEndpoint()))
                .andRespond(withSuccess("{\"access_token\":\"test-token\"}", MediaType.APPLICATION_JSON));
        this.server.expect(requestTo(provider.getProfileEndpoint()))
                .andRespond(withSuccess("{\"email\":\"test@example.org\"}", MediaType.APPLICATION_JSON));
        this.assertRejected(provider);
    }

    @Test
    public void rejectsRedirectWithValidLookingToken() {
        this.server.expect(requestTo(SocialProvider.NAVER.getTokenEndpoint()))
                .andRespond(withStatus(HttpStatus.FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"access_token\":\"test-token\"}"));
        this.assertRejected(SocialProvider.NAVER);
    }

    @Test
    public void mapsProviderTimeoutToSafeError() {
        this.server.expect(requestTo(SocialProvider.KAKAO.getTokenEndpoint()))
                .andRespond(withException(new HttpTimeoutException("test-secret")));
        this.assertRejected(SocialProvider.KAKAO);
    }

    /** 제공자 응답이나 예외 원문이 노출되지 않는지 확인한다. */
    private void assertRejected(SocialProvider provider) {
        assertThatThrownBy(() -> this.client.exchange(provider, REDIRECT, "state", VERIFIER, "code"))
                .hasNoCause().isInstanceOfSatisfying(ApiException.class,
                        error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SOCIAL_PROVIDER_ERROR));
        this.server.verify();
    }
}

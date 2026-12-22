package com.moon.catchup.service.auth;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.auth.SocialProfileVo;
import com.moon.catchup.domain.auth.SocialProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.BooleanNode;

/** 고정된 OAuth 서버에만 비밀값을 전송하고 외부 오류에서 응답 본문을 제거한다. */
@Service
public class SocialProviderClientImpl implements SocialProviderClient {
    private final Map<SocialProvider, String> clientIds;
    private final Map<SocialProvider, String> clientSecrets;
    private final RestClient restClient;

    /**
     * 제공자별 앱 설정과 리다이렉트를 따르지 않는 전용 HTTP 클라이언트를 초기화한다.
     * @param googleId Google 웹 앱 클라이언트 ID
     * @param googleSecret Google 클라이언트 시크릿
     * @param kakaoId 카카오 REST API 키
     * @param kakaoSecret 카카오 클라이언트 시크릿, 비활성화한 경우 빈 문자열
     * @param naverId 네이버 클라이언트 ID
     * @param naverSecret 네이버 클라이언트 시크릿
     */
    public SocialProviderClientImpl(
            @Value("${CATCHUP_GOOGLE_CLIENT_ID:}") String googleId,
            @Value("${CATCHUP_GOOGLE_CLIENT_SECRET:}") String googleSecret,
            @Value("${CATCHUP_KAKAO_CLIENT_ID:}") String kakaoId,
            @Value("${CATCHUP_KAKAO_CLIENT_SECRET:}") String kakaoSecret,
            @Value("${CATCHUP_NAVER_CLIENT_ID:}") String naverId,
            @Value("${CATCHUP_NAVER_CLIENT_SECRET:}") String naverSecret) {
        this.clientIds = Map.of(SocialProvider.GOOGLE, googleId, SocialProvider.KAKAO, kakaoId,
                SocialProvider.NAVER, naverId);
        this.clientSecrets = Map.of(SocialProvider.GOOGLE, googleSecret, SocialProvider.KAKAO, kakaoSecret,
                SocialProvider.NAVER, naverSecret);
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(8));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    /** 카카오는 앱 설정에서 클라이언트 시크릿을 비활성화할 수 있다. */
    @Override
    public boolean isConfigured(SocialProvider provider) {
        return !this.clientIds.get(provider).isBlank()
                && (provider == SocialProvider.KAKAO || !this.clientSecrets.get(provider).isBlank());
    }

    /** {@inheritDoc} */
    @Override
    public String authorizationUrl(SocialProvider provider, String redirectUri, String state, String verifier) {
        if (!this.isConfigured(provider)) {
            throw new ApiException(ErrorCode.SOCIAL_DISABLED);
        }
        UriComponentsBuilder url = UriComponentsBuilder.fromUriString(provider.getAuthorizationEndpoint())
                .queryParam("response_type", "code").queryParam("client_id", "{id}")
                .queryParam("redirect_uri", "{redirect}").queryParam("state", "{state}");
        if (provider == SocialProvider.GOOGLE) {
            url.queryParam("scope", "openid email profile");
        }
        if (state.startsWith("withdraw.") || state.startsWith("link.")) {
            switch (provider) {
                case GOOGLE -> url.queryParam("prompt", "select_account").queryParam("max_age", "0");
                case KAKAO -> url.queryParam("prompt", "login");
                case NAVER -> url.queryParam("auth_type", "reauthenticate");
            }
        }
        if (provider != SocialProvider.NAVER) {
            url.queryParam("code_challenge_method", "S256").queryParam("code_challenge", this.challenge(verifier));
        }
        return url.encode().buildAndExpand(this.clientIds.get(provider), redirectUri, state).toUriString();
    }

    /** PKCE 검증값으로부터 URL에 노출할 S256 챌린지만 생성한다. */
    private String challenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** {@inheritDoc} */
    @Override
    public SocialProfileVo exchange(SocialProvider provider, String redirectUri, String state, String verifier, String code) {
        if (!this.isConfigured(provider)) {
            throw new ApiException(ErrorCode.SOCIAL_DISABLED);
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", this.clientIds.get(provider));
        if (!this.clientSecrets.get(provider).isBlank()) {
            form.add("client_secret", this.clientSecrets.get(provider));
        }
        form.add("redirect_uri", redirectUri);
        form.add("code", code);
        if (provider == SocialProvider.NAVER) {
            form.add("state", state);
        } else {
            form.add("code_verifier", verifier);
        }
        try {
            JsonNode token = this.getJson(this.restClient.post().uri(provider.getTokenEndpoint())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form));
            String accessToken = this.text(token, "access_token");
            if (accessToken == null || accessToken.isBlank()) {
                throw new ApiException(ErrorCode.SOCIAL_PROVIDER_ERROR);
            }
            JsonNode profile = this.getJson(this.restClient.get().uri(provider.getProfileEndpoint())
                    .headers(headers -> headers.setBearerAuth(accessToken)));
            return this.profile(provider, profile);
        } catch (RestClientException | IllegalArgumentException exception) {
            throw new ApiException(ErrorCode.SOCIAL_PROVIDER_ERROR);
        }
    }

    /** HTTP 성공이어도 제공자가 오류를 반환하거나 JSON 객체가 없으면 인증을 거부한다. */
    private JsonNode getJson(RestClient.RequestHeadersSpec<?> request) {
        JsonNode result = request.accept(MediaType.APPLICATION_JSON).retrieve()
                .onStatus(status -> !status.is2xxSuccessful(), (sent, received) -> {
                    throw new ApiException(ErrorCode.SOCIAL_PROVIDER_ERROR);
                }).body(JsonNode.class);
        if (result == null || !result.isObject() || result.has("error")) {
            throw new ApiException(ErrorCode.SOCIAL_PROVIDER_ERROR);
        }
        return result;
    }

    /** 제공자별 계정 식별자 타입과 이메일 공개 여부를 확인한다. */
    private SocialProfileVo profile(SocialProvider provider, JsonNode profile) {
        return switch (provider) {
            case GOOGLE -> SocialProfileVo.of(this.text(profile, "sub"),
                    profile.path("email_verified").equals(BooleanNode.TRUE) ? this.text(profile, "email") : null,
                    this.text(profile, "name"), this.text(profile, "picture"));
            case KAKAO -> {
                JsonNode id = profile.path("id");
                if (!id.isIntegralNumber() || !id.canConvertToLong() || id.longValue() <= 0) {
                    throw new ApiException(ErrorCode.SOCIAL_PROVIDER_ERROR);
                }
                JsonNode account = profile.path("kakao_account");
                boolean verified = account.path("is_email_valid").equals(BooleanNode.TRUE)
                        && account.path("is_email_verified").equals(BooleanNode.TRUE);
                JsonNode details = account.path("profile");
                yield SocialProfileVo.of(Long.toString(id.longValue()), verified ? this.text(account, "email") : null,
                        this.text(details, "nickname"), this.text(details, "profile_image_url"));
            }
            case NAVER -> {
                if (!"00".equals(this.text(profile, "resultcode"))) {
                    throw new ApiException(ErrorCode.SOCIAL_PROVIDER_ERROR);
                }
                JsonNode account = profile.path("response");
                String nickname = this.text(account, "nickname");
                yield SocialProfileVo.of(this.text(account, "id"), this.text(account, "email"),
                        nickname == null || nickname.isBlank() ? this.text(account, "name") : nickname,
                        this.text(account, "profile_image"));
            }
        };
    }

    /** 응답의 문자열만 읽고 다른 타입은 누락으로 처리한다. */
    private String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }
}

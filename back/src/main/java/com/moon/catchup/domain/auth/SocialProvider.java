package com.moon.catchup.domain.auth;

import java.util.Locale;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 소셜 계정 식별자를 구분하고 인증 요청을 전송할 제공자별 주소를 고정한다. */
@Getter
@RequiredArgsConstructor
public enum SocialProvider {
    GOOGLE("https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token",
            "https://openidconnect.googleapis.com/v1/userinfo"),
    KAKAO("https://kauth.kakao.com/oauth/authorize", "https://kauth.kakao.com/oauth/token",
            "https://kapi.kakao.com/v2/user/me"),
    NAVER("https://nid.naver.com/oauth2.0/authorize", "https://nid.naver.com/oauth2.0/token",
            "https://openapi.naver.com/v1/nid/me");

    private final String authorizationEndpoint;
    private final String tokenEndpoint;
    private final String profileEndpoint;

    /** @return 콜백 경로에 사용하는 영문 소문자 제공자 이름 */
    public String getSlug() {
        return name().toLowerCase(Locale.ROOT);
    }
}

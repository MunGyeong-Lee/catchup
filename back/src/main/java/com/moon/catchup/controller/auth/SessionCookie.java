package com.moon.catchup.controller.auth;

import com.moon.catchup.common.security.SessionToken;
import org.springframework.http.ResponseCookie;

/** 일반 로그인과 소셜 로그인에 같은 세션 쿠키 정책을 적용한다. */
public final class SessionCookie {
    private SessionCookie() {
    }

    /**
     * 자바스크립트에서 읽을 수 없는 호스트 전용 쿠키를 설정한다.
     * @param token 서명된 토큰 또는 삭제할 때 빈 값
     * @param secure HTTPS 요청 여부
     * @return Set-Cookie 헤더
     */
    public static String build(String token, boolean secure) {
        return ResponseCookie.from(SessionToken.COOKIE, token).httpOnly(true).secure(secure)
                .sameSite("Strict").path("/api").maxAge(token.isEmpty() ? 0 : 3600).build().toString();
    }
}

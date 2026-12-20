package com.moon.catchup.domain.auth;

import java.time.Instant;
import java.util.UUID;

import lombok.Getter;

/** 인증 정보 원문 없이 현재 요청자와 만료 시각을 전달한다. */
@Getter
public final class UserSessionVo {
    private final UUID userId;
    private final String email;
    private final UUID sessionId;
    private final Instant expiresAt;

    /**
     * 검증을 마친 계정과 세션을 연결한다.
     * @param userId 계정 식별자
     * @param email 정규화한 이메일
     * @param sessionId 발급한 세션의 식별자
     * @param expiresAt 만료 시각
     */
    private UserSessionVo(UUID userId, String email, UUID sessionId, Instant expiresAt) {
        this.userId = userId;
        this.email = email;
        this.sessionId = sessionId;
        this.expiresAt = expiresAt;
    }

    /**
     * 신규 가입 또는 로그인 세션의 공개 계정 정보를 만든다.
     * @param userId 계정 식별자
     * @param email 계정 이메일
     * @param sessionId 세션 식별자. 가입 직후와 내부 작업은 null
     * @param expiresAt 만료 시각. 세션이 없으면 null
     * @return 요청자
     */
    public static UserSessionVo of(UUID userId, String email, UUID sessionId, Instant expiresAt) {
        return new UserSessionVo(userId, email, sessionId, expiresAt);
    }
}

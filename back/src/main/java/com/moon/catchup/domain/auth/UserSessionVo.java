package com.moon.catchup.domain.auth;

import java.time.Instant;
import java.util.UUID;

import lombok.Getter;

/** 인증 정보 원문 없이 현재 요청자와 만료 시각을 전달한다. */
@Getter
public final class UserSessionVo {
    private final UUID userId;
    private final String email;
    private final String name;
    private final String profileImageUrl;
    private final UUID sessionId;
    private final Instant expiresAt;

    /**
     * 검증을 마친 계정과 세션을 연결한다.
     * @param userId 계정 식별자
     * @param email 정규화한 이메일
     * @param name 표시 이름
     * @param profileImageUrl 프로필 사진 주소
     * @param sessionId 발급한 세션의 식별자
     * @param expiresAt 만료 시각
     */
    private UserSessionVo(UUID userId, String email, String name, String profileImageUrl, UUID sessionId, Instant expiresAt) {
        this.userId = userId;
        this.email = email;
        this.name = name;
        this.profileImageUrl = profileImageUrl;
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
        return new UserSessionVo(userId, email, null, null, sessionId, expiresAt);
    }

    /**
     * 현재 계정의 표시 정보를 세션에 반영한다.
     * @param account 회원 정보
     * @param sessionId 세션 ID 또는 가입 직후 null
     * @param expiresAt 기존 세션 만료 시각 또는 null
     * @return 계정과 세션 정보
     */
    public static UserSessionVo from(AccountEntity account, UUID sessionId, Instant expiresAt) {
        return new UserSessionVo(account.getUserId(), account.getEmail(), account.getName(),
                account.getProfileImageUrl(), sessionId, expiresAt);
    }
}

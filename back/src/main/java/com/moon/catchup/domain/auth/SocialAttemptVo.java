package com.moon.catchup.domain.auth;

import java.time.Instant;
import java.util.UUID;

import lombok.Getter;

/** 브라우저와 로그인 세션에 고정된 일회용 소셜 인증 요청을 나타낸다. */
@Getter
public final class SocialAttemptVo {
    public static final int LIFETIME_SECONDS = 300;
    private final SocialProvider provider;
    private final String redirectUri;
    private final String browserId;
    private final String verifier;
    private final UUID sessionId;
    private final UUID withdrawalLink;
    private final Instant expiresAt;

    /**
     * 인증 시작 시점의 세션과 브라우저를 고정한다.
     * @param provider 인증 제공자
     * @param redirectUri 복귀 경로
     * @param browserId 브라우저별 난수
     * @param verifier 코드 교환용 난수
     * @param withdrawalLink 탈퇴 재인증 시작 시의 연동 식별자. 로그인·연동은 null
     * @param sessionId 연동을 시작한 세션. 로그인 요청은 null
     */
    private SocialAttemptVo(SocialProvider provider, String redirectUri, String browserId, String verifier, UUID sessionId, UUID withdrawalLink) {
        this.provider = provider;
        this.redirectUri = redirectUri;
        this.browserId = browserId;
        this.verifier = verifier;
        this.sessionId = sessionId;
        this.withdrawalLink = withdrawalLink;
        this.expiresAt = Instant.now().plusSeconds(LIFETIME_SECONDS);
    }

    /**
     * 서버가 발급한 값을 하나의 인증 시도로 묶는다.
     * @param provider 인증 제공자
     * @param redirectUri 검증된 로컬 주소
     * @param browserId 브라우저별 난수
     * @param verifier 코드 교환용 난수
     * @param withdrawalLink 탈퇴 재인증 시작 시의 연동 식별자. 로그인·연동은 null
     * @param sessionId 연동 세션 또는 null
     * @return 5분간 유효한 인증 시도
     */
    public static SocialAttemptVo of(SocialProvider provider, String redirectUri, String browserId, String verifier,
                                     UUID sessionId, UUID withdrawalLink) {
        return new SocialAttemptVo(provider, redirectUri, browserId, verifier, sessionId, withdrawalLink);
    }
}

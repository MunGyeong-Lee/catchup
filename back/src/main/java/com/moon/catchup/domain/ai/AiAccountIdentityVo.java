package com.moon.catchup.domain.ai;

import java.util.Objects;
import java.util.UUID;
import lombok.Getter;

/** 인증을 시작한 로컬 사용자와 검증된 ChatGPT 계정의 등록 정보를 연결한다. */
@Getter
public final class AiAccountIdentityVo {
    private final UUID connectionId;
    private final UUID localUserId;
    private final String issuer;
    private final String subject;
    private final String clientId;

    private AiAccountIdentityVo(UUID connectionId, UUID localUserId, String issuer, String subject, String clientId) {
        this.connectionId = connectionId;
        this.localUserId = localUserId;
        this.issuer = issuer;
        this.subject = subject;
        this.clientId = clientId;
    }

    /**
     * 검증된 ID 토큰과 인증을 시작한 사용자의 식별자로 결과를 구성한다.
     *
     * @param connectionId 로컬 연결 식별자
     * @param localUserId 인증을 시작한 로컬 사용자 식별자
     * @param issuer 검증된 발급자
     * @param subject 검증된 계정 식별자
     * @param clientId 이 계정에 발급된 클라이언트 식별자
     * @return 로컬 사용자에 귀속된 등록 정보
     */
    public static AiAccountIdentityVo of(UUID connectionId, UUID localUserId, String issuer, String subject, String clientId) {
        return new AiAccountIdentityVo(
                Objects.requireNonNull(connectionId), Objects.requireNonNull(localUserId), Objects.requireNonNull(issuer),
                Objects.requireNonNull(subject), Objects.requireNonNull(clientId));
    }
}

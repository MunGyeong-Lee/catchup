package com.moon.catchup.domain.ai;

import java.util.Objects;
import java.util.UUID;
import lombok.Getter;

/** Catchup 로그인 계정 식별자와 현재 연결을 보관한다. */
@Getter
public final class AiInstallationConnectionVo {
    private final UUID localUserId;
    private final UUID connectionId;

    private AiInstallationConnectionVo(UUID localUserId, UUID connectionId) {
        this.localUserId = localUserId;
        this.connectionId = connectionId;
    }

    /**
     * 로그인 사용자와 현재 연결의 조합을 구성한다.
     *
     * @param localUserId 서버에서 인증한 Catchup 사용자 식별자
     * @param connectionId 현재 연결 식별자 또는 등록 전에는 null
     * @return 보호 파일에 저장할 설치 연결
     */
    public static AiInstallationConnectionVo of(UUID localUserId, UUID connectionId) {
        return new AiInstallationConnectionVo(Objects.requireNonNull(localUserId), connectionId);
    }
}

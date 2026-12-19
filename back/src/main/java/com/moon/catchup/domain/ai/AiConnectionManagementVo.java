package com.moon.catchup.domain.ai;

import java.util.UUID;
import lombok.Getter;

/** 현재 연결의 사용 가능 상태와 관리 작업 상태를 함께 전달한다. */
@Getter
public final class AiConnectionManagementVo {
    private final AiAccountConnectionStatus connectionStatus;
    private final AiConnectionOperationStatus operationStatus;
    private final boolean generationAvailable;
    private final boolean usageLimitReached;
    private final UUID signInId;
    private final Long signInExpiresAt;

    private AiConnectionManagementVo(AiAccountConnectionStatus connectionStatus,
            AiConnectionOperationStatus operationStatus, boolean usageLimitReached, UUID signInId, Long signInExpiresAt) {
        this.signInId = signInId;
        this.signInExpiresAt = signInExpiresAt;
        this.connectionStatus = connectionStatus;
        this.operationStatus = operationStatus;
        this.usageLimitReached = usageLimitReached;
        this.generationAvailable = connectionStatus == AiAccountConnectionStatus.READY && !this.usageLimitReached;
    }

    /**
     * 브라우저에 표시할 현재 상태를 구성한다.
     *
     * @param connectionStatus 보호 파일에 기록된 현재 연결 상태
     * @param operationStatus 관리 작업의 진행 또는 종료 상태
     * @param usageLimitReached 현재 연결에서 확인한 한도 초과 여부
     * @return 계정 식별자와 자격 정보를 포함하지 않는 상태
     */
    public static AiConnectionManagementVo of(AiAccountConnectionStatus connectionStatus,
            AiConnectionOperationStatus operationStatus, boolean usageLimitReached) {
        return new AiConnectionManagementVo(connectionStatus, operationStatus, usageLimitReached, null, null);
    }

    /**
     * 취소 가능한 인증 대기 상태를 구성한다.
     * @param connectionStatus 저장된 연결 상태
     * @param usageLimitReached 현재 연결에서 확인한 한도 초과 여부
     * @param signInId 현재 인증 시도 식별자
     * @param signInExpiresAt 콜백 만료 시각(Unix 밀리초)
     * @return 인증 대기 상태
     */
    public static AiConnectionManagementVo signingIn(AiAccountConnectionStatus connectionStatus,
            boolean usageLimitReached, UUID signInId, long signInExpiresAt) {
        return new AiConnectionManagementVo(connectionStatus, AiConnectionOperationStatus.SIGNING_IN,
                usageLimitReached, signInId, signInExpiresAt);
    }
}

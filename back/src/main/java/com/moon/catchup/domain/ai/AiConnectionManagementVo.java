package com.moon.catchup.domain.ai;

import lombok.Getter;

/** 현재 연결의 사용 가능 상태와 관리 작업 상태를 함께 전달한다. */
@Getter
public final class AiConnectionManagementVo {
    private final AiAccountConnectionStatus connectionStatus;
    private final AiConnectionOperationStatus operationStatus;
    private final boolean generationAvailable;

    private AiConnectionManagementVo(AiAccountConnectionStatus connectionStatus,
            AiConnectionOperationStatus operationStatus) {
        this.connectionStatus = connectionStatus;
        this.operationStatus = operationStatus;
        this.generationAvailable = connectionStatus == AiAccountConnectionStatus.READY;
    }

    /**
     * 브라우저에 표시할 현재 상태를 구성한다.
     *
     * @param connectionStatus 보호 파일에 기록된 현재 연결 상태
     * @param operationStatus 관리 작업의 진행 또는 종료 상태
     * @return 계정 식별자와 자격 정보를 포함하지 않는 상태
     */
    public static AiConnectionManagementVo of(AiAccountConnectionStatus connectionStatus,
            AiConnectionOperationStatus operationStatus) {
        return new AiConnectionManagementVo(connectionStatus, operationStatus);
    }
}

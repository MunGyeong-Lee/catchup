package com.moon.catchup.domain.ai;

/** 현재 백엔드 프로세스가 처리하는 연결 관리 작업의 상태다. */
public enum AiConnectionOperationStatus {
    IDLE,
    SIGNING_IN,
    DISCONNECTING,
    SUCCEEDED,
    CANCELED,
    FAILED
}

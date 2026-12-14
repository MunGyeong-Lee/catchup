package com.moon.catchup.domain.generation;

/** 생성 작업의 저장 및 조회에 사용하는 실행 상태를 나타낸다. */
public enum GenerationJobStatus {
    /** 작업이 접수되어 실행을 기다린다. */
    QUEUED,
    /** 작업을 실행하고 있다. */
    RUNNING,
    /** 초안을 생성하지 못해 작업이 끝났다. */
    FAILED,
    /** 검증된 초안을 저장하고 작업이 끝났다. */
    SUCCEEDED
}

package com.moon.catchup.domain.generation;

/** 제공자 응답이나 자격 증명 없이 저장하는 생성 작업 실패 분류를 나타낸다. */
public enum GenerationJobFailureReason {
    /** 고정한 연결을 생성에 사용할 수 없다. */
    CONNECTION_UNAVAILABLE,
    /** 생성 사용 한도에 도달했다. */
    USAGE_LIMIT_REACHED,
    /** 초안을 생성하지 못했다. */
    GENERATION_FAILED
}

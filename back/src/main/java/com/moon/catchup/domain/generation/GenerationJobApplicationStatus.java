package com.moon.catchup.domain.generation;

/** 생성에 성공한 초안의 가이드 반영 결과를 나타낸다. */
public enum GenerationJobApplicationStatus {
    /** 검증된 초안과 가이드 변경을 함께 저장했다. */
    APPLIED,
    /** 편집 충돌이 발생해 초안만 저장했다. */
    EDIT_CONFLICT
}

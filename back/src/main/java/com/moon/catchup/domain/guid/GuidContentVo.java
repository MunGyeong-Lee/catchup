package com.moon.catchup.domain.guid;

import java.util.Map;

/** 가이드 유형에 맞는 템플릿 복사본과 작성 설정을 나타낸다. */
public sealed interface GuidContentVo permits GridGuidContentVo, CoverLetterGuidContentVo {
    /**
     * 템플릿 구조와 작성 설정을 JSONB 저장 필드로 변환한다.
     *
     * @return 페이지와 작성 요소 순서가 보존된 저장 필드
     */
    public Map<String, Object> toStoredFields();
}

package com.moon.catchup.domain.source;

import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 등록 전 후보와 요청자 본인의 중복 비교용 값만 보관한다. */
@Getter
public final class SourceExtractionVo {
    private final List<Map<String, String>> candidates;
    private final List<Map<String, String>> existing;

    /** 각 목록의 순서를 고정한다. */
    private SourceExtractionVo(List<Map<String, String>> candidates, List<Map<String, String>> existing) {
        this.candidates = List.copyOf(candidates);
        this.existing = List.copyOf(existing);
    }

    /**
     * 검토 화면용 결과를 만든다.
     * @param candidates 검증한 불변 후보 목록
     * @param existing 본인 소스의 불변 비교 필드 목록
     * @return 저장되지 않은 검토 결과
     */
    public static SourceExtractionVo of(List<Map<String, String>> candidates, List<Map<String, String>> existing) {
        return new SourceExtractionVo(candidates, existing);
    }
}

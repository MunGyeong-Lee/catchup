package com.moon.catchup.domain.guid;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import lombok.Getter;

/** 검토 기준 시각과 문서 순서에 따른 작성 계획 및 선택 가능한 소재를 담는다. */
@Getter
public final class WritingPlanVo {
    private final Instant updatedAt;
    private final String flow;
    private final Map<String, Map<String, Object>> sections;
    private final Map<String, Map<String, Object>> positions;

    private WritingPlanVo(Instant updatedAt, String flow, Map<String, Map<String, Object>> sections,
                          Map<String, Map<String, Object>> positions) {
        this.updatedAt = updatedAt;
        this.flow = flow;
        this.sections = sections;
        this.positions = positions;
    }

    /**
     * 현재 문서에 대응하는 계획을 만든다.
     * @param updatedAt 기준 시각
     * @param flow 전체 흐름
     * @param sections 위치별 계획
     * @param positions 위치별 제목과 소재
     * @return 검토용 계획
     */
    public static WritingPlanVo of(Instant updatedAt, String flow, Map<String, Map<String, Object>> sections,
                                   Map<String, Map<String, Object>> positions) {
        return new WritingPlanVo(updatedAt, flow, Map.copyOf(sections),
                Collections.unmodifiableMap(new LinkedHashMap<>(positions)));
    }
}

package com.moon.catchup.domain.guid;

import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 공고 분석과 소재 추천을 담는다. */
@Getter
public final class JobAnalysisVo {
    private final Map<String, List<String>> conditions;
    private final List<JobMatchVo> matchList;

    /**
     * 분석 결과를 초기화한다.
     * @param conditions 필수 required, 우대 preferred, 직무 roles, 기술 skills
     * @param matchList 블록에 맞는 사실 소스 목록
     */
    private JobAnalysisVo(Map<String, List<String>> conditions, List<JobMatchVo> matchList) {
        this.conditions = conditions;
        this.matchList = matchList;
    }

    /**
     * 분석 결과를 만든다.
     * @param conditions 필수 required, 우대 preferred, 직무 roles, 기술 skills
     * @param matchList 블록에 맞는 사실 소스 목록
     * @return 공고 분석과 소재 추천
     */
    public static JobAnalysisVo of(Map<String, List<String>> conditions, List<JobMatchVo> matchList) {
        return new JobAnalysisVo(Map.copyOf(conditions), List.copyOf(matchList));
    }
}

package com.moon.catchup.controller.guid.dto;

import java.util.List;
import java.util.Map;

import com.moon.catchup.domain.guid.JobAnalysisVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 공고 분석과 소재 추천을 담는다. */
@Getter
@Schema(description = "공고 분석과 소재 추천")
public final class JobAnalysisResponse {
    /** 필수 required, 우대 preferred, 직무 roles, 기술 skills */
    @Schema(description = "필수 required, 우대 preferred, 직무 roles, 기술 skills")
    private final Map<String, List<String>> conditions;
    /** 블록에 맞는 사실 소스 목록 */
    @Schema(description = "블록에 맞는 사실 소스 목록")
    private final List<JobMatchResponse> matchList;

    /**
     * 분석 결과를 초기화한다.
     * @param vo 분석 결과
     */
    private JobAnalysisResponse(JobAnalysisVo vo) {
        this.conditions = vo.getConditions();
        this.matchList = vo.getMatchList().stream().map(JobMatchResponse::from).toList();
    }

    /**
     * 분석 결과를 만든다.
     * @param vo 분석 결과
     * @return 공고 분석과 소재 추천
     */
    public static JobAnalysisResponse from(JobAnalysisVo vo) {
        return new JobAnalysisResponse(vo);
    }
}

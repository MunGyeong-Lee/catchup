package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.moon.catchup.domain.guid.JobMatchVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 사실 소스와 공고 일치 근거를 담는다. */
@Getter
@Schema(description = "사실 소스와 공고 일치 근거")
public final class JobMatchResponse {
    /** 출처 식별자 */
    @Schema(description = "출처 식별자")
    private final long sourceId;
    /** 출처 이름 */
    @Schema(description = "출처 이름")
    private final String name;
    /** 공고 핵심어 일치율(%) */
    @Schema(description = "공고 핵심어 일치율(%)")
    private final int score;
    /** 출처와 공고에 공통으로 등장한 핵심어 */
    @Schema(description = "출처와 공고에 공통으로 등장한 핵심어")
    private final List<String> keywordList;

    /**
     * 분석 결과를 초기화한다.
     * @param vo 분석 결과
     */
    private JobMatchResponse(JobMatchVo vo) {
        this.sourceId = vo.getSourceId();
        this.name = vo.getName();
        this.score = vo.getScore();
        this.keywordList = vo.getKeywordList();
    }

    /**
     * 분석 결과를 만든다.
     * @param vo 분석 결과
     * @return 사실 소스와 공고 일치 근거
     */
    public static JobMatchResponse from(JobMatchVo vo) {
        return new JobMatchResponse(vo);
    }
}

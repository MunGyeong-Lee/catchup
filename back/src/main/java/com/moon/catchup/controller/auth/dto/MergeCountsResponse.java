package com.moon.catchup.controller.auth.dto;

import com.moon.catchup.domain.auth.MergeCountsVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 한 계정의 자료 수를 반환한다. */
@Getter
@Schema(description = "통합 전 자료 수")
public final class MergeCountsResponse {
    @Schema(description = "소스 수")
    private final long sources;
    @Schema(description = "기존 및 새 템플릿의 합계")
    private final long templates;
    @Schema(description = "기존 가이드와 새 문서의 합계")
    private final long guides;
    @Schema(description = "생성 이력 수")
    private final long jobs;

    private MergeCountsResponse(MergeCountsVo vo) {
        this.sources = vo.getSources();
        this.templates = vo.getTemplates();
        this.guides = vo.getGuides();
        this.jobs = vo.getJobs();
    }

    /** @return 계정별 자료 집계 */
    public static MergeCountsResponse from(MergeCountsVo vo) {
        return new MergeCountsResponse(vo);
    }
}

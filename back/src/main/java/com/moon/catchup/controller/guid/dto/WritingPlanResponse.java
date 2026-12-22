package com.moon.catchup.controller.guid.dto;

import java.time.Instant;
import java.util.Map;

import com.moon.catchup.domain.guid.WritingPlanVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 검토 기준 시각과 문서 순서에 따른 작성 계획 및 선택 가능한 소재를 담는다. */
@Getter
@Schema(description = "문서 작성 계획 검토 결과")
public final class WritingPlanResponse {
    @Schema(description = "검토 기준 시각")
    private final Instant updatedAt;
    @Schema(description = "전체 흐름")
    private final String flow;
    @Schema(description = "위치별 sourceIds, direction, tone, length, missing")
    private final Map<String, Map<String, Object>> sections;
    @Schema(description = "위치별 title, sources ID 및 이름, 후보별 사실 유형과 추천 근거 reasons, 기여·성과를 나눌 수 있는 sharedExperienceIds")
    private final Map<String, Map<String, Object>> positions;

    private WritingPlanResponse(WritingPlanVo plan) {
        this.updatedAt = plan.getUpdatedAt();
        this.flow = plan.getFlow();
        this.sections = plan.getSections();
        this.positions = plan.getPositions();
    }

    /**
     * 검토 결과를 응답으로 변환한다.
     * @param plan 검토용 계획
     * @return 위치와 계획 응답
     */
    public static WritingPlanResponse from(WritingPlanVo plan) {
        return new WritingPlanResponse(plan);
    }
}

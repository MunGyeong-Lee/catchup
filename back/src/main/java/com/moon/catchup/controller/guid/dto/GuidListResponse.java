package com.moon.catchup.controller.guid.dto;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.GuidEntity.GuidStatus;
import com.moon.catchup.domain.guid.GuidSummaryVo;
import com.moon.catchup.domain.guid.GuidType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 가이드 목록에 표시할 항목을 전달한다. */
@Getter
@Schema(description = "가이드 목록 항목")
public final class GuidListResponse {
    @JsonProperty("guid_id")
    @Schema(description = "가이드 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    private final long guidId;

    @JsonProperty("guid_type")
    @Schema(description = "가이드 유형", requiredMode = Schema.RequiredMode.REQUIRED)
    private final GuidType guidType;

    @Schema(description = "가이드 제목", requiredMode = Schema.RequiredMode.REQUIRED)
    private final String title;

    @Schema(description = "가이드 작성 상태", requiredMode = Schema.RequiredMode.REQUIRED)
    private final GuidStatus status;

    @JsonProperty("updated_at")
    @Schema(description = "가이드 수정 시각", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Instant updatedAt;

    /**
     * 가이드 요약으로 응답 필드를 초기화한다.
     *
     * @param vo 저장된 가이드의 요약
     */
    private GuidListResponse(GuidSummaryVo vo) {
        this.guidId = vo.getGuidId();
        this.guidType = vo.getGuidType();
        this.title = vo.getTitle();
        this.status = vo.getStatus();
        this.updatedAt = vo.getUpdatedAt();
    }

    /**
     * 가이드 요약을 목록 응답 항목으로 변환한다.
     *
     * @param vo 저장된 가이드의 요약
     * @return 가이드 목록 응답 항목
     */
    public static GuidListResponse from(GuidSummaryVo vo) {
        return new GuidListResponse(vo);
    }
}

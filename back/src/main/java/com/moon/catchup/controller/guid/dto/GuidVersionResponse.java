package com.moon.catchup.controller.guid.dto;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.GuidVersionReason;
import com.moon.catchup.domain.guid.GuidVersionSummaryVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 저장한 버전의 제목과 저장 사유를 전달한다. */
@Getter
@Schema(description = "가이드 버전 목록 항목")
public final class GuidVersionResponse {
    @JsonProperty("version_id")
    @Schema(description = "버전 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    private final long versionId;

    @Schema(description = "저장 당시 제목", requiredMode = Schema.RequiredMode.REQUIRED)
    private final String title;

    @JsonProperty("created_at")
    @Schema(description = "버전 기록 시각", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Instant createdAt;

    @Schema(description = "최초 상태, 직접 저장, AI 생성, 재생성, 이전 버전 복원", requiredMode = Schema.RequiredMode.REQUIRED)
    private final GuidVersionReason reason;

    @JsonProperty("restored_from")
    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(description = "복원한 버전 식별자. 그 외에는 null", types = {"integer", "null"})
    private final Long restoredFrom;

    /**
     * 저장한 이력의 메타데이터를 초기화한다.
     * @param vo 버전 요약
     */
    private GuidVersionResponse(GuidVersionSummaryVo vo) {
        this.versionId = vo.getVersionId();
        this.title = vo.getTitle();
        this.createdAt = vo.getCreatedAt();
        this.reason = vo.getReason();
        this.restoredFrom = vo.getRestoredFrom();
    }

    /**
     * 저장된 이력을 목록 항목으로 변환한다.
     * @param vo 버전 요약
     * @return 이력 응답
     */
    public static GuidVersionResponse from(GuidVersionSummaryVo vo) {
        return new GuidVersionResponse(vo);
    }
}

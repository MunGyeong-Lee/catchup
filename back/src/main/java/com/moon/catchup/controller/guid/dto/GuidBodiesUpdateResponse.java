package com.moon.catchup.controller.guid.dto;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

/** 일괄 저장이 확정한 가이드의 수정 시각을 전달한다. */
@Getter
@AllArgsConstructor
@Schema(description = "가이드 본문 일괄 저장 응답")
public final class GuidBodiesUpdateResponse {
    /** 저장된 가이드의 최종 수정 시각 */
    @JsonProperty("updated_at")
    @Schema(description = "저장된 최종 수정 시각 (UTC ISO 8601)", type = "string", format = "date-time",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private final Instant updatedAt;
}

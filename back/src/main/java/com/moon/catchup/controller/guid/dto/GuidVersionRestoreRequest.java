package com.moon.catchup.controller.guid.dto;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 현재 가이드의 동시 수정 여부를 확인할 기준 시각을 받는다. */
@Getter
@Schema(description = "가이드 이전 버전 복원 요청")
public final class GuidVersionRestoreRequest {
    /** 현재 가이드의 마지막 조회 시각 */
    @JsonProperty("expected_updated_at")
    @JsonDeserialize(using = GuidBodiesUpdateRequest.UpdatedAtDeserializer.class)
    @Schema(description = "현재 가이드 상세 응답의 updated_at", type = "string", format = "date-time",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private Instant expectedUpdatedAt;
}

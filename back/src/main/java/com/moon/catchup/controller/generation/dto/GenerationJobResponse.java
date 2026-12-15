package com.moon.catchup.controller.generation.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

/** 접수한 작업의 식별자를 반환한다. */
@Getter
@AllArgsConstructor
@Schema(description = "생성 작업 접수 결과")
public final class GenerationJobResponse {
    /** 생성 작업 식별자 */
    @JsonProperty("job_id")
    @Schema(description = "생성 작업 UUID", requiredMode = Schema.RequiredMode.REQUIRED)
    private final UUID jobId;
}

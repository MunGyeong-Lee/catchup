package com.moon.catchup.controller.guid.dto;

import java.time.Instant;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 사용자가 검토한 계획과 기준 버전을 받는다. */
@Getter
@Schema(description = "작성 계획 전체 저장")
public class WritingPlanRequest {
    /** 검토한 문서의 수정 시각 */
    @JsonProperty
    @Schema(description = "조회한 updatedAt")
    @NotNull
    private Instant expectedUpdatedAt;

    /** 전체 전개 순서 */
    @JsonProperty
    @Schema(description = "문서 전체 흐름")
    @NotNull
    @Size(max = 500)
    private String flow;

    /** 위치별 계획 */
    @JsonProperty
    @Schema(description = "페이지번호:b블록ID 또는 페이지번호:p문단ID를 키로 사용")
    @NotNull
    private Map<String, @NotNull @Valid WritingSectionRequest> sections;
}

package com.moon.catchup.controller.generation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;

/** 대상 목록 없이 저장된 모든 작성 위치의 생성을 요청한다. */
@Getter
@Schema(description = "scope가 ALL이면 targets 키를 허용하지 않음",
        additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
public final class AllGenerationJobRequest extends GenerationJobRequest {
    /** 요청에 지정한 생성 범위 */
    @JsonProperty("scope")
    @Schema(description = "생성 범위", allowableValues = "ALL", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Pattern(regexp = "ALL")
    private String scope;
}

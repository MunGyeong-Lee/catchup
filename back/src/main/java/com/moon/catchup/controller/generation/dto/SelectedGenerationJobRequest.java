package com.moon.catchup.controller.generation.dto;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;

/** 선택한 위치의 생성을 요청한다. */
@Getter
@Schema(description = "scope가 SELECTED이면 targets 필수", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
public final class SelectedGenerationJobRequest extends GenerationJobRequest {
    /** 검토한 문서의 수정 시각 */
    @JsonProperty("expected_updated_at")
    @Schema(description = "지정하면 문서가 이 시각 이후 바뀐 경우 409로 거절")
    private Instant expectedUpdatedAt;

    /** 요청에 지정한 생성 범위 */
    @JsonProperty("scope")
    @Schema(description = "생성 범위", allowableValues = "SELECTED", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Pattern(regexp = "SELECTED")
    private String scope;

    /** 생성할 위치 목록 */
    @JsonProperty("targets")
    @ArraySchema(minItems = 1, uniqueItems = true, arraySchema = @Schema(description = "중복 없는 선택 위치 목록",
            requiredMode = Schema.RequiredMode.REQUIRED))
    @NotEmpty
    private List<@NotNull @Valid GenerationTargetRequest> targetList;

    /** 선택한 위치에서만 사용하는 답변 */
    @JsonProperty
    @Schema(description = "완료한 작업의 위치 한 곳에 대한 선택 답변")
    @Valid
    private SourceClarificationRequest clarification;
}

package com.moon.catchup.controller.generation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 필드 하나의 답변과 명시적 원본 저장 선택을 받는다. */
@Getter
@Schema(description = "값이 없는 필드의 답변")
public final class SourceAnswerRequest {
    /** 질문 필드 */
    @JsonProperty
    @Schema(description = "questions.fields에 포함된 필드명")
    @NotBlank
    private String field;

    /** 사용자가 확인한 사실 */
    @JsonProperty
    @Schema(description = "직접 입력한 사실. 연월은 YYYY-MM")
    @NotBlank
    @Size(max = 2000)
    private String value;

    /** 원본 저장에 대한 동의 */
    @JsonProperty
    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = GenerationJobRequest.PermissionDeserializer.class)
    @Schema(description = "true인 필드만 작업 접수와 함께 원본에 저장", defaultValue = "false")
    private boolean save;
}

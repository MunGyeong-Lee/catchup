package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 자기소개서 문단 한 곳의 위치와 본문을 담는다. */
@Getter
@Schema(description = "자기소개서 문단의 본문 저장 항목", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
public final class CoverLetterGuidBodyItemRequest {
    /** 1부터 시작하는 페이지 번호 */
    @JsonProperty("page_number")
    @Schema(description = "1부터 시작하는 페이지 번호", minimum = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Positive
    private Integer pageNumber;

    /** 페이지 내 자기소개서 문단 식별자 */
    @JsonProperty("paragraph_id")
    @Schema(description = "페이지 내 자기소개서 문단 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private Integer paragraphId;

    /** 빈 문자열과 공백을 보존하는 본문 */
    @JsonProperty
    @JsonDeserialize(using = GuidBodyUpdateRequest.ContentDeserializer.class)
    @Schema(description = "빈 문자열과 공백을 그대로 저장하는 본문", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private String content;
}

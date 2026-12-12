package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;

/** 자기소개서 가이드의 문단별 작성 설정을 받는다. */
@Getter
@Schema(description = "자기소개서 가이드 문단 작성 설정")
public final class CoverLetterParagraphRequest {
    /** 설정을 적용할 템플릿 문단 식별자 */
    @JsonProperty("paragraph_id")
    @Schema(description = "설정을 적용할 템플릿 문단 식별자", minimum = "1",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Positive
    private Integer paragraphId;

    /** 문단의 작성 가이드 및 주의사항 */
    @JsonProperty
    @Schema(description = "문단의 작성 가이드 및 주의사항. 작성 중에는 빈 문자열을 허용한다.",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private String guidelines;
}

package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 템플릿을 사용하지 않는 자기소개서 작성 조건을 받는다. */
@Getter
@Schema(description = "자기소개서 시작 설정")
public final class CoverLetterDraftRequest extends DocumentDraftRequest {
    /** 직접 지정한 자기소개서 문항 */
    @JsonProperty("question")
    @Schema(description = "직접 지정한 자기소개서 문항")
    private String question;

    /** 자기소개서 문항 지침 */
    @JsonProperty("guidelines")
    @Schema(description = "자기소개서 문항 지침")
    private String guidelines;

    /** 첫 문단 지침 */
    @JsonProperty("paragraph")
    @Schema(description = "첫 문단 지침")
    private String paragraph;
}

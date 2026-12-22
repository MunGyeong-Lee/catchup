package com.moon.catchup.controller.template.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.template.TemplateDocumentType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;

/** 자동 설계에 사용할 자료와 선택적인 사용자 지시를 받는다. */
@Getter
@Schema(description = "레퍼런스 기반 템플릿 제안")
public final class ReferenceTemplateRequest {
    /** 레퍼런스 식별자 목록 */
    @Schema(description = "분석을 마친 본인 레퍼런스 ID, 중복 불가", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotEmpty
    private List<@NotNull @Positive Long> references;

    /** 고정 문서 유형 */
    @JsonProperty("document_type")
    @Schema(description = "생략하면 유형 자동 추천")
    private TemplateDocumentType documentType;

    /** 사용자 작성 지침 */
    @Schema(description = "레퍼런스보다 우선할 작성 지침")
    private String rules;
}

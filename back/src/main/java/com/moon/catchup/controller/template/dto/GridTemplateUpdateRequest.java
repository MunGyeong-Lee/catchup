package com.moon.catchup.controller.template.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 그리드형 템플릿의 전체 수정 입력을 받는다. */
@Getter
@Schema(description = "그리드형 템플릿 수정 요청")
public final class GridTemplateUpdateRequest extends TemplateUpdateRequest {
    /** 교체할 그리드형 편집 구조 */
    @JsonProperty
    @Schema(description = "교체할 전체 그리드형 편집 구조", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "템플릿 구조를 입력해 주세요.")
    @Valid
    private GridTemplateStructureUpdateRequest structure;
}

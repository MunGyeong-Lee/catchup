package com.moon.catchup.controller.template.dto;

import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 그리드형 템플릿의 상세 정보와 편집 구조를 전달한다. */
@Getter
@Schema(description = "그리드형 템플릿 상세")
public final class GridTemplateResponse extends TemplateResponse {
    /** 그리드형 편집 구조 */
    @Schema(description = "그리드형 편집 구조", requiredMode = Schema.RequiredMode.REQUIRED)
    private final GridTemplateStructureResponse structure;

    /**
     * 그리드형 템플릿의 메타데이터와 편집 구조를 초기화한다.
     *
     * @param template 조회한 템플릿
     * @param structure 저장된 편집 구조
     */
    private GridTemplateResponse(TemplateVo template, GridTemplateStructureVo structure) {
        super(template);
        this.structure = GridTemplateStructureResponse.from(structure);
    }

    /**
     * 저장된 템플릿을 그리드형 상세 응답으로 변환한다.
     *
     * @param template 조회한 그리드형 템플릿
     * @param structure 저장된 편집 구조
     * @return 그리드형 상세 응답
     */
    public static GridTemplateResponse from(TemplateVo template, GridTemplateStructureVo structure) {
        return new GridTemplateResponse(template, structure);
    }
}

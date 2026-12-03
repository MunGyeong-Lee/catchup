package com.moon.catchup.controller.template.dto;

import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 문단형 템플릿의 상세 정보와 편집 구조를 전달한다. */
@Getter
@Schema(description = "문단형 템플릿 상세")
public final class ParagraphTemplateResponse extends TemplateResponse {
    /** 문단형 편집 구조 */
    @Schema(description = "문단형 편집 구조", requiredMode = Schema.RequiredMode.REQUIRED)
    private final ParagraphTemplateStructureResponse structure;

    /**
     * 문단형 템플릿의 메타데이터와 편집 구조를 초기화한다.
     *
     * @param template 조회한 템플릿
     * @param structure 저장된 편집 구조
     */
    private ParagraphTemplateResponse(TemplateVo template, ParagraphTemplateStructureVo structure) {
        super(template);
        this.structure = ParagraphTemplateStructureResponse.from(structure);
    }

    /**
     * 저장된 템플릿을 문단형 상세 응답으로 변환한다.
     *
     * @param template 조회한 문단형 템플릿
     * @param structure 저장된 편집 구조
     * @return 문단형 상세 응답
     */
    public static ParagraphTemplateResponse from(TemplateVo template, ParagraphTemplateStructureVo structure) {
        return new ParagraphTemplateResponse(template, structure);
    }
}

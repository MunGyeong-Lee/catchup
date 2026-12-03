package com.moon.catchup.controller.template.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.template.ParagraphTemplatePageVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 문단형 템플릿의 문항별 페이지를 전달한다. */
@Getter
@Schema(name = "ParagraphTemplateResponseStructure", description = "문단형 템플릿 구조")
public final class ParagraphTemplateStructureResponse {
    /** 문항 페이지 목록 */
    @Schema(description = "문항 페이지 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<Page> pages;

    /**
     * 저장된 문항 페이지를 순서대로 응답에 담는다.
     *
     * @param structure 저장된 템플릿 구조
     */
    private ParagraphTemplateStructureResponse(ParagraphTemplateStructureVo structure) {
        this.pages = structure.getPages().stream().map(Page::new).toList();
    }

    /**
     * 저장된 필드에서 문단형 구조 응답을 만든다.
     *
     * @param structure 저장된 템플릿 구조
     * @return 문단형 템플릿 구조
     */
    public static ParagraphTemplateStructureResponse from(ParagraphTemplateStructureVo structure) {
        return new ParagraphTemplateStructureResponse(structure);
    }

    /** 문항 식별자와 문단 순서를 전달한다. */
    @Getter
    @Schema(name = "ParagraphTemplateResponsePage")
    public static final class Page {
        /** 문항 식별자 */
        @JsonProperty("heading_id")
        @Schema(description = "문항 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
        private final int headingId;

        /** 문항에 배치된 문단 번호 목록 */
        @JsonProperty("paragraph_ids")
        @Schema(description = "문단 번호 목록", requiredMode = Schema.RequiredMode.REQUIRED)
        private final List<Integer> paragraphIds;

        /**
         * 문항 식별자와 문단 번호를 저장 순서대로 초기화한다.
         *
         * @param page 저장된 문항 페이지
         */
        private Page(ParagraphTemplatePageVo page) {
            this.headingId = page.getHeadingId();
            this.paragraphIds = page.getParagraphIds();
        }
    }
}

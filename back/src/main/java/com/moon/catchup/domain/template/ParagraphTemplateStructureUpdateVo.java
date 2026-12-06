package com.moon.catchup.domain.template;

import java.util.List;

import lombok.Getter;

/** 문단형 템플릿 수정에 사용할 전체 문항 페이지를 입력 순서대로 담는다. */
@Getter
public final class ParagraphTemplateStructureUpdateVo implements TemplateStructureUpdateVo {
    private final List<ParagraphTemplatePageUpdateVo> pages;

    /**
     * 교체할 문항 페이지 목록을 입력 순서대로 초기화한다.
     *
     * @param pageList 교체할 전체 문항 페이지 목록
     */
    private ParagraphTemplateStructureUpdateVo(List<ParagraphTemplatePageUpdateVo> pageList) {
        this.pages = pageList;
    }

    /**
     * 교체할 문항 페이지 목록으로 문단형 수정 구조를 만든다.
     *
     * @param pageList 교체할 전체 문항 페이지 목록
     * @return 문단형 템플릿 수정 구조
     */
    public static ParagraphTemplateStructureUpdateVo of(List<ParagraphTemplatePageUpdateVo> pageList) {
        return new ParagraphTemplateStructureUpdateVo(pageList);
    }
}

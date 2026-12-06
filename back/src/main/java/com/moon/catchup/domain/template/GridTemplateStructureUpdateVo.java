package com.moon.catchup.domain.template;

import java.util.List;

import lombok.Getter;

/** 그리드형 템플릿 수정에 사용할 전체 페이지를 입력 순서대로 담는다. */
@Getter
public final class GridTemplateStructureUpdateVo implements TemplateStructureUpdateVo {
    private final List<GridTemplatePageUpdateVo> pages;

    /**
     * 교체할 페이지 목록을 입력 순서대로 초기화한다.
     *
     * @param pageList 교체할 전체 페이지 목록
     */
    private GridTemplateStructureUpdateVo(List<GridTemplatePageUpdateVo> pageList) {
        this.pages = pageList;
    }

    /**
     * 교체할 페이지 목록으로 그리드형 수정 구조를 만든다.
     *
     * @param pageList 교체할 전체 페이지 목록
     * @return 그리드형 템플릿 수정 구조
     */
    public static GridTemplateStructureUpdateVo of(List<GridTemplatePageUpdateVo> pageList) {
        return new GridTemplateStructureUpdateVo(pageList);
    }
}

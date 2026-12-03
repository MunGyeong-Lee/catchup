package com.moon.catchup.domain.template;

import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 템플릿의 페이지를 저장 순서대로 담는다. */
@Getter
public final class GridTemplateStructureVo {
    private final List<GridTemplatePageVo> pages;

    /**
     * 페이지 목록을 저장 순서대로 초기화한다.
     *
     * @param pageList 저장할 순서대로 나열한 페이지
     */
    private GridTemplateStructureVo(List<GridTemplatePageVo> pageList) {
        this.pages = pageList;
    }

    /**
     * 페이지 순서를 보존하는 템플릿 구조를 만든다.
     *
     * @param pageList 저장할 순서대로 나열한 페이지
     * @return 템플릿 구조
     */
    public static GridTemplateStructureVo of(List<GridTemplatePageVo> pageList) {
        return new GridTemplateStructureVo(pageList);
    }

    /**
     * 저장된 페이지 목록을 순서대로 초기화한다.
     *
     * @param fields 템플릿의 저장 필드
     */
    private GridTemplateStructureVo(Map<String, Object> fields) {
        List<?> storedPageList = (List<?>) fields.get("pages");
        this.pages = storedPageList.stream()
                .map(page -> GridTemplatePageVo.from((Map<?, ?>) page))
                .toList();
    }

    /**
     * JSONB에 저장된 그리드형 페이지를 순서대로 복원한다.
     *
     * @param fields 템플릿의 저장 필드
     * @return 저장된 편집 구조
     */
    public static GridTemplateStructureVo from(Map<String, Object> fields) {
        return new GridTemplateStructureVo(fields);
    }

    /**
     * 그리드형 편집 구조를 기존 JSONB 저장 필드로 변환한다.
     *
     * @return 페이지 순서를 보존한 편집 구조 맵
     */
    public Map<String, Object> toStoredFields() {
        return Map.of("pages", this.pages.stream().map(GridTemplatePageVo::toStoredFields).toList());
    }
}

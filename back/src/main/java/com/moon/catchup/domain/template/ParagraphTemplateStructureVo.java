package com.moon.catchup.domain.template;

import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 자기소개서의 문항별 페이지를 표시 순서대로 담는다. */
@Getter
public final class ParagraphTemplateStructureVo implements TemplateStructureVo {
    private final List<ParagraphTemplatePageVo> pages;

    /**
     * 문항에 대응하는 페이지 목록을 순서대로 담는다.
     *
     * @param pageList 문항 순서로 나열한 페이지
     */
    private ParagraphTemplateStructureVo(List<ParagraphTemplatePageVo> pageList) {
        this.pages = pageList;
    }

    /**
     * 문항에 대응하는 페이지 목록을 순서대로 담는다.
     *
     * @param pageList 문항 순서로 나열한 페이지
     * @return 자기소개서 템플릿 구조
     */
    public static ParagraphTemplateStructureVo of(List<ParagraphTemplatePageVo> pageList) {
        return new ParagraphTemplateStructureVo(pageList);
    }

    /**
     * 저장된 페이지 목록을 순서대로 초기화한다.
     *
     * @param fields 템플릿의 저장 필드
     */
    private ParagraphTemplateStructureVo(Map<String, Object> fields) {
        List<?> storedPageList = (List<?>) fields.get("pages");
        this.pages = storedPageList.stream()
                .map(page -> ParagraphTemplatePageVo.from((Map<?, ?>) page))
                .toList();
    }

    /**
     * JSONB에 저장된 문단형 문항 페이지를 순서대로 복원한다.
     *
     * @param fields 템플릿의 저장 필드
     * @return 저장된 편집 구조
     */
    public static ParagraphTemplateStructureVo from(Map<String, Object> fields) {
        return new ParagraphTemplateStructureVo(fields);
    }

    /** {@inheritDoc} */
    @Override
    public Map<String, Object> toStoredFields() {
        return Map.of("pages", this.pages.stream().map(ParagraphTemplatePageVo::toStoredFields).toList());
    }
}

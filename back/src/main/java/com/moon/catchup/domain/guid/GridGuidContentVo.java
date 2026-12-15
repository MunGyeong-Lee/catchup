package com.moon.catchup.domain.guid;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.moon.catchup.domain.template.GridTemplateStructureVo;
import lombok.Getter;

/** 그리드형 가이드의 템플릿 복사본과 페이지별 작성 설정을 담는다. */
@Getter
public final class GridGuidContentVo implements GuidContentVo {
    private final GridTemplateStructureVo templateStructure;
    private final List<GridGuidPageVo> pages;
    private final List<GuidTableVo> tables;
    private final List<GuidImageVo> images;

    /**
     * 그리드형 템플릿 복사본과 작성 설정을 초기화한다.
     *
     * @param templateStructure 복사할 그리드형 템플릿 구조
     * @param pages 페이지별 작성 설정 목록
     */
    private GridGuidContentVo(GridTemplateStructureVo templateStructure, List<GridGuidPageVo> pages) {
        this.templateStructure = templateStructure;
        this.pages = pages;
        this.tables = List.of();
        this.images = List.of();
    }

    /**
     * 그리드형 템플릿 복사본과 작성 설정을 담는 값 객체를 만든다.
     *
     * @param templateStructure 복사할 그리드형 템플릿 구조
     * @param pages 페이지별 작성 설정 목록
     * @return 초기화한 값 객체
     */
    public static GridGuidContentVo of(GridTemplateStructureVo templateStructure, List<GridGuidPageVo> pages) {
        return new GridGuidContentVo(GridTemplateStructureVo.from(Objects.requireNonNull(templateStructure, "templateStructure").toStoredFields()),
                List.copyOf(pages));
    }

    /**
     * 저장 필드로 값 객체를 초기화한다.
     *
     * @param fields JSONB에 저장한 필드
     */
    private GridGuidContentVo(Map<?, ?> fields) {
        Map<?, ?> storedStructure = (Map<?, ?>) fields.get("templateStructure");
        List<?> storedPageList = (List<?>) fields.get("pages");
        this.templateStructure = GridTemplateStructureVo.from(storedStructure);
        this.tables = GuidTableVo.restoreList(fields);
        this.images = GuidImageVo.restoreList(fields);
        this.pages = storedPageList.stream()
                .map(page -> GridGuidPageVo.from((Map<?, ?>) page))
                .toList();
    }

    /**
     * 저장 필드에서 그리드형 템플릿 복사본과 작성 설정을 복원한다.
     *
     * @param fields JSONB에 저장한 필드
     * @return 복원한 값 객체
     */
    public static GridGuidContentVo from(Map<?, ?> fields) {
        return new GridGuidContentVo(fields);
    }

    /**
     * 그리드형 템플릿 복사본과 작성 설정을 JSONB 저장 필드로 변환한다.
     *
     * @return 작성 설정의 저장 필드
     */
    @Override
    public Map<String, Object> toStoredFields() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("templateStructure", this.templateStructure.toStoredFields());
        fields.put("pages", this.pages.stream().map(GridGuidPageVo::toStoredFields).toList());
        if (!this.tables.isEmpty()) {
            fields.put("tables", this.tables.stream().map(GuidTableVo::toStoredFields).toList());
        }
        if (!this.images.isEmpty()) {
            fields.put("images", this.images.stream().map(GuidImageVo::toStoredFields).toList());
        }
        return Map.copyOf(fields);
    }
}

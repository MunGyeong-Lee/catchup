package com.moon.catchup.domain.guid;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import lombok.Getter;

/** 자기소개서 가이드의 템플릿 복사본과 페이지별 작성 설정을 담는다. */
@Getter
public final class CoverLetterGuidContentVo implements GuidContentVo {
    private final ParagraphTemplateStructureVo templateStructure;
    private final List<CoverLetterPageVo> pages;

    /**
     * 문단형 템플릿 복사본과 작성 설정을 초기화한다.
     *
     * @param templateStructure 복사할 문단형 템플릿 구조
     * @param pages 페이지별 문항 작성 설정 목록
     */
    private CoverLetterGuidContentVo(ParagraphTemplateStructureVo templateStructure,
                                     List<CoverLetterPageVo> pages) {
        this.templateStructure = templateStructure;
        this.pages = pages;
    }

    /**
     * 문단형 템플릿 복사본과 작성 설정을 담는 값 객체를 만든다.
     *
     * @param templateStructure 복사할 문단형 템플릿 구조
     * @param pages 페이지별 문항 작성 설정 목록
     * @return 초기화한 값 객체
     */
    public static CoverLetterGuidContentVo of(ParagraphTemplateStructureVo templateStructure,
                                              List<CoverLetterPageVo> pages) {
        return new CoverLetterGuidContentVo(ParagraphTemplateStructureVo.from(Objects.requireNonNull(templateStructure, "templateStructure").toStoredFields()),
                List.copyOf(pages));
    }

    /**
     * 저장 필드로 값 객체를 초기화한다.
     *
     * @param fields JSONB에 저장한 필드
     */
    private CoverLetterGuidContentVo(Map<?, ?> fields) {
        Map<?, ?> storedStructure = (Map<?, ?>) fields.get("templateStructure");
        List<?> storedPageList = (List<?>) fields.get("pages");
        this.templateStructure = ParagraphTemplateStructureVo.from(storedStructure);
        this.pages = storedPageList.stream()
                .map(page -> CoverLetterPageVo.from((Map<?, ?>) page))
                .toList();
    }

    /**
     * 저장 필드에서 문단형 템플릿 복사본과 작성 설정을 복원한다.
     *
     * @param fields JSONB에 저장한 필드
     * @return 복원한 값 객체
     */
    public static CoverLetterGuidContentVo from(Map<?, ?> fields) {
        return new CoverLetterGuidContentVo(fields);
    }

    /**
     * 문단형 템플릿 복사본과 작성 설정을 JSONB 저장 필드로 변환한다.
     *
     * @return 작성 설정의 저장 필드
     */
    @Override
    public Map<String, Object> toStoredFields() {
        return Map.of("templateStructure", this.templateStructure.toStoredFields(),
                "pages", this.pages.stream().map(CoverLetterPageVo::toStoredFields).toList());
    }
}

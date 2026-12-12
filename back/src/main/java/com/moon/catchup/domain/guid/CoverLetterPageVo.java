package com.moon.catchup.domain.guid;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 자기소개서 한 페이지의 문항과 문단별 작성 설정을 담는다. */
@Getter
public final class CoverLetterPageVo {
    private final int pageNumber;
    private final String question;
    private final GuidMaterialsVo materials;
    private final String guidelines;
    private final List<CoverLetterParagraphVo> paragraphs;

    /**
     * 문항과 문단별 작성 설정을 초기화한다.
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param question 문항 원문
     * @param materials 문항의 작성 소재
     * @param guidelines 문항의 작성 가이드와 주의사항
     * @param paragraphs 템플릿 순으로 나열한 문단별 설정 목록
     */
    private CoverLetterPageVo(int pageNumber,
                              String question,
                              GuidMaterialsVo materials,
                              String guidelines,
                              List<CoverLetterParagraphVo> paragraphs) {
        this.pageNumber = pageNumber;
        this.question = question;
        this.materials = materials;
        this.guidelines = guidelines;
        this.paragraphs = paragraphs;
    }

    /**
     * 문항과 문단별 작성 설정을 담는 값 객체를 만든다.
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param question 문항 원문
     * @param materials 문항의 작성 소재
     * @param guidelines 문항의 작성 가이드와 주의사항
     * @param paragraphs 템플릿 순으로 나열한 문단별 설정 목록
     * @return 초기화한 값 객체
     */
    public static CoverLetterPageVo of(int pageNumber,
                                       String question,
                                       GuidMaterialsVo materials,
                                       String guidelines,
                                       List<CoverLetterParagraphVo> paragraphs) {
        return new CoverLetterPageVo(pageNumber,
                question,
                materials,
                guidelines,
                List.copyOf(paragraphs));
    }

    /**
     * 저장 필드로 값 객체를 초기화한다.
     *
     * @param fields JSONB에 저장한 필드
     */
    private CoverLetterPageVo(Map<?, ?> fields) {
        this.pageNumber = (Integer) fields.get("pageNumber");
        this.question = (String) fields.get("question");
        Map<?, ?> storedMaterials = (Map<?, ?>) fields.get("materials");
        this.materials = storedMaterials == null ? null : GuidMaterialsVo.from(storedMaterials);
        this.guidelines = (String) fields.get("guidelines");
        List<?> storedParagraphList = (List<?>) fields.get("paragraphs");
        this.paragraphs = storedParagraphList.stream()
                .map(paragraph -> CoverLetterParagraphVo.from((Map<?, ?>) paragraph))
                .toList();
    }

    /**
     * 저장 필드에서 문항과 문단별 작성 설정을 복원한다.
     *
     * @param fields JSONB에 저장한 필드
     * @return 복원한 값 객체
     */
    public static CoverLetterPageVo from(Map<?, ?> fields) {
        return new CoverLetterPageVo(fields);
    }

    /**
     * 문항과 문단별 작성 설정을 JSONB 저장 필드로 변환한다.
     *
     * @return 작성 설정의 저장 필드
     */
    public Map<String, Object> toStoredFields() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("pageNumber", this.pageNumber);
        if (this.question != null) {
            fields.put("question", this.question);
        }
        if (this.materials != null) {
            fields.put("materials", this.materials.toStoredFields());
        }
        if (this.guidelines != null) {
            fields.put("guidelines", this.guidelines);
        }
        fields.put("paragraphs", this.paragraphs.stream().map(CoverLetterParagraphVo::toStoredFields).toList());
        return Collections.unmodifiableMap(fields);
    }
}

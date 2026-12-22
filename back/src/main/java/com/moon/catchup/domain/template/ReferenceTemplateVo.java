package com.moon.catchup.domain.template;

import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 검증한 빈 페이지와 유형 후보, 원문이 없는 전체 작성 조건을 담는다. */
@Getter
public final class ReferenceTemplateVo {
    private final List<TemplateDocumentType> candidates;
    private final List<GridTemplatePageVo> pages;
    private final Map<String, Object> global;

    /** 검증한 제안을 불변 사본으로 초기화한다.
     * @param candidates 추천 유형
     * @param pages 빈 페이지 목록
     * @param global 작성 조건과 연결 정보 */
    private ReferenceTemplateVo(List<TemplateDocumentType> candidates, List<GridTemplatePageVo> pages,
                                Map<String, Object> global) {
        this.candidates = List.copyOf(candidates);
        this.pages = List.copyOf(pages);
        this.global = Map.copyOf(global);
    }

    /**
     * 검증한 제안을 저장 전 편집용으로 묶는다.
     * @param candidates 추천 순서의 유형
     * @param pages 빈 작성 영역
     * @param global 허용된 작성 조건과 참조 ID
     * @return 독립적인 제안
     */
    public static ReferenceTemplateVo of(List<TemplateDocumentType> candidates, List<GridTemplatePageVo> pages,
                                         Map<String, Object> global) {
        return new ReferenceTemplateVo(candidates, pages, global);
    }
}

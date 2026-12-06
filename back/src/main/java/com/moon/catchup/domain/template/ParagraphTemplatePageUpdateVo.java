package com.moon.catchup.domain.template;

import java.util.List;

import lombok.Getter;

/** 문단형 페이지 수정에 사용할 소제목 식별자와 문단 식별자 목록을 담는다. */
@Getter
public final class ParagraphTemplatePageUpdateVo {
    private final int headingId;
    private final List<Integer> paragraphIds;

    /**
     * 소제목 식별자와 문단 식별자 목록을 입력 순서대로 초기화한다.
     *
     * @param headingId 소제목 자리의 식별자
     * @param paragraphIdList 표시 순서대로 나열한 문단 자리 식별자
     */
    private ParagraphTemplatePageUpdateVo(int headingId, List<Integer> paragraphIdList) {
        this.headingId = headingId;
        this.paragraphIds = paragraphIdList;
    }

    /**
     * 소제목과 문단 자리로 문단형 페이지 수정 값을 만든다.
     *
     * @param headingId 소제목 자리의 식별자
     * @param paragraphIdList 표시 순서대로 나열한 문단 자리 식별자
     * @return 문단형 페이지 수정 값
     */
    public static ParagraphTemplatePageUpdateVo of(int headingId, List<Integer> paragraphIdList) {
        return new ParagraphTemplatePageUpdateVo(headingId, paragraphIdList);
    }
}

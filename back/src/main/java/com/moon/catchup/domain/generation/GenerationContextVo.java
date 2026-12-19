package com.moon.catchup.domain.generation;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;

/**
 * 한 작성 위치의 식별자, 제목, 페이지 내 순서와 현재 본문을 담는다.
 *
 * <p>제목은 그리드 블록 제목 또는 자기소개서 페이지의 문항이다. 본문이 미저장이면 null이다.
 */
@Getter
public final class GenerationContextVo {
    private final GenerationTargetVo position;
    private final String title;
    private final int orderInPage;
    private final String content;

    /** 부분 재생성에서 선택하지 않은 자기소개서 문단에도 적용할 지침이다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final String paragraphGuidelines;

    /**
     * 저장 상태의 위치, 제목, 순서와 본문을 초기화한다.
     * @param position 저장된 작성 위치
     * @param title 저장된 제목 또는 문항
     * @param orderInPage 페이지 내 구조 순서
     * @param content 저장 문자열 또는 null
     * @param paragraphGuidelines 문단 지침 또는 null
     */
    @JsonCreator
    private GenerationContextVo(
            @JsonProperty("position") GenerationTargetVo position,
            @JsonProperty("title") String title,
            @JsonProperty("orderInPage") int orderInPage,
            @JsonProperty("content") String content,
            @JsonProperty("paragraphGuidelines") String paragraphGuidelines) {
        this.position = position;
        this.title = title;
        this.orderInPage = orderInPage;
        this.content = content;
        this.paragraphGuidelines = paragraphGuidelines;
    }

    /**
     * 저장된 작성 위치의 문맥을 만든다.
     * @param position 저장된 페이지와 작성 위치
     * @param title 저장된 제목 또는 문항
     * @param orderInPage 1부터 시작하는 페이지 내 구조 순서
     * @param content 원문 문자열 또는 미저장을 나타내는 null
     * @return 해당 작성 위치의 문맥
     */
    public static GenerationContextVo of(GenerationTargetVo position, String title, int orderInPage, String content) {
        return new GenerationContextVo(position, title, orderInPage, content, null);
    }

    /**
     * 자기소개서 문단의 현재 본문과 지침을 함께 보관한다.
     * @param position 문단 위치
     * @param question 문항
     * @param orderInPage 문항 내 순서
     * @param content 기존 본문 또는 null
     * @param paragraphGuidelines 문단 지침
     * @return 문단 문맥
     */
    public static GenerationContextVo ofParagraph(GenerationTargetVo position, String question, int orderInPage,
                                                  String content, String paragraphGuidelines) {
        return new GenerationContextVo(position, question, orderInPage, content, paragraphGuidelines);
    }
}

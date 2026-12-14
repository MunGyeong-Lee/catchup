package com.moon.catchup.domain.generation;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.EqualsAndHashCode;
import lombok.Getter;

/** 생성 대상의 페이지와 가이드 유형에 해당하는 작성 위치를 식별한다. */
@Getter
@EqualsAndHashCode
public final class GenerationTargetVo {
    private final int pageNumber;
    private final Integer blockId;
    private final Integer paragraphId;

    /**
     * 블록 또는 문단 중 한 종류의 위치를 초기화한다.
     * @param pageNumber 가이드 페이지 번호
     * @param blockId 그리드 블록 식별자 또는 null
     * @param paragraphId 자기소개서 문단 식별자 또는 null
     */
    @JsonCreator
    private GenerationTargetVo(
            @JsonProperty("pageNumber") int pageNumber,
            @JsonProperty("blockId") Integer blockId,
            @JsonProperty("paragraphId") Integer paragraphId) {
        this.pageNumber = pageNumber;
        this.blockId = blockId;
        this.paragraphId = paragraphId;
    }

    /**
     * 서비스에서 검증할 그리드 블록 위치를 만든다.
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param blockId 블록 식별자
     * @return 블록 위치
     */
    public static GenerationTargetVo ofBlock(int pageNumber, int blockId) {
        return new GenerationTargetVo(pageNumber, blockId, null);
    }

    /**
     * 서비스에서 검증할 자기소개서 문단 위치를 만든다.
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param paragraphId 문단 식별자
     * @return 문단 위치
     */
    public static GenerationTargetVo ofParagraph(int pageNumber, int paragraphId) {
        return new GenerationTargetVo(pageNumber, null, paragraphId);
    }
}

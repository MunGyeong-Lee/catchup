package com.moon.catchup.domain.generation;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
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
    /** 한 블록은 한 번만 선택할 수 있어 위치 비교에서 영역 목록은 제외한다. */
    @EqualsAndHashCode.Exclude
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private final List<String> areaIds;

    /**
     * 블록 또는 문단 중 한 종류의 위치를 초기화한다.
     * @param pageNumber 가이드 페이지 번호
     * @param blockId 그리드 블록 식별자 또는 null
     * @param paragraphId 자기소개서 문단 식별자 또는 null
     * @param areaIds 선택 영역 또는 전체를 의미하는 null
     */
    @JsonCreator
    private GenerationTargetVo(
            @JsonProperty("pageNumber") int pageNumber,
            @JsonProperty("blockId") Integer blockId,
            @JsonProperty("paragraphId") Integer paragraphId,
            @JsonProperty("areaIds") List<String> areaIds) {
        this.pageNumber = pageNumber;
        this.blockId = blockId;
        this.paragraphId = paragraphId;
        this.areaIds = areaIds == null ? List.of() : List.copyOf(areaIds);
    }

    /**
     * 서비스에서 검증할 그리드 블록 위치를 만든다.
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param blockId 블록 식별자
     * @return 블록 위치
     */
    public static GenerationTargetVo ofBlock(int pageNumber, int blockId) {
        return ofBlock(pageNumber, blockId, null);
    }

    /**
     * 포트폴리오 블록의 선택 영역을 복사한다.
     * @param pageNumber 페이지 번호
     * @param blockId 블록 식별자
     * @param areaIds 선택 영역 또는 전체를 의미하는 null
     * @return 요청 위치
     */
    public static GenerationTargetVo ofBlock(int pageNumber, int blockId, List<String> areaIds) {
        return new GenerationTargetVo(pageNumber, blockId, null, areaIds);
    }

    /**
     * 서비스에서 검증할 자기소개서 문단 위치를 만든다.
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param paragraphId 문단 식별자
     * @return 문단 위치
     */
    public static GenerationTargetVo ofParagraph(int pageNumber, int paragraphId) {
        return new GenerationTargetVo(pageNumber, null, paragraphId, null);
    }
}

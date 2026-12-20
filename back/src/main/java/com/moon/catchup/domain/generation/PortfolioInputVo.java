package com.moon.catchup.domain.generation;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;

/** 파일과 배경 이미지 없이 포트폴리오의 블록 문맥과 작성할 영역을 고정한다. */
@Getter
public final class PortfolioInputVo {
    private final String designBrief;
    private final List<UUID> referenceIdList;
    private final List<Map<String, Object>> blockList;
    private final Map<String, List<String>> targetAreas;

    /**
     * 접수한 포트폴리오 입력을 복원한다.
     * @param designBrief 문서 디자인 요청
     * @param referenceIdList 참조 파일 버전 식별자
     * @param blockList 문서 순서의 블록 문맥
     * @param targetAreas 페이지와 블록별 생성 영역
     */
    @JsonCreator
    private PortfolioInputVo(@JsonProperty("designBrief") String designBrief,
                             @JsonProperty("referenceIdList") List<UUID> referenceIdList,
                             @JsonProperty("blockList") List<Map<String, Object>> blockList,
                             @JsonProperty("targetAreas") Map<String, List<String>> targetAreas) {
        this.designBrief = designBrief;
        this.referenceIdList = List.copyOf(referenceIdList);
        this.blockList = blockList.stream().map(Map::copyOf).toList();
        this.targetAreas = Map.copyOf(targetAreas);
    }

    /**
     * 포트폴리오의 생성 설정을 복사한다.
     * @param designBrief 문서 요청
     * @param referenceIdList 첨부한 파일 목록
     * @param blockList 전체 블록 문맥
     * @param targetAreas 대상별 영역 식별자
     * @return 접수용 스냅샷
     */
    public static PortfolioInputVo of(String designBrief, List<UUID> referenceIdList,
                                      List<Map<String, Object>> blockList, Map<String, List<String>> targetAreas) {
        return new PortfolioInputVo(designBrief, referenceIdList, blockList, targetAreas);
    }

    /**
     * 페이지별로 중복될 수 있는 블록 ID를 구분한다.
     * @param position 대상 위치
     * @return 페이지와 블록 복합 키
     */
    public static String key(GenerationTargetVo position) {
        return position.getPageNumber() + ":" + position.getBlockId();
    }
}

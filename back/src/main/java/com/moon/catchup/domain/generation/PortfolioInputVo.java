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
    private final boolean allowLayoutAdjustment;
    private final boolean allowPageAddition;
    private final String designBrief;
    private final List<UUID> referenceIdList;
    private final List<Map<String, Object>> blockList;
    private final Map<String, List<String>> targetAreas;

    /**
     * 접수한 포트폴리오 입력을 복원한다.
     * @param allowLayoutAdjustment 대상 블록 이동 및 크기 변경 허용 여부
     * @param allowPageAddition 새 페이지 이동 허용 여부
     * @param designBrief 문서 디자인 요청
     * @param referenceIdList 참조 파일 버전 식별자
     * @param blockList 문서 순서의 블록 문맥
     * @param targetAreas 페이지와 블록별 생성 영역
     */
    @JsonCreator
    private PortfolioInputVo(@JsonProperty("designBrief") String designBrief,
                             @JsonProperty("referenceIdList") List<UUID> referenceIdList,
                             @JsonProperty("blockList") List<Map<String, Object>> blockList,
                             @JsonProperty("targetAreas") Map<String, List<String>> targetAreas,
                             @JsonProperty("allowLayoutAdjustment") Boolean allowLayoutAdjustment,
                             @JsonProperty("allowPageAddition") Boolean allowPageAddition) {
        this.allowLayoutAdjustment = Boolean.TRUE.equals(allowLayoutAdjustment);
        this.allowPageAddition = this.allowLayoutAdjustment && Boolean.TRUE.equals(allowPageAddition);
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
        return new PortfolioInputVo(designBrief, referenceIdList, blockList, targetAreas, false, false);
    }

    /**
     * 접수 요청에서 명시적으로 허용한 배치 변경만 고정한다.
     * @param allowPageAddition 같은 페이지에서 해결되지 않으면 새 페이지를 허용하는지 여부
     * @return 배치 변경이 허용된 자유 배치 입력
     */
    public PortfolioInputVo withLayoutAdjustment(boolean allowPageAddition) {
        return new PortfolioInputVo(this.designBrief, this.referenceIdList, this.blockList, this.targetAreas,
                true, allowPageAddition);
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

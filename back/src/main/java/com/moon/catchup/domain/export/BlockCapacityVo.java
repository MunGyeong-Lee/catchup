package com.moon.catchup.domain.export;

import java.util.List;

import lombok.Getter;

/** 블록 전체와 작성 영역별 권장량 및 실제 배치 초과 줄 수를 담는다. */
@Getter
public final class BlockCapacityVo {
    private final int current;
    private final int recommended;
    private final int overflowLines;
    private final List<AreaVo> areas;

    /**
     * 영역별 권장량을 합산한다.
     * @param current 공백 포함 작성 글자 수
     * @param overflowLines 실제로 넘친 줄 수
     * @param areaList 작성 순서의 권장량
     */
    private BlockCapacityVo(int current, int overflowLines, List<AreaVo> areaList) {
        this.current = current;
        this.recommended = areaList.stream().mapToInt(AreaVo::getRecommended).sum();
        this.overflowLines = overflowLines;
        this.areas = List.copyOf(areaList);
    }

    /**
     * 렌더러의 측정 결과를 조합한다.
     * @param current 공백 포함 글자 수
     * @param overflowLines 초과 줄 수
     * @param areaList 작성 순서의 영역
     * @return 블록별 측정 결과
     */
    public static BlockCapacityVo of(int current, int overflowLines, List<AreaVo> areaList) {
        return new BlockCapacityVo(current, overflowLines, areaList);
    }

    /** 작성 영역에 배분된 분량을 표시한다. */
    @Getter
    public static final class AreaVo {
        private final String id;
        private final int recommended;

        /**
         * 영역별 배분 결과를 초기화한다.
         * @param id 영역 식별자
         * @param recommended 권장 글자 수
         */
        private AreaVo(String id, int recommended) {
            this.id = id;
            this.recommended = recommended;
        }

        /**
         * 작성 영역의 권장량을 만든다.
         * @param id 영역 식별자
         * @param recommended 권장량
         * @return 한 영역의 배분량
         */
        public static AreaVo of(String id, int recommended) {
            return new AreaVo(id, recommended);
        }
    }
}

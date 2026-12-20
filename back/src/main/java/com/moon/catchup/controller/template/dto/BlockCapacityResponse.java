package com.moon.catchup.controller.template.dto;

import java.util.List;

import com.moon.catchup.domain.export.BlockCapacityVo;
import com.moon.catchup.domain.export.BlockCapacityVo.AreaVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 편집 중인 블록의 분량과 실제 초과 여부를 전달한다. */
@Getter
@Schema(description = "블록 및 작성 영역별 권장 분량")
public final class BlockCapacityResponse {
    @Schema(description = "공백을 포함한 현재 작성 글자 수")
    private final int current;
    @Schema(description = "고정 콘텐츠를 제외한 가용량의 85% 기준 권장량")
    private final int recommended;
    @Schema(description = "출력 경계를 넘은 줄 수. 가로 또는 장식만 넘으면 1")
    private final int overflowLines;
    @Schema(description = "작성 영역 순서의 권장량")
    private final List<Area> areas;

    /**
     * 출력 측정 결과를 응답 필드에 연결한다.
     * @param vo 측정 결과
     */
    private BlockCapacityResponse(BlockCapacityVo vo) {
        this.current = vo.getCurrent();
        this.recommended = vo.getRecommended();
        this.overflowLines = vo.getOverflowLines();
        this.areas = vo.getAreas().stream().map(Area::from).toList();
    }

    /**
     * 측정 결과를 변환한다.
     * @param vo 블록 측정 결과
     * @return 화면에 표시할 분량
     */
    public static BlockCapacityResponse from(BlockCapacityVo vo) {
        return new BlockCapacityResponse(vo);
    }

    /** 한 작성 영역의 권장량을 전달한다. */
    @Getter
    @Schema(description = "개별 작성 영역의 분량")
    public static final class Area {
        @Schema(description = "영역 식별자. 기본 본문은 body")
        private final String id;
        @Schema(description = "비율과 글꼴을 적용한 권장 글자 수")
        private final int recommended;

        /**
         * 작성 영역별 결과를 초기화한다.
         * @param vo 배분된 영역
         */
        private Area(AreaVo vo) {
            this.id = vo.getId();
            this.recommended = vo.getRecommended();
        }

        /**
         * 영역을 변환한다.
         * @param vo 영역별 배분량
         * @return 영역 응답
         */
        public static Area from(AreaVo vo) {
            return new Area(vo);
        }
    }
}

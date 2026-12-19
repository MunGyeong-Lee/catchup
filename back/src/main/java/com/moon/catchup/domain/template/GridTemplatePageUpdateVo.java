package com.moon.catchup.domain.template;

import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 그리드형 페이지 수정에 사용할 용지 방향과 블록 목록을 담는다. */
@Getter
public final class GridTemplatePageUpdateVo {
    private final TemplatePageOrientation orientation;
    private final List<GridTemplateBlockUpdateVo> blocks;
    private final Map<String, Object> design;

    /**
     * 용지 방향과 교체할 블록 목록을 초기화한다.
     *
     * @param orientation 페이지의 용지 방향
     * @param blockList 페이지에 배치할 블록 목록
     * @param design 페이지에 적용할 디자인
     */
    private GridTemplatePageUpdateVo(TemplatePageOrientation orientation, List<GridTemplateBlockUpdateVo> blockList,
                                     Map<String, Object> design) {
        this.orientation = orientation;
        this.blocks = blockList;
        this.design = design;
    }

    /**
     * 용지 방향과 블록 순서를 담은 페이지 수정 값을 만든다.
     *
     * @param orientation 페이지의 용지 방향
     * @param blockList 페이지에 배치할 블록 목록
     * @return 그리드형 페이지 수정 값
     */
    public static GridTemplatePageUpdateVo of(TemplatePageOrientation orientation,
                                              List<GridTemplateBlockUpdateVo> blockList) {
        return of(orientation, blockList, Map.of());
    }

    /**
     * 교체할 자유 배치와 그리드 구조를 함께 전달한다. 배치는 원본 블록으로 변환한 뒤 검증한다.
     * @param orientation 페이지 방향
     * @param blockList 교체할 블록 목록
     * @param design 페이지 디자인 또는 그리드만 사용할 때 null
     * @return 페이지 수정 입력
     */
    public static GridTemplatePageUpdateVo of(TemplatePageOrientation orientation,
                                              List<GridTemplateBlockUpdateVo> blockList,
                                              Map<String, Object> design) {
        return new GridTemplatePageUpdateVo(orientation, blockList, design);
    }
}

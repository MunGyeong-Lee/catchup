package com.moon.catchup.domain.template;

import java.util.List;

import lombok.Getter;

/** 그리드형 페이지 수정에 사용할 용지 방향과 블록 목록을 담는다. */
@Getter
public final class GridTemplatePageUpdateVo {
    private final TemplatePageOrientation orientation;
    private final List<GridTemplateBlockUpdateVo> blocks;

    /**
     * 용지 방향과 교체할 블록 목록을 초기화한다.
     *
     * @param orientation 페이지의 용지 방향
     * @param blockList 페이지에 배치할 블록 목록
     */
    private GridTemplatePageUpdateVo(TemplatePageOrientation orientation, List<GridTemplateBlockUpdateVo> blockList) {
        this.orientation = orientation;
        this.blocks = blockList;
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
        return new GridTemplatePageUpdateVo(orientation, blockList);
    }
}

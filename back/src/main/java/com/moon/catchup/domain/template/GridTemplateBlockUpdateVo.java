package com.moon.catchup.domain.template;

import lombok.Getter;

/** 그리드형 블록 수정에 사용할 식별자, 유형, 선택 제목과 배치를 담는다. */
@Getter
public final class GridTemplateBlockUpdateVo {
    private final int id;
    private final TemplateBlockType type;
    private final String title;
    private final GridTemplateBlockPlacementUpdateVo placement;

    /**
     * 블록의 식별자, 유형, 선택 제목과 배치를 초기화한다.
     *
     * @param id 블록 식별자
     * @param type 블록 유형
     * @param title 선택 제목
     * @param placement 블록의 위치와 범위
     */
    private GridTemplateBlockUpdateVo(int id, TemplateBlockType type, String title,
                                      GridTemplateBlockPlacementUpdateVo placement) {
        this.id = id;
        this.type = type;
        this.title = title;
        this.placement = placement;
    }

    /**
     * 식별자, 유형, 선택 제목과 배치로 블록 수정 값을 만든다.
     *
     * @param id 블록 식별자
     * @param type 블록 유형
     * @param title 선택 제목
     * @param placement 블록의 위치와 범위
     * @return 그리드형 블록 수정 값
     */
    public static GridTemplateBlockUpdateVo of(int id, TemplateBlockType type, String title,
                                               GridTemplateBlockPlacementUpdateVo placement) {
        return new GridTemplateBlockUpdateVo(id, type, title, placement);
    }
}

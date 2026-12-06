package com.moon.catchup.domain.template;

import lombok.Getter;

/** 그리드형 블록 수정에 사용할 시작 위치와 폭, 높이를 담는다. */
@Getter
public final class GridTemplateBlockPlacementUpdateVo {
    private final int row;
    private final int column;
    private final int columnSpan;
    private final int rowSpan;

    /**
     * 블록의 시작 위치와 범위를 초기화한다.
     *
     * @param row 시작 행 번호
     * @param column 시작 열 번호
     * @param columnSpan 블록이 차지하는 열 수
     * @param rowSpan 블록이 차지하는 행 수
     */
    private GridTemplateBlockPlacementUpdateVo(int row, int column, int columnSpan, int rowSpan) {
        this.row = row;
        this.column = column;
        this.columnSpan = columnSpan;
        this.rowSpan = rowSpan;
    }

    /**
     * 시작 위치와 범위로 블록 배치 수정 값을 만든다.
     *
     * @param row 시작 행 번호
     * @param column 시작 열 번호
     * @param columnSpan 블록이 차지하는 열 수
     * @param rowSpan 블록이 차지하는 행 수
     * @return 그리드형 블록 배치 수정 값
     */
    public static GridTemplateBlockPlacementUpdateVo of(int row, int column, int columnSpan, int rowSpan) {
        return new GridTemplateBlockPlacementUpdateVo(row, column, columnSpan, rowSpan);
    }
}

package com.moon.catchup.domain.export;

import com.moon.catchup.config.document.DocumentRenderingSettings;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import lombok.Getter;

/**
 * A4 용지 왼쪽 위를 기준으로 여백을 포함한 블록의 위치와 크기를 포인트 단위로 담는다.
 *
 * <p>그리드의 행과 열은 1부터 시작한다. 비어 있는 칸과 본문을 작성하지 않은 블록도
 * 자리를 차지하므로 출력 요소 수가 아니라 원본 템플릿의 전체 행 수로 높이를 나눈다.
 */
@Getter
public final class DocumentBlockBoundsVo {
    private static final int GRID_COLUMNS = 12;
    private static final float POINTS_PER_MILLIMETER = 72f / 25.4f;

    private final float left;
    private final float top;
    private final float width;
    private final float height;

    /**
     * 여백과 그리드 셀 크기로 계산한 위치와 크기를 초기화한다.
     *
     * @param left 용지 왼쪽에서 블록까지의 거리
     * @param top 용지 위에서 블록까지의 거리
     * @param width 블록 너비
     * @param height 블록 높이
     */
    private DocumentBlockBoundsVo(float left, float top, float width, float height) {
        this.left = left;
        this.top = top;
        this.width = width;
        this.height = height;
    }

    /**
     * 저장된 배치를 페이지의 작성 영역 안에 투영한다.
     *
     * @param page 출력 방향과 그리드 행 수를 가진 페이지
     * @param placement 검증된 블록의 행과 열 범위
     * @return 용지 방향을 반영한 절대 좌표와 크기
     */
    public static DocumentBlockBoundsVo of(PageVo page, GridTemplateBlockPlacementVo placement) {
        TemplatePageOrientation orientation = page.getOrientation() == null
                ? TemplatePageOrientation.PORTRAIT : page.getOrientation();
        float margin = DocumentRenderingSettings.PAGE_MARGIN_MILLIMETERS * POINTS_PER_MILLIMETER;
        float columnWidth = (orientation.getWidth() * POINTS_PER_MILLIMETER - 2 * margin) / GRID_COLUMNS;
        float rowHeight = (orientation.getHeight() * POINTS_PER_MILLIMETER - 2 * margin) / page.getGridRowCount();
        return new DocumentBlockBoundsVo(margin + (placement.getColumn() - 1) * columnWidth,
                margin + (placement.getRow() - 1) * rowHeight,
                placement.getColumnSpan() * columnWidth, placement.getRowSpan() * rowHeight);
    }
}

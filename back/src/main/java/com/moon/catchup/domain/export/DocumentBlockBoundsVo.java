package com.moon.catchup.domain.export;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import com.moon.catchup.config.document.DocumentRenderingSettings;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import lombok.Getter;

/**
 * 용지 왼쪽 위를 기준으로 PDF와 DOCX에 공통으로 적용할 포인트 단위 영역을 계산한다.
 *
 * <p>자유 배치는 작성 영역 기준의 mm 좌표를 사용한다. 기존 그리드는 빈 블록을 포함한
 * 전체 행 수와 12열을 유지하고, 디자인이 없는 기존 문서의 여백은 그대로 20mm다.
 */
@Getter
public final class DocumentBlockBoundsVo {
    private static final int GRID_COLUMNS = 12;
    public static final float POINTS_PER_MILLIMETER = 72f / 25.4f;

    private final float left;
    private final float top;
    private final float width;
    private final float height;

    /**
     * 용지 여백과 블록 배치를 반영한 영역을 초기화한다.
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
     * 자유 배치는 뒤에 있는 블록부터 출력하고 표시 순서가 같으면 원본 순서를 유지한다.
     * @param page 입력 페이지
     * @return 원본을 변경하지 않는 그리기 순서
     */
    public static List<ElementVo> drawingOrder(PageVo page) {
        if (page.getDesign().isEmpty()) {
            return page.getElements();
        }
        return page.getElements().stream()
                .sorted(Comparator.comparingDouble(element -> number(block(page, element), "zIndex", 0))).toList();
    }

    /**
     * 원본 번호로 블록의 개별 서식을 읽는다.
     * @param page 원본 페이지
     * @param element 출력 요소
     * @return 서식 또는 서식이 없으면 빈 맵
     */
    public static Map<?, ?> style(PageVo page, ElementVo element) {
        return fields(block(page, element), "style");
    }

    /**
     * 페이지 안의 블록 번호로 배치와 서식을 조회한다.
     * @param page 출력 페이지
     * @param element 페이지 안의 요소
     * @return 해당 블록 설정
     */
    public static Map<?, ?> block(PageVo page, ElementVo element) {
        return fields(fields(page.getDesign(), "blocks"), Integer.toString(element.getBlockId()));
    }

    /**
     * 중첩된 디자인 항목을 형 변환 없이 읽는다.
     * @param settings 저장 설정
     * @param name 하위 항목명
     * @return 하위 속성 또는 빈 맵
     */
    public static Map<?, ?> fields(Map<?, ?> settings, String name) {
        return settings.get(name) instanceof Map<?, ?> nested ? nested : Map.of();
    }

    /**
     * 정수 또는 소수로 저장한 디자인 수치를 읽는다.
     * @param settings 저장 설정
     * @param name 속성명
     * @param fallback 생략 시 적용할 기본값
     * @return 지정 값 또는 기본값
     */
    public static float number(Map<?, ?> settings, String name, float fallback) {
        return settings.get(name) instanceof Number value ? value.floatValue() : fallback;
    }

    /**
     * 방향별 용지 여백을 읽는다.
     * @param page 출력 페이지
     * @param side 위·오른쪽·아래·왼쪽 방향
     * @return 밀리미터 단위 여백
     */
    public static float marginMillimeters(PageVo page, String side) {
        return page.getDesign().isEmpty() ? DocumentRenderingSettings.PAGE_MARGIN_MILLIMETERS
                : number(fields(page.getDesign(), "margins"), side, 15);
    }

    /**
     * 배경과 테두리를 포함한 블록 외곽을 구한다.
     * @param page 용지 방향, 행 수, 디자인을 가진 페이지
     * @param element 그리드 또는 자유 좌표를 가진 요소
     * @return 용지 기준 외곽 좌표. 문단 흐름을 따르는 경우 null
     */
    public static DocumentBlockBoundsVo of(PageVo page, ElementVo element) {
        Map<?, ?> block = block(page, element);
        float left = marginMillimeters(page, "left");
        float top = marginMillimeters(page, "top");
        if (block.containsKey("width")) {
            return new DocumentBlockBoundsVo((left + number(block, "x", 0)) * POINTS_PER_MILLIMETER,
                    (top + number(block, "y", 0)) * POINTS_PER_MILLIMETER,
                    number(block, "width", 0) * POINTS_PER_MILLIMETER,
                    number(block, "height", 0) * POINTS_PER_MILLIMETER);
        }
        GridTemplateBlockPlacementVo placement = element.getPlacement();
        if (placement == null) {
            return null;
        }
        TemplatePageOrientation orientation = page.getOrientation() == null
                ? TemplatePageOrientation.PORTRAIT : page.getOrientation();
        float columnWidth = (orientation.getWidth() - left - marginMillimeters(page, "right")) / GRID_COLUMNS;
        float rowHeight = (orientation.getHeight() - top - marginMillimeters(page, "bottom")) / page.getGridRowCount();
        return new DocumentBlockBoundsVo((left + (placement.getColumn() - 1) * columnWidth) * POINTS_PER_MILLIMETER,
                (top + (placement.getRow() - 1) * rowHeight) * POINTS_PER_MILLIMETER,
                placement.getColumnSpan() * columnWidth * POINTS_PER_MILLIMETER,
                placement.getRowSpan() * rowHeight * POINTS_PER_MILLIMETER);
    }

    /**
     * 배경과 테두리를 건드리지 않도록 내용이 들어갈 안쪽 영역을 계산한다.
     * @param page 출력 페이지
     * @param element 내용의 기본 여백을 결정하는 요소
     * @return 내부 여백과 테두리 두께를 제외한 영역
     */
    public DocumentBlockBoundsVo contentBounds(PageVo page, ElementVo element) {
        Map<?, ?> block = block(page, element);
        if (block.isEmpty()) {
            return this;
        }
        Map<?, ?> style = fields(block, "style");
        float padding = element instanceof TextVo ? 2 : 0;
        return this.insetBounds(style, padding);
    }

    /**
     * 이미지 변환과 출력에 동일한 테두리 및 여백을 적용한다.
     * @param block 검증된 이미지 블록 디자인
     * @return 포인트 단위의 이미지 작성 영역
     */
    public static DocumentBlockBoundsVo imageArea(Map<?, ?> block) {
        return new DocumentBlockBoundsVo(0, 0, number(block, "width", 0) * POINTS_PER_MILLIMETER,
                number(block, "height", 0) * POINTS_PER_MILLIMETER).insetBounds(fields(block, "style"), 0);
    }

    /**
     * 블록 안쪽에서 실제로 사용할 수 있는 영역을 구한다.
     * @param style 블록의 테두리와 내부 여백
     * @param padding 지정하지 않은 방향의 기본 여백
     * @return 테두리와 여백을 제외한 좌표
     */
    private DocumentBlockBoundsVo insetBounds(Map<?, ?> style, float padding) {
        float start = inset(style, "left", padding);
        float before = inset(style, "top", padding);
        return new DocumentBlockBoundsVo(this.left + start, this.top + before,
                Math.max(0, this.width - start - inset(style, "right", padding)),
                Math.max(0, this.height - before - inset(style, "bottom", padding)));
    }

    /**
     * 한 면의 테두리와 내부 여백을 포인트로 합한다.
     * @param style 블록 서식
     * @param side 해당 면
     * @param padding 기본 내부 여백(mm)
     * @return 내용까지의 거리
     */
    private static float inset(Map<?, ?> style, String side, float padding) {
        Map<?, ?> border = fields(fields(style, "borders"), side);
        float stroke = "NONE".equals(border.get("style")) ? 0 : number(border, "width", 0);
        return stroke + number(fields(style, "padding"), side, padding) * POINTS_PER_MILLIMETER;
    }
}

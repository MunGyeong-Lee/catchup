package com.moon.catchup.domain.template;

import java.util.List;
import java.util.Map;

import lombok.Getter;

/** A4 용지의 방향과 그리드에 배치한 블록 목록을 담는다. */
@Getter
public final class GridTemplatePageVo {
    private final TemplatePageOrientation orientation;
    private final List<GridTemplateBlockVo> blocks;

    /**
     * 용지 방향과 블록 목록을 초기화한다.
     *
     * @param orientation 용지 방향. 생략하면 세로
     * @param blockList 페이지에 배치한 블록 목록
     */
    private GridTemplatePageVo(TemplatePageOrientation orientation, List<GridTemplateBlockVo> blockList) {
        this.orientation = orientation == null ? TemplatePageOrientation.PORTRAIT : orientation;
        this.blocks = blockList;
    }

    /**
     * A4 페이지를 만들고 블록 순서를 보존한다.
     *
     * @param orientation 용지 방향. 생략하면 세로
     * @param blockList 페이지에 배치한 블록 목록
     * @return 템플릿 페이지
     */
    public static GridTemplatePageVo of(TemplatePageOrientation orientation, List<GridTemplateBlockVo> blockList) {
        return new GridTemplatePageVo(orientation, blockList);
    }

    /**
     * 동일한 블록 목록을 사용하는 새 A4 페이지에 용지 방향을 적용한다.
     *
     * @param orientation 새 용지 방향. 생략하면 세로
     * @return 새 방향을 적용한 페이지
     */
    public GridTemplatePageVo withOrientation(TemplatePageOrientation orientation) {
        return new GridTemplatePageVo(orientation, this.blocks);
    }

    /**
     * 저장된 용지 방향과 블록을 초기화한다.
     *
     * @param fields 페이지의 저장 필드
     */
    private GridTemplatePageVo(Map<?, ?> fields) {
        String storedOrientation = (String) fields.get("orientation");
        this.orientation = storedOrientation == null
                ? TemplatePageOrientation.PORTRAIT : TemplatePageOrientation.valueOf(storedOrientation);
        List<?> storedBlockList = (List<?>) fields.get("blocks");
        this.blocks = storedBlockList.stream()
                .map(block -> GridTemplateBlockVo.from((Map<?, ?>) block))
                .toList();
    }

    /**
     * 저장된 페이지 방향과 블록을 읽는다.
     *
     * @param fields 페이지의 저장 필드
     * @return 저장된 그리드형 페이지
     */
    public static GridTemplatePageVo from(Map<?, ?> fields) {
        return new GridTemplatePageVo(fields);
    }

    /**
     * 페이지 방향과 블록을 저장 필드로 변환한다.
     *
     * @return 페이지의 저장 필드
     */
    public Map<String, Object> toStoredFields() {
        return Map.of("orientation", this.orientation.name(),
                "blocks", this.blocks.stream().map(GridTemplateBlockVo::toStoredFields).toList());
    }
}

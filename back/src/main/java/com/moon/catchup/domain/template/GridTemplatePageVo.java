package com.moon.catchup.domain.template;

import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import lombok.Getter;

/** A4 용지의 방향과 그리드에 배치한 블록 목록을 담는다. */
@Getter
public final class GridTemplatePageVo {
    private final TemplatePageOrientation orientation;
    private final List<GridTemplateBlockVo> blocks;
    private final Map<String, Object> design;

    /**
     * 용지 방향과 블록 목록을 초기화한다.
     *
     * @param orientation 용지 방향. 생략하면 세로
     * @param blockList 페이지에 배치한 블록 목록
     * @param design 선택적 자유 배치 및 디자인
     */
    private GridTemplatePageVo(TemplatePageOrientation orientation, List<GridTemplateBlockVo> blockList,
                               Map<?, ?> design) {
        this.orientation = orientation == null ? TemplatePageOrientation.PORTRAIT : orientation;
        this.blocks = blockList;
        this.design = GridPageDesign.validateAndCopy(design, this.orientation, this.blocks);
    }

    /**
     * A4 페이지를 만들고 블록 순서를 보존한다.
     *
     * @param orientation 용지 방향. 생략하면 세로
     * @param blockList 페이지에 배치한 블록 목록
     * @return 템플릿 페이지
     */
    public static GridTemplatePageVo of(TemplatePageOrientation orientation, List<GridTemplateBlockVo> blockList) {
        return new GridTemplatePageVo(orientation, blockList, Map.of());
    }

    /**
     * 동일한 블록 목록을 사용하는 새 A4 페이지에 용지 방향을 적용한다.
     *
     * @param orientation 새 용지 방향. 생략하면 세로
     * @return 새 방향을 적용한 페이지
     * @throws ApiException 자유 배치가 변경한 용지의 작성 영역을 벗어난 경우
     */
    public GridTemplatePageVo withOrientation(TemplatePageOrientation orientation) {
        return new GridTemplatePageVo(orientation, this.blocks, this.design);
    }

    /**
     * 블록과 용지 방향을 유지하며 여백, 자유 배치와 디자인의 불변 사본을 적용한다.
     * @param design 페이지의 디자인. null 또는 빈 객체이면 기존 그리드 배치를 적용한다.
     * @return 디자인이 적용된 새 페이지
     * @throws ApiException 블록 연결, 좌표 또는 디자인 규칙을 위반한 경우
     */
    public GridTemplatePageVo withDesign(Map<String, Object> design) {
        return new GridTemplatePageVo(this.orientation, this.blocks, design);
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
        this.design = GridPageDesign.validateAndCopy((Map<?, ?>) fields.get("design"), this.orientation, this.blocks);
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
        List<Map<String, Object>> blockList = this.blocks.stream().map(GridTemplateBlockVo::toStoredFields).toList();
        return this.design.isEmpty() ? Map.of("orientation", this.orientation.name(), "blocks", blockList)
                : Map.of("orientation", this.orientation.name(), "blocks", blockList, "design", this.design);
    }
}

package com.moon.catchup.controller.template.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateBlockType;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 그리드형 템플릿의 페이지와 블록 배치를 전달한다. */
@Getter
@Schema(name = "GridTemplateResponseStructure", description = "그리드형 템플릿 구조")
public final class GridTemplateStructureResponse {
    /** 그리드 페이지 목록 */
    @Schema(description = "그리드 페이지 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<Page> pages;

    /**
     * 저장된 페이지를 순서대로 응답에 담는다.
     *
     * @param structure 저장된 템플릿 구조
     */
    private GridTemplateStructureResponse(GridTemplateStructureVo structure) {
        this.pages = structure.getPages().stream().map(Page::new).toList();
    }

    /**
     * 저장된 필드에서 그리드형 구조 응답을 만든다.
     *
     * @param structure 저장된 템플릿 구조
     * @return 그리드형 템플릿 구조
     */
    public static GridTemplateStructureResponse from(GridTemplateStructureVo structure) {
        return new GridTemplateStructureResponse(structure);
    }

    /** 그리드 페이지의 방향과 블록을 전달한다. */
    @Getter
    @Schema(name = "GridTemplateResponsePage")
    public static final class Page {
        /** A4 용지 방향 */
        @Schema(description = "A4 용지 방향", requiredMode = Schema.RequiredMode.REQUIRED)
        private final TemplatePageOrientation orientation;

        /** 페이지 여백과 배경, 공통 서식 및 블록 식별자별 자유 배치 */
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        @Schema(description = "문단 및 구간 서식, 카드, 구분선, 사진 원본과 변환을 포함한 디자인. 기존 그리드 페이지는 생략합니다.")
        private final Map<String, Object> design;

        /** 페이지에 배치한 블록 목록 */
        @Schema(description = "페이지에 배치한 블록 목록", requiredMode = Schema.RequiredMode.REQUIRED)
        private final List<Block> blocks;

        /**
         * 저장된 용지 방향과 블록 목록을 초기화한다.
         *
         * @param page 저장된 그리드 페이지
         */
        private Page(GridTemplatePageVo page) {
            this.orientation = page.getOrientation();
            this.design = page.getDesign();
            this.blocks = page.getBlocks().stream().map(Block::new).toList();
        }
    }

    /** 그리드 블록의 식별자, 유형, 제목과 배치를 전달한다. */
    @Getter
    @Schema(name = "GridTemplateResponseBlock")
    public static final class Block {
        /** 블록 식별자 */
        @Schema(description = "블록 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
        private final int id;

        /** 블록 유형 */
        @Schema(description = "블록 유형", requiredMode = Schema.RequiredMode.REQUIRED)
        private final TemplateBlockType type;

        /** 블록의 선택 제목 */
        @Schema(description = "블록의 선택 제목")
        private final String title;

        /** 블록의 시작 위치와 범위 */
        @Schema(description = "블록의 시작 위치와 범위", requiredMode = Schema.RequiredMode.REQUIRED)
        private final Placement placement;

        /**
         * 저장된 블록 식별자, 유형, 선택 제목과 배치를 초기화한다.
         *
         * @param block 저장된 그리드 블록
         */
        private Block(GridTemplateBlockVo block) {
            this.id = block.getId();
            this.type = block.getType();
            this.title = block.getTitle();
            this.placement = new Placement(block.getPlacement());
        }
    }

    /** 블록이 차지하는 그리드 위치와 범위를 전달한다. */
    @Getter
    @Schema(name = "GridTemplateResponsePlacement")
    public static final class Placement {
        /** 1부터 시작하는 행 번호 */
        @Schema(description = "시작 행 번호", requiredMode = Schema.RequiredMode.REQUIRED)
        private final int row;

        /** 1부터 시작하는 열 번호 */
        @Schema(description = "시작 열 번호", requiredMode = Schema.RequiredMode.REQUIRED)
        private final int column;

        /** 블록이 차지하는 열 수 */
        @JsonProperty("column_span")
        @Schema(description = "블록이 차지하는 열 수", requiredMode = Schema.RequiredMode.REQUIRED)
        private final int columnSpan;

        /** 블록이 차지하는 행 수. 행 범위 도입 전 저장값은 한 행이다. */
        @JsonProperty("row_span")
        @Schema(description = "블록이 차지하는 행 수", requiredMode = Schema.RequiredMode.REQUIRED)
        private final int rowSpan;

        /**
         * 저장된 블록의 위치와 크기를 초기화한다.
         *
         * @param placement 저장된 그리드 배치
         */
        private Placement(GridTemplateBlockPlacementVo placement) {
            this.row = placement.getRow();
            this.column = placement.getColumn();
            this.columnSpan = placement.getColumnSpan();
            this.rowSpan = placement.getRowSpan();
        }
    }
}

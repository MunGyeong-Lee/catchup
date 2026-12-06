package com.moon.catchup.domain.template;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/** 그리드형 수정 입력의 페이지 순서와 블록 값이 보존되는지 확인한다. */
public class GridTemplateStructureUpdateVoTest {
    /** 여러 방향의 페이지와 블록 식별자, 유형, 선택 제목 및 배치를 그대로 담는다. */
    @Test
    public void preservesPageAndBlockOrderAndValues() {
        GridTemplateBlockPlacementUpdateVo textPlacement = GridTemplateBlockPlacementUpdateVo.of(2, 5, 8, 3);
        GridTemplateBlockUpdateVo text = GridTemplateBlockUpdateVo.of(7, TemplateBlockType.TEXT, "경력", textPlacement);
        GridTemplateBlockUpdateVo photo = GridTemplateBlockUpdateVo.of(2, TemplateBlockType.IMAGE_PLACEHOLDER,
                null, GridTemplateBlockPlacementUpdateVo.of(1, 1, 4, 2));
        GridTemplateBlockUpdateVo summary = GridTemplateBlockUpdateVo.of(9, TemplateBlockType.TEXT, "요약",
                GridTemplateBlockPlacementUpdateVo.of(1, 1, 12, 1));
        List<GridTemplateBlockUpdateVo> blockList = List.of(text, photo);
        GridTemplatePageUpdateVo landscape = GridTemplatePageUpdateVo.of(TemplatePageOrientation.LANDSCAPE, blockList);
        GridTemplatePageUpdateVo portrait = GridTemplatePageUpdateVo.of(TemplatePageOrientation.PORTRAIT, List.of(summary));
        List<GridTemplatePageUpdateVo> pageList = List.of(landscape, portrait);

        GridTemplateStructureUpdateVo structure = GridTemplateStructureUpdateVo.of(pageList);

        assertThat(structure.getPages()).isSameAs(pageList).containsExactly(landscape, portrait);
        GridTemplatePageUpdateVo firstPage = structure.getPages().getFirst();
        assertThat(firstPage.getOrientation()).isEqualTo(TemplatePageOrientation.LANDSCAPE);
        assertThat(firstPage.getBlocks()).isSameAs(blockList).containsExactly(text, photo);
        GridTemplatePageUpdateVo secondPage = structure.getPages().getLast();
        assertThat(secondPage.getOrientation()).isEqualTo(TemplatePageOrientation.PORTRAIT);
        assertThat(secondPage.getBlocks()).containsExactly(summary);

        GridTemplateBlockUpdateVo firstBlock = firstPage.getBlocks().getFirst();
        assertThat(firstBlock.getId()).isEqualTo(7);
        assertThat(firstBlock.getType()).isEqualTo(TemplateBlockType.TEXT);
        assertThat(firstBlock.getTitle()).isEqualTo("경력");
        assertThat(firstBlock.getPlacement().getRow()).isEqualTo(2);
        assertThat(firstBlock.getPlacement().getColumn()).isEqualTo(5);
        assertThat(firstBlock.getPlacement().getColumnSpan()).isEqualTo(8);
        assertThat(firstBlock.getPlacement().getRowSpan()).isEqualTo(3);

        GridTemplateBlockUpdateVo secondBlock = firstPage.getBlocks().getLast();
        assertThat(secondBlock.getId()).isEqualTo(2);
        assertThat(secondBlock.getType()).isEqualTo(TemplateBlockType.IMAGE_PLACEHOLDER);
        assertThat(secondBlock.getTitle()).isNull();
    }
}

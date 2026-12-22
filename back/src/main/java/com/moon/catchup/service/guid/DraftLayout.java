package com.moon.catchup.service.guid;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.moon.catchup.controller.guid.dto.GridDraftRequest;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GridGuidPageVo;
import com.moon.catchup.domain.guid.GuidBlockVo;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateBlockType;
import com.moon.catchup.repository.source.SourceRepository;
import lombok.RequiredArgsConstructor;

/** 템플릿 없는 AI 초안의 항목과 소재를 본문이나 서식 없이 A4 작성 위치에 연결한다. */
@RequiredArgsConstructor
public final class DraftLayout {
    private final SourceRepository sourceRepository;

    /**
     * 기본 한 열을 유지하고 선택한 경우에만 두 열 또는 경험별 프로젝트 블록을 준비한다.
     * <p>기존 초안의 한 페이지 다섯 항목 단위를 유지하며 반복으로 늘어난 항목은 다음 페이지에 이어진다.
     * @param draft 소재를 배정한 단일 페이지 초안
     * @param request 사용자가 선택한 배치와 반복 조건
     * @return 블록과 작성 설정의 순서가 같은 빈 문서
     */
    public GridGuidContentVo prepare(GridGuidContentVo draft, GridDraftRequest request) {
        List<GridTemplateBlockVo> originalList = draft.getTemplateStructure().getPages().getFirst().getBlocks();
        List<GuidBlockVo> settingList = new ArrayList<>();
        List<String> titleList = new ArrayList<>();
        for (GuidBlockVo block : draft.getPages().getFirst().getBlocks()) {
            String title = originalList.get(block.getBlockId() - 1).getTitle();
            List<GuidMaterialsVo> materialList = request.isRepeatProjects() && "프로젝트".equals(title)
                    ? this.projects(block.getMaterials()) : Collections.singletonList(block.getMaterials());
            for (GuidMaterialsVo materials : materialList) {
                titleList.add(title);
                settingList.add(GuidBlockVo.of(settingList.size() + 1, materials, block.getWritingStyle(), block.getExample()));
            }
        }
        List<GridTemplatePageVo> pageList = new ArrayList<>();
        List<GridGuidPageVo> settingsList = new ArrayList<>();
        int columns = request.isTwoColumns() ? 2 : 1;
        String brief = request.getDesignBrief() == null || request.getDesignBrief().isBlank()
                ? "작성 계획과 항목별 내용을 반영해 제목과 본문을 구분하고 문서 전체 서식을 통일하세요."
                : request.getDesignBrief().strip();
        for (int start = 0; start < settingList.size(); start += 5) {
            int end = Math.min(start + 5, settingList.size());
            List<GridTemplateBlockVo> blockList = new ArrayList<>();
            Map<String, Object> layouts = new LinkedHashMap<>();
            double slotHeight = 267.0 / Math.ceilDiv(end - start, columns);
            for (int index = start; index < end; index++) {
                int row = (index - start) / columns;
                int column = (index - start) % columns;
                int id = index + 1;
                blockList.add(GridTemplateBlockVo.of(id, TemplateBlockType.TEXT, titleList.get(index),
                        GridTemplateBlockPlacementVo.of(1 + row * 3, 1 + column * 6, 12 / columns, 3)));
                layouts.put(Integer.toString(id), Map.of("mode", "AI", "x", column * 92, "y", row * slotHeight,
                        "width", columns == 1 ? 180 : 88, "height", slotHeight - 4, "zIndex", id, "content", List.of()));
            }
            pageList.add(GridTemplatePageVo.of(null, blockList).withDesign(Map.of("blocks", layouts, "margins",
                    Map.of("left", 15, "right", 15, "top", 15, "bottom", 15), "designBrief", brief)));
            settingsList.add(GridGuidPageVo.of(pageList.size(), settingList.subList(start, end)));
        }
        return GridGuidContentVo.of(GridTemplateStructureVo.of(pageList), settingsList);
    }

    /**
     * 경험만 분리하고 공고, 참고 자료, 직접 입력과 추천·제외 상태를 유지한다.
     * @param materials 선택한 프로젝트 소재
     * @return 경험이 없으면 원래 소재 하나, 있으면 경험별 소재
     */
    private List<GuidMaterialsVo> projects(GuidMaterialsVo materials) {
        if (materials == null || materials.getSourceIdList().size() < 2) return Collections.singletonList(materials);
        Set<Long> ids = this.sourceRepository.findOwnedSources(new HashSet<>(materials.getSourceIdList())).stream()
                .filter(source -> source.getType() == SourceType.EXPERIENCE).map(SourceEntity::getId).collect(Collectors.toSet());
        if (ids.size() < 2) return List.of(materials);
        List<GuidMaterialsVo> resultList = new ArrayList<>();
        for (Long projectId : materials.getSourceIdList()) {
            if (!ids.contains(projectId)) continue;
            List<Long> selectedList = materials.getSourceIdList().stream()
                    .filter(id -> !ids.contains(id) || id.equals(projectId)).toList();
            resultList.add(GuidMaterialsVo.of(selectedList, materials.getDirectInput(), materials.getCompanyId(),
                    materials.getRecommendedIds().stream().filter(selectedList::contains).toList(), materials.getExcludedIds()));
        }
        return resultList;
    }
}

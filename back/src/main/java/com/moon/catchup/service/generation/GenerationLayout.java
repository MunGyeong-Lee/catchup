package com.moon.catchup.service.generation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import com.moon.catchup.service.export.BlockCapacityService;

/** 다른 블록을 건드리지 않고 대상 블록이 들어가는 빈 직사각형을 출력 글꼴로 검사한다. */
public final class GenerationLayout {
    private final Space page;
    private final List<Space> freeList;

    /** 여백 안쪽의 밀리미터 좌표로 빈 공간을 표현한다. */
    private record Space(double left, double top, double right, double bottom) {
        private boolean contains(Space other) {
            return this.left <= other.left && this.right >= other.right
                    && this.top <= other.top && this.bottom >= other.bottom;
        }

        /** 겹친 영역을 뺀 상하좌우의 최대 직사각형을 남긴다. */
        private void subtract(Space occupied, List<Space> resultList) {
            if (occupied.right <= this.left || occupied.left >= this.right
                    || occupied.bottom <= this.top || occupied.top >= this.bottom) {
                resultList.add(this);
                return;
            }
            if (occupied.left > this.left) resultList.add(new Space(this.left, this.top, occupied.left, this.bottom));
            if (occupied.right < this.right) resultList.add(new Space(occupied.right, this.top, this.right, this.bottom));
            if (occupied.top > this.top) resultList.add(new Space(this.left, this.top, this.right, occupied.top));
            if (occupied.bottom < this.bottom) resultList.add(new Space(this.left, occupied.bottom, this.right, this.bottom));
        }
    }

    /**
     * 이미 이동한 블록 및 현재 대상만 빼고 나머지 모든 위치를 보호한다.
     * @param orientation A4 용지 방향
     * @param design 현재 페이지 디자인
     * @param occupiedList 원래 위치를 유지할 블록
     */
    public GenerationLayout(TemplatePageOrientation orientation, Map<String, Object> design,
                            List<Map<?, ?>> occupiedList) {
        Map<?, ?> margins = design.get("margins") instanceof Map<?, ?> values ? values : Map.of();
        this.page = new Space(0, 0, orientation.getWidth() - margin(margins, "left") - margin(margins, "right"),
                orientation.getHeight() - margin(margins, "top") - margin(margins, "bottom"));
        List<Space> spaces = List.of(this.page);
        for (Map<?, ?> block : occupiedList) {
            List<Space> remaining = new ArrayList<>();
            Space occupied = bounds(block);
            for (Space space : spaces) space.subtract(occupied, remaining);
            spaces = remaining.stream().distinct().filter(space -> remaining.stream()
                    .noneMatch(other -> !other.equals(space) && other.contains(space))).toList();
        }
        this.freeList = spaces;
    }

    /**
     * 같은 작업에서 이미 확정한 변경을 반영해 현재 페이지의 빈 공간을 찾는다.
     * @param page 원본 용지와 여백
     * @param blocks 현재 작업의 블록 배치
     * @param position 검사 대상
     * @param moveList 기존 페이지에서 빠질 블록 목록
     * @return 대상 외 모든 블록을 보호하는 배치 검사
     */
    public static GenerationLayout forTarget(GridTemplatePageVo page, Map<String, Object> blocks,
                                              GenerationTargetVo position, List<GenerationTargetVo> moveList) {
        List<Map<?, ?>> occupiedList = new ArrayList<>();
        blocks.forEach((id, value) -> {
            GenerationTargetVo other = GenerationTargetVo.ofBlock(position.getPageNumber(), Integer.parseInt(id));
            if (!position.equals(other) && !moveList.contains(other)) occupiedList.add((Map<?, ?>) value);
        });
        return new GenerationLayout(page.getOrientation(), page.getDesign(), occupiedList);
    }

    /**
     * 그룹과 고정 콘텐츠 또는 잠긴 작성 영역이 있는 블록은 이동하지 않는다.
     * @param block 생성 전 블록
     * @param selected 요청 영역
     * @return 블록 전체의 배치를 바꿀 수 있는지 여부
     */
    public static boolean movable(Map<String, Object> block, List<String> selected) {
        if (block.get("groupId") != null || "MANUAL".equals(block.get("mode"))) return false;
        if (PortfolioComponents.areas(block).stream().anyMatch(area -> !selected.contains(area.get("id")))) return false;
        if (block.get("content") instanceof List<?> items) {
            for (Object entry : items) {
                if (!(entry instanceof Map<?, ?> item) || !(item.get("areaId") instanceof String id)
                        || !selected.contains(id)) return false;
            }
        }
        return true;
    }

    /**
     * 원래 위치를 포함하는 공간부터 넓은 순서로 측정한다. 다른 블록과 겹치는 후보는 만들지 않는다.
     * @param block 간결화와 서식 보정이 끝난 블록
     * @param common 페이지 공통 서식
     * @param newPage 기존 페이지에서 실패한 뒤 별도로 허용된 빈 페이지를 검사하는 경우
     * @return 실제 출력이 가능한 후보 또는 null
     */
    public Map<String, Object> fit(Map<String, Object> block, Map<String, Object> common, boolean newPage) {
        Space original = bounds(block);
        List<Space> candidates = newPage ? List.of(this.page) : this.freeList.stream()
                .sorted(Comparator.comparing((Space space) -> !space.contains(original))
                        .thenComparingDouble(space -> -(space.right - space.left) * (space.bottom - space.top)))
                .toList();
        for (Space space : candidates) {
            Map<String, Object> candidate = new LinkedHashMap<>(block);
            candidate.put("x", space.left);
            candidate.put("y", space.top);
            candidate.put("width", space.right - space.left);
            candidate.put("height", space.bottom - space.top);
            if (BlockCapacityService.measure(candidate, common).getOverflowLines() == 0) return candidate;
        }
        return null;
    }

    /** @return 페이지 여백. 생략하면 출력 기본값인 15mm */
    private static double margin(Map<?, ?> margins, String side) {
        return margins.get(side) instanceof Number value ? value.doubleValue() : 15;
    }

    /** @return 검증된 블록의 실제 경계 */
    private static Space bounds(Map<?, ?> block) {
        double x = ((Number) block.get("x")).doubleValue();
        double y = ((Number) block.get("y")).doubleValue();
        return new Space(x, y, x + ((Number) block.get("width")).doubleValue(),
                y + ((Number) block.get("height")).doubleValue());
    }
}

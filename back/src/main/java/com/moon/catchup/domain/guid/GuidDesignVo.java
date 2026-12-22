package com.moon.catchup.domain.guid;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 가이드 저장과 미리보기에 동일하게 적용할 페이지 디자인 변경을 담는다. */
public final class GuidDesignVo {
    private final Map<Integer, Map<String, Object>> designs;
    private final List<GenerationTargetVo> moveList;

    /**
     * 원본 페이지 번호별 변경 사항을 초기화한다.
     * @param moveList 새 페이지로 이동할 기존 위치 목록
     * @param designs 요청한 페이지에만 적용할 디자인
     */
    private GuidDesignVo(Map<Integer, Map<String, Object>> designs, List<GenerationTargetVo> moveList) {
        this.moveList = List.copyOf(moveList);
        this.designs = designs;
    }

    /**
     * 바인딩한 페이지별 디자인을 담는다.
     * @param designs 양수 페이지 번호별 디자인. 미지정은 기존 디자인 유지
     * @return 요청 하나에만 사용되는 변경 사항
     */
    public static GuidDesignVo of(Map<Integer, Map<String, Object>> designs) {
        return new GuidDesignVo(designs == null ? Map.of() : Map.copyOf(designs), List.of());
    }

    /**
     * 가이드의 저장된 페이지 수와 블록 구성을 유지하며 변경한 페이지만 교체한다.
     * @param structure 현재 그리드 구조
     * @return 검증된 그리드 복사본
     * @throws ApiException 존재하지 않는 페이지나 블록 또는 잘못된 배치가 있는 경우
     */
    public GridTemplateStructureVo apply(GridTemplateStructureVo structure) {
        if (this.designs.isEmpty()) return structure;
        List<GridTemplatePageVo> pageList = new ArrayList<>(structure.getPages());
        this.designs.forEach((number, design) -> {
            if (number < 1 || number > pageList.size()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("designs", "페이지 번호를 확인해 주세요."));
            }
            GridTemplatePageVo page = pageList.get(number - 1);
            Map<String, Object> fields = new HashMap<>(design);
            TemplatePageOrientation orientation = page.getOrientation();
            if (fields.containsKey("orientation")) {
                try {
                    orientation = TemplatePageOrientation.valueOf(String.valueOf(fields.remove("orientation")));
                } catch (IllegalArgumentException exception) {
                    throw new ApiException(ErrorCode.INVALID_REQUEST);
                }
            }
            if (fields.isEmpty()) throw new ApiException(ErrorCode.INVALID_REQUEST);
            pageList.set(number - 1, GridTemplatePageVo.of(orientation, page.getBlocks()).withDesign(fields));
        });
        return GridTemplateStructureVo.of(pageList);
    }

    /**
     * 출력 측정을 통과한 이동을 생성 결과와 묶는다. 일반 편집과 미리보기에는 적용하지 않는다.
     * @param moveList 새 페이지로 옮길 원본 위치 순서
     * @return 같은 디자인과 생성 전용 이동 목록
     */
    public GuidDesignVo withMoves(List<GenerationTargetVo> moveList) {
        return new GuidDesignVo(this.designs, moveList);
    }

    /**
     * 기존 위치에서 본문 변경까지 마친 복사본의 블록과 설정을 새 페이지로 이동한다.
     * <p>블록 ID를 유지해 작성 설정의 b{id} 키를 보존하고 페이지 번호가 포함된 계획과 본문만 다시 연결한다.
     * @param content 생성 본문을 적용한 원본 위치 기준 콘텐츠
     * @return 이동 및 구조 검증을 마친 전체 콘텐츠
     * @throws IllegalStateException 이동할 블록을 찾을 수 없는 경우
     */
    public Map<String, Object> relocate(Map<String, Object> content) {
        if (this.moveList.isEmpty()) return content;
        JsonMapper mapper = JsonMapper.shared();
        ObjectNode copy = mapper.valueToTree(content);
        ArrayNode pages = (ArrayNode) copy.at("/templateStructure/pages");
        ArrayNode settings = (ArrayNode) copy.get("pages");
        for (GenerationTargetVo position : this.moveList) {
            int source = position.getPageNumber();
            int id = position.getBlockId();
            int destination = pages.size() + 1;
            ObjectNode page = (ObjectNode) pages.get(source - 1);
            ObjectNode design = (ObjectNode) page.get("design");
            ObjectNode layouts = (ObjectNode) design.get("blocks");
            JsonNode layout = layouts.remove(Integer.toString(id));
            JsonNode block = takeBlock((ArrayNode) page.get("blocks"), "id", id);
            ObjectNode added = pages.addObject();
            added.set("orientation", page.get("orientation"));
            added.putArray("blocks").add(block);
            ObjectNode addedDesign = added.putObject("design");
            for (String key : List.of("margins", "commonStyle", "designAnalysis", "designBrief")) {
                if (design.has(key)) addedDesign.set(key, design.get(key));
            }
            addedDesign.putObject("blocks").set(Integer.toString(id), layout);
            JsonNode sourceSettings = settings.valueStream().filter(item -> item.path("pageNumber").asInt() == source)
                    .findFirst().orElseThrow();
            ArrayNode blocks = (ArrayNode) sourceSettings.get("blocks");
            ArrayNode moved = settings.addObject().put("pageNumber", destination).putArray("blocks");
            if (blocks.valueStream().anyMatch(item -> item.path("blockId").asInt() == id)) {
                moved.add(takeBlock(blocks, "blockId", id));
            } else {
                moved.addObject().put("blockId", id);
            }
            for (JsonNode body : copy.path("bodies")) {
                if (body.path("pageNumber").asInt() == source && body.path("targetId").asInt() == id) {
                    ((ObjectNode) body).put("pageNumber", destination);
                }
            }
            String oldKey = source + ":b" + id;
            if (copy.at("/writingPlan/sections") instanceof ObjectNode sections && sections.has(oldKey)) {
                sections.set(destination + ":b" + id, sections.remove(oldKey));
            }
        }
        Map<String, Object> result = mapper.convertValue(copy, new TypeReference<>() {});
        GridGuidContentVo.from(result);
        return result;
    }

    /**
     * 원본 배열에서 대상 하나를 꺼내 복제되지 않게 한다.
     * @param blocks 구조 또는 작성 설정
     * @param field 식별자 필드
     * @param id 이동할 블록 ID
     * @return 원본에서 제거한 항목
     */
    private static JsonNode takeBlock(ArrayNode blocks, String field, int id) {
        for (int index = 0; index < blocks.size(); index++) {
            if (blocks.get(index).path(field).asInt() == id) return blocks.remove(index);
        }
        throw new IllegalStateException("Missing generated block");
    }

    /** @return 변경할 페이지가 없는지 여부 */
    public boolean isEmpty() {
        return this.designs.isEmpty();
    }
}

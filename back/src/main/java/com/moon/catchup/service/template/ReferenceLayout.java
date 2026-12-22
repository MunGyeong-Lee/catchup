package com.moon.catchup.service.template;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.ReferenceTemplateVo;
import com.moon.catchup.domain.template.TemplateBlockType;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AI 응답에서 허용 목록과 정수 좌표만 읽어 내용 없는 편집 블록을 조립한다. */
public final class ReferenceLayout {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).build();
    private static final List<String> TITLES = List.of("핵심 역량", "경력 요약", "주요 경험", "기술", "학력",
            "자격증", "프로젝트", "담당 역할", "문제 해결", "주요 성과", "지원 동기", "성장 과정", "입사 후 포부", "소개");
    private static final List<String> COLORS = List.of("#222222", "#17365D", "#146B65", "#68458A", "#934124", "#444444");
    private static final List<String> RULES = List.of("결론부터 작성", "역할과 성과 중심", "시간순으로 작성",
            "문제와 해결 과정 중심", "핵심 내용 요약");
    private static final List<String> TONES = List.of("간결한 개조식", "정중한 서술형", "간결한 서술형", "전문적인 문체");

    private ReferenceLayout() {}

    /** @return 서버가 허용하는 항목과 서식으로 제한한 ChatGPT 출력 구조 */
    public static Map<String, Object> schema() {
        Map<String, Object> number = Map.of("type", "integer");
        Map<String, Object> block = object(Map.of("id", number, "title", choice(TITLES),
                "x", number, "y", number, "width", number, "height", number));
        Map<String, Object> page = object(Map.of("orientation", choice(List.of("PORTRAIT", "LANDSCAPE")),
                "blocks", Map.of("type", "array", "items", block), "color", choice(COLORS),
                "fontSize", Map.of("type", "integer", "enum", List.of(9, 10, 11, 12, 13, 14))));
        return object(Map.of("candidates", Map.of("type", "array", "items", choice(List.of(
                        "RESUME", "CAREER_DESCRIPTION", "PORTFOLIO", "COVER_LETTER"))),
                "rules", choice(RULES), "tone", choice(TONES), "pages", Map.of("type", "array", "items", page)));
    }

    /** @param fields 필수 필드별 스키마
     * @return 추가 키를 금지하는 객체 */
    private static Map<String, Object> object(Map<String, Object> fields) {
        return Map.of("type", "object", "properties", fields, "required", List.copyOf(fields.keySet()),
                "additionalProperties", false);
    }

    /** @param values 허용 문구
     * @return 문자열 선택 스키마 */
    private static Map<String, Object> choice(List<String> values) {
        return Map.of("type", "string", "enum", values);
    }

    /**
     * 알 수 없는 키, 중복, 범위 이탈과 겹침은 제안 전체를 거절한다.
     * @param output 외부 응답
     * @param referenceList 서버에서 확인한 참조 ID
     * @param type 고정 유형 또는 null
     * @return 원문과 임의 문자열이 없는 제안
     * @throws ApiException 잘못된 제안
     */
    public static ReferenceTemplateVo read(String output, List<Long> referenceList, TemplateDocumentType type) {
        try {
            JsonNode root = JSON.readTree(output == null ? "" : output);
            require(root != null && root.isObject() && root.size() == 4 && root.path("candidates").isArray());
            List<TemplateDocumentType> candidateList = new ArrayList<>();
            for (JsonNode item : root.path("candidates")) {
                TemplateDocumentType candidate = TemplateDocumentType.valueOf(item.asString(""));
                require(!candidateList.contains(candidate));
                candidateList.add(candidate);
            }
            require(!candidateList.isEmpty() && (type == null || candidateList.getFirst() == type));
            require(root.path("pages").isArray() && root.path("pages").size() <= 10);
            List<GridTemplatePageVo> pageList = new ArrayList<>();
            int nextId = 1;
            for (JsonNode page : root.path("pages")) {
                GridTemplatePageVo checked = page(page, nextId);
                pageList.add(checked);
                nextId += checked.getBlocks().size();
            }
            require(!pageList.isEmpty());
            return ReferenceTemplateVo.of(candidateList, pageList, Map.of("references", List.copyOf(referenceList),
                    "linkOnly", true, "rules", allowed(root, "rules", RULES), "tone", allowed(root, "tone", TONES)));
        } catch (JacksonException | IllegalArgumentException | ApiException exception) {
            throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
        }
    }

    /** @param page 검증할 배치
     * @param nextId 문서 전체의 다음 블록 번호
     * @return 여백과 서식을 적용한 빈 페이지 */
    private static GridTemplatePageVo page(JsonNode page, int nextId) {
        require(page.isObject() && page.size() == 4 && page.path("blocks").isArray()
                && !page.path("blocks").isEmpty() && page.path("blocks").size() <= 12);
        TemplatePageOrientation orientation = TemplatePageOrientation.valueOf(page.path("orientation").asString(""));
        String color = allowed(page, "color", COLORS);
        int size = integer(page, "fontSize", 9, 14);
        Map<String, Object> common = Map.of("heading", Map.of("color", color, "fontSize", size + 6, "bold", true),
                "body", Map.of("fontSize", size, "color", "#222222"), "accentColor", color);
        Map<String, Object> layouts = new HashMap<>();
        List<GridTemplateBlockVo> blockList = new ArrayList<>();
        List<JsonNode> previousList = new ArrayList<>();
        for (JsonNode block : page.path("blocks")) {
            require(block.isObject() && block.size() == 6);
            int id = integer(block, "id", nextId, nextId);
            nextId++;
            int x = integer(block, "x", 0, 267);
            int y = integer(block, "y", 0, 267);
            int width = integer(block, "width", 10, orientation.getWidth() - 30 - x);
            int height = integer(block, "height", 10, orientation.getHeight() - 30 - y);
            for (JsonNode other : previousList) {
                int left = other.get("x").asInt();
                int top = other.get("y").asInt();
                require(x + width <= left || left + other.get("width").asInt() <= x
                        || y + height <= top || top + other.get("height").asInt() <= y);
            }
            previousList.add(block);
            blockList.add(GridTemplateBlockVo.of(id, TemplateBlockType.TEXT, allowed(block, "title", TITLES),
                    GridTemplateBlockPlacementVo.of(blockList.size() + 1, 1, 12, 1)));
            layouts.put(Integer.toString(id), Map.of("x", x, "y", y, "width", width, "height", height,
                    "mode", "AI", "zIndex", id, "content", List.of()));
        }
        return GridTemplatePageVo.of(orientation, blockList).withDesign(Map.of("blocks", layouts,
                "designBrief", "제안된 페이지 배치와 제목 색상 " + color + ", 본문 " + size + "pt를 유지하세요.",
                "margins", Map.of("left", 15, "right", 15, "top", 15, "bottom", 15), "commonStyle", common));
    }

    /** @param node 입력 객체
     * @param key 필드명
     * @param choices 허용 문구
     * @return 검증한 문구 */
    private static String allowed(JsonNode node, String key, List<String> choices) {
        String value = node.path(key).asString("");
        require(choices.contains(value));
        return value;
    }

    /** @param node 입력 객체
     * @param key 필드명
     * @param min 하한
     * @param max 상한
     * @return 변환 손실 없는 정수 */
    private static int integer(JsonNode node, String key, int min, int max) {
        JsonNode value = node.path(key);
        require(value.isInt() && value.asInt() >= min && value.asInt() <= max);
        return value.asInt();
    }

    /** @param valid 제안 조건 충족 여부 */
    private static void require(boolean valid) {
        if (!valid) throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
    }
}

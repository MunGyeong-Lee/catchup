package com.moon.catchup.service.generation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** AI 응답의 허용된 값만 편집 가능한 포트폴리오 요소로 변환한다. */
public final class PortfolioComponents {
    private static final Set<String> GROUP_TYPES = Set.of("COLUMNS", "TABLE", "TAGS", "TIMELINE");

    /**
     * 카드 필드를 공유하는 편집 가능한 구조인지 확인한다.
     * @param type 생성 응답의 요소 유형
     * @return 여러 항목을 담는 구조 여부
     */
    public static boolean isGroup(String type) {
        return GROUP_TYPES.contains(type);
    }

    private static final List<String> ROLES = List.of("heading", "subheading", "body");
    private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {};

    /** 정적 변환만 지원한다. */
    private PortfolioComponents() {
    }

    /**
     * 원본 이미지와 무관한 영역별 지침만 복사하고 영역이 없으면 본문 하나를 만든다.
     * @param block 저장된 블록
     * @return 블록에 선언된 영역 목록
     * @throws ApiException 영역 ID가 비어 있거나 중복된 경우
     */
    public static List<Map<String, Object>> areas(Map<?, ?> block) {
        if (!(block.get("areas") instanceof List<?> areaList) || areaList.isEmpty()) {
            return List.of(Map.of("id", "body", "name", "본문", "ratio", 1));
        }
        Set<String> ids = new HashSet<>();
        List<Map<String, Object>> resultList = new ArrayList<>();
        for (Object value : areaList) {
            if (!(value instanceof Map<?, ?> area) || !(area.get("id") instanceof String id)
                    || id.isBlank() || !ids.add(id)) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("areas", "작성 영역 ID를 확인해 주세요."));
            }
            Map<String, Object> definition = copy(area, List.of("id", "name", "ratio", "material", "guidelines",
                    "cautions", "example"));
            if (area.get("style") instanceof Map<?, ?> style) {
                definition.put("style", copy(style, List.of("fontSize", "color", "bold", "lineHeight")));
            }
            resultList.add(definition);
        }
        return resultList;
    }

    /**
     * 설계 응답의 필수 스타일과 분석을 검증한다.
     * @param json 설계 응답 원문
     * @return 허용된 공통 서식과 분석
     * @throws ApiException 필수값이 없거나 색상 또는 크기가 유효하지 않은 경우
     */
    public static Map<String, Object> plan(String json) {
        Map<String, Object> plan = JsonMapper.shared().readValue(json, OBJECT);
        Map<?, ?> style = object(plan.get("commonStyle"));
        Map<String, Object> common = new LinkedHashMap<>();
        for (String role : ROLES) {
            Map<?, ?> font = object(style.get(role));
            if (!(font.get("bold") instanceof Boolean bold)) throw invalid();
            common.put(role, Map.of("color", color(font.get("color")), "bold", bold,
                    "fontSize", number(font.get("fontSize"), 6, 72)));
        }
        for (String key : List.of("accentColor", "cardColor", "dividerColor")) common.put(key, color(style.get(key)));
        for (String key : List.of("radius", "gap")) common.put(key, number(style.get(key), 0, 297));
        if (style.containsKey("elements")) {
            List<String> elementList = new ArrayList<>();
            for (Object entry : list(style.get("elements"))) {
                String element = text(entry);
                if (!isGroup(element) && !Set.of("BULLET", "NUMBER", "DIVIDER", "METRIC_CARD").contains(element)) {
                    throw invalid();
                }
                if (!elementList.contains(element)) elementList.add(element);
            }
            common.put("elements", elementList);
        }
        return Map.of("commonStyle", common, "designAnalysis", text(plan.get("designAnalysis")));
    }

    /**
     * 선택 영역마다 한 응답만 받고 기존 영역 첫 위치에 새 컴포넌트를 넣는다.
     * @param json 블록 응답
     * @param block 고정 콘텐츠와 영역이 있는 기존 블록
     * @param selected 생성 대상 영역 ID
     * @param common 공통 디자인
     * @return 대상 외 콘텐츠를 그대로 유지한 블록
     * @throws ApiException 대상이 일치하지 않거나 지원하지 않는 컴포넌트가 있는 경우
     */
    public static Map<String, Object> replace(String json, Map<String, Object> block, List<String> selected,
                                              Map<String, Object> common) {
        Map<String, Object> result = JsonMapper.shared().readValue(json, OBJECT);
        Map<String, List<Map<String, Object>>> replacements = new LinkedHashMap<>();
        boolean requested = block.get("designRequest") instanceof String request && !request.isBlank();
        for (Object value : list(result.get("areas"))) {
            Map<?, ?> area = object(value);
            String id = text(area.get("areaId"));
            if (!selected.contains(id) || replacements.containsKey(id)) throw invalid();
            Map<?, ?> style = areaStyle(block, id);
            List<Map<String, Object>> componentList = new ArrayList<>();
            boolean divider = true;
            for (Object item : list(area.get("components"))) {
                Map<String, Object> component = component(object(item), id, common, style, requested);
                boolean nextDivider = "DIVIDER".equals(component.get("type"));
                if (divider && nextDivider) throw invalid();
                divider = nextDivider;
                componentList.add(component);
            }
            if (divider) throw invalid();
            replacements.put(id, componentList);
        }
        if (replacements.size() != selected.size()) throw invalid();
        List<Object> contentList = new ArrayList<>();
        for (Object entry : list(block.getOrDefault("content", List.of()))) {
            Object areaId = object(entry).get("areaId");
            if (!selected.contains(areaId == null ? "" : areaId)) contentList.add(entry);
            else if (replacements.containsKey(areaId)) contentList.addAll(replacements.remove(areaId));
        }
        if (!replacements.isEmpty()) {
            if (areas(block).size() != 1 || !replacements.containsKey("body")) throw invalid();
            contentList.addAll(replacements.remove("body"));
        }
        Map<String, Object> updated = new LinkedHashMap<>(block);
        updated.put("content", contentList);
        return updated;
    }

    /**
     * 영역에 지정한 예외 스타일을 조회한다.
     * @param block 대상 블록
     * @param id 영역 ID
     * @return 영역 기본 서식
     */
    private static Map<?, ?> areaStyle(Map<?, ?> block, String id) {
        if (block.get("areas") instanceof List<?> areaList) {
            for (Object item : areaList) {
                Map<?, ?> area = object(item);
                if (id.equals(area.get("id")) && area.get("style") instanceof Map<?, ?> style) return style;
            }
        }
        return Map.of();
    }

    /**
     * AI가 블록 좌표나 이미지, 실행 속성을 덮어쓰지 못하도록 허용된 컴포넌트만 새로 구성한다.
     * @param item 생성 요소
     * @param id 작성 영역
     * @param common 공통 스타일
     * @param style 영역별 기본 스타일
     * @param requested 블록별 디자인 요청 여부
     * @return 편집 가능한 새 요소
     */
    private static Map<String, Object> component(Map<?, ?> item, String id, Map<String, Object> common,
                                                 Map<?, ?> style, boolean requested) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", UUID.randomUUID().toString());
        result.put("areaId", id);
        String type = text(item.get("type"));
        result.put("type", type);
        switch (type) {
            case "TEXT" -> {
                String role = text(item.get("role"));
                if (!ROLES.contains(role)) throw invalid();
                String body = text(item.get("text"));
                Map<String, Object> run = copy(object(common.get(role)), List.of("fontSize", "bold", "color"));
                if ("body".equals(role)) run.putAll(copy(style, List.of("fontSize", "bold", "color")));
                if (item.containsKey("color")) {
                    if (!requested) throw invalid();
                    run.put("color", color(item.get("color")));
                }
                if (item.containsKey("list")) {
                    String list = text(item.get("list"));
                    if (!Set.of("NONE", "BULLET", "NUMBER").contains(list)) throw invalid();
                    result.put("list", list);
                }
                if (item.containsKey("align")) {
                    String align = text(item.get("align"));
                    if (!Set.of("LEFT", "RIGHT", "CENTER", "JUSTIFY").contains(align)) throw invalid();
                    result.put("align", align);
                }
                run.put("text", body);
                result.put("role", role);
                result.put("text", body);
                result.put("runs", List.of(run));
                if (style.containsKey("lineHeight")) result.put("lineHeight", style.get("lineHeight"));
            }
            case "DIVIDER" -> {
                result.put("width", 1);
                result.put("color", common.get("dividerColor"));
                result.put("style", "SOLID");
            }
            case "COLUMNS", "TABLE", "TAGS", "TIMELINE" -> {
                // 기존 편집기와 버전 읽기 경로에서도 모든 셀을 편집할 수 있게 카드 필드로 저장한다.
                result.put("type", "METRIC_CARD");
                result.put("variant", type);
                result.put("direction", "TAGS".equals(type) ? "ROW" : "COLUMN");
                List<Map<String, Object>> fieldList = new ArrayList<>();
                for (Object entry : list(item.get("items"))) {
                    Map<?, ?> field = object(entry);
                    Map<String, Object> cell = new LinkedHashMap<>();
                    if (field.containsKey("label")) {
                        cell.put("label", text(field.get("label")));
                        cell.put("labelStyle", Map.of("bold", true, "color", common.get("accentColor"),
                                "fontSize", object(common.get("body")).get("fontSize")));
                    }
                    cell.put("value", text(field.get("value")));
                    Map<String, Object> valueStyle = copy(object(common.get("body")), List.of("fontSize", "bold", "color"));
                    if ("TAGS".equals(type)) {
                        valueStyle.put("color", common.get("accentColor"));
                        valueStyle.put("bold", true);
                    }
                    cell.put("valueStyle", valueStyle);
                    fieldList.add(cell);
                }
                if (fieldList.isEmpty()) throw invalid();
                result.put("items", fieldList);
                if (Boolean.TRUE.equals(item.get("certificates"))) {
                    result.put("title", "Certifications");
                    result.put("titleStyle", common.get("subheading"));
                }
            }
            case "METRIC_CARD" -> {
                result.put("title", text(item.get("title")));
                String direction = text(item.get("direction"));
                if (!Set.of("ROW", "COLUMN").contains(direction)) throw invalid();
                result.put("direction", direction);
                List<Map<String, String>> fieldList = new ArrayList<>();
                for (Object value : list(item.get("items"))) {
                    Map<?, ?> field = object(value);
                    fieldList.add(Map.of("label", text(field.get("label")), "value", text(field.get("value"))));
                }
                if (fieldList.isEmpty()) throw invalid();
                result.put("items", fieldList);
            }
            default -> throw invalid();
        }
        return result;
    }

    /** @return 지정한 속성의 문자열·숫자·논리값만 포함한 사본 */
    private static Map<String, Object> copy(Map<?, ?> fields, List<String> keyList) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String key : keyList) {
            Object value = fields.get(key);
            if (value instanceof String || value instanceof Number || value instanceof Boolean) result.put(key, value);
        }
        return result;
    }

    /** @return 응답 객체가 맞으면 해당 객체 */
    private static Map<?, ?> object(Object value) {
        if (value instanceof Map<?, ?> map) return map;
        throw invalid();
    }

    /** @return 응답 배열이 맞으면 해당 배열 */
    private static List<?> list(Object value) {
        if (value instanceof List<?> itemList) return itemList;
        throw invalid();
    }

    /** @return 공백이 아닌 필수 문자열 */
    private static String text(Object value) {
        if (value instanceof String text && !text.isBlank()) return text;
        throw invalid();
    }

    /** @return 허용 범위에 있는 유한한 수 */
    private static Number number(Object value, int min, int max) {
        if (value instanceof Number number && number.doubleValue() >= min && number.doubleValue() <= max) return number;
        throw invalid();
    }

    /** @return 지정된 여섯 자리 색상 */
    private static String color(Object value) {
        if (value instanceof String color && color.matches("#[A-Fa-f0-9]{6}")) return color;
        throw invalid();
    }

    /** @return 외부 응답 값을 공개하지 않는 검증 오류 */
    private static ApiException invalid() {
        return new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
    }
}

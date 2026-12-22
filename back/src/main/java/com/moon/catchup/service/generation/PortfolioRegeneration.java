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
import com.moon.catchup.domain.generation.RegenerationMode;
import com.moon.catchup.service.export.DocumentExportInputReader;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** 본문과 디자인 재생성에서 잠금을 해제한 기존 컴포넌트의 허용된 속성만 교체한다. */
public final class PortfolioRegeneration {
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {};
    private static final Set<String> TEXT_DESIGN = Set.of("id", "role", "align", "bold", "color", "fontSize",
            "list", "dividerBefore");
    private static final Set<String> CARD_DESIGN = Set.of("id", "direction", "backgroundColor", "dividerBefore");
    private static final Set<String> FONT = Set.of("bold", "fontSize", "color");

    /** 정적 변환만 지원한다. */
    private PortfolioRegeneration() {
    }

    /**
     * 마커와 고정 요소를 제외하고 해당 모드에서 변경 가능한 영역을 반환한다.
     * @param block 저장된 AI 블록
     * @param mode 변경할 범위
     * @return 이미 작성된 영역의 ID 집합
     */
    public static Set<String> generatedAreas(Map<?, ?> block, RegenerationMode mode) {
        Set<String> result = new HashSet<>();
        for (Object entry : content(block)) {
            Map<?, ?> item = object(entry);
            if (item.get("areaId") instanceof String id && editable(item, mode)) result.add(id);
        }
        return result;
    }

    /**
     * 유형별 현재 문구와 작성 영역을 제시하되 외부 파일이나 이미지를 포함하지 않는다.
     * @param block 현재 블록
     * @param selected 선택한 영역
     * @param mode 요청 범위
     * @param documentCopy 사본에서 이전 작업의 문구와 수치를 제외할지 여부
     * @return AI가 참조할 기존 구성과 변경 가능한 ID
     */
    public static String describe(Map<?, ?> block, List<String> selected, RegenerationMode mode, boolean documentCopy) {
        List<Map<String, Object>> descriptionList = new ArrayList<>();
        for (Object entry : content(block)) {
            Map<String, Object> item = object(entry);
            Map<String, Object> summary = new LinkedHashMap<>();
            for (String key : List.of("id", "areaId", "type", "role", "text", "title", "direction", "align", "list")) {
                if (item.get(key) instanceof String text) summary.put(key, text);
            }
            if (documentCopy) {
                summary.remove("text");
                summary.remove("title");
            }
            if (item.get("items") instanceof List<?> itemList) {
                List<Map<String, Object>> fieldList = new ArrayList<>();
                for (Object value : itemList) {
                    Map<String, Object> field = object(value);
                    fieldList.add(documentCopy ? Map.of() : Map.of("label", field.getOrDefault("label", ""),
                            "value", field.getOrDefault("value", "")));
                }
                summary.put("items", fieldList);
            }
            summary.put("editable", selected(item, selected) && editable(item, mode));
            descriptionList.add(summary);
        }
        return JSON.writeValueAsString(descriptionList);
    }

    /**
     * 두 모드가 서로 보호하는 속성을 응답에 포함하지 않도록 별도 계약을 제시한다.
     * @param mode 본문 또는 디자인 모드
     * @return 응답 스키마와 보호 범위
     */
    public static String instructions(RegenerationMode mode) {
        String common = """
                editable=true인 기존 컴포넌트 ID만 빠짐없이 정확히 한 번씩 포함한다. 새 ID나 areaId, type은 쓰지 않는다.
                {"components":[...]} JSON 객체 하나만 반환한다. 모든 id는 기존 문자열을 그대로 사용한다.
                """;
        return common + (mode == RegenerationMode.BODY ? """
                본문만 다시 쓴다. TEXT는 {"id":"기존 ID","text":"새 문구"}로 작성한다.
                METRIC_CARD는 {"id":"기존 ID","items":[{"label":"항목명","value":"값"}]}로 반환한다.
                카드 항목 수와 순서, 실적 수치를 유지한다. 제목, 구분선, 서식은 응답에 넣지 않는다.
                """ : """
                디자인만 바꾼다. 기존 문구·제목·항목·수치는 서버가 그대로 사용하므로 응답에서 생략한다.
                TEXT 예시 {"id":"기존 ID","role":"body","align":"LEFT","bold":false,"fontSize":11,"color":"#112233","list":"NONE"}
                role은 heading, subheading, body. align은 LEFT, CENTER, RIGHT, JUSTIFY. list는 NONE, BULLET, NUMBER.
                METRIC_CARD 예시 {"id":"기존 ID","direction":"ROW","backgroundColor":"#EEF4FF"} 방향은 ROW 또는 COLUMN.
                필요시 TEXT 또는 카드에 dividerBefore:true로 앞쪽 구분선을 조합한다. 색은 #RRGGBB, 크기는 6~72pt.
                요청에 맞는 서식만 반환하며 이외 속성은 금지한다.
                """);
    }

    /**
     * 기존 요소의 위치와 식별자를 기준으로 응답을 대조하고 변경 금지 필드를 거부한다.
     * @param json AI 응답 원문
     * @param block 기존 블록
     * @param selected 선택한 영역 ID
     * @param mode 본문 또는 디자인
     * @param common 문서 공통 스타일
     * @return 선택한 요소만 변경한 블록
     * @throws ApiException 필드나 대상이 허용 범위를 벗어난 경우
     */
    public static Map<String, Object> apply(String json, Map<String, Object> block, List<String> selected,
                                             RegenerationMode mode, Map<String, Object> common) {
        return apply(json, block, selected, mode, common, false);
    }

    /**
     * 사본에서는 본문 교체 시에도 기존 글자별 서식의 순서를 유지한다.
     * @param json 응답
     * @param block 원본 블록
     * @param selected 잠금 해제한 영역
     * @param mode 재생성 모드
     * @param common 공통 서식
     * @param documentCopy 사본 여부
     * @return 변경할 블록
     */
    public static Map<String, Object> apply(String json, Map<String, Object> block, List<String> selected,
                                             RegenerationMode mode, Map<String, Object> common, boolean documentCopy) {
        Map<String, Object> response = JSON.readValue(json, OBJECT);
        if (!response.keySet().equals(Set.of("components"))
                || !(response.get("components") instanceof List<?> changeList) || changeList.isEmpty()) throw invalid();
        Map<String, Map<String, Object>> changes = new LinkedHashMap<>();
        for (Object value : changeList) {
            Map<String, Object> change = object(value);
            if (!(change.get("id") instanceof String id) || changes.putIfAbsent(id, change) != null) throw invalid();
        }
        List<Object> resultList = new ArrayList<>();
        for (Object entry : content(block)) {
            Map<String, Object> item = object(entry);
            if (!selected(item, selected)) {
                resultList.add(entry);
                continue;
            }
            if (mode == RegenerationMode.DESIGN && "DIVIDER".equals(item.get("type"))) continue;
            if (!editable(item, mode)) {
                resultList.add(entry);
                continue;
            }
            Map<String, Object> change = changes.remove(item.get("id"));
            if (change == null) throw invalid();
            if (mode == RegenerationMode.BODY) {
                updateBody(item, change, block, common, documentCopy);
            } else {
                updateDesign(item, change, common);
                if (Boolean.TRUE.equals(change.get("dividerBefore")) && !resultList.isEmpty()
                        && !"DIVIDER".equals(object(resultList.getLast()).get("type"))) {
                    resultList.add(Map.of("id", UUID.randomUUID().toString(), "type", "DIVIDER", "width", 1,
                            "areaId", item.get("areaId"), "color", common.get("dividerColor"), "style", "SOLID"));
                }
            }
            resultList.add(item);
        }
        if (!changes.isEmpty()) throw invalid();
        Map<String, Object> result = new LinkedHashMap<>(block);
        result.put("content", resultList);
        if (mode == RegenerationMode.DESIGN && !DocumentExportInputReader.getDefaultContent(block)
                .equals(DocumentExportInputReader.getDefaultContent(result))) throw invalid();
        return result;
    }

    /**
     * 바뀐 문구에만 영역의 기본 서식을 적용하고 카드의 필드별 스타일은 그대로 유지한다.
     * @param item 기존 요소의 사본
     * @param change 해당 ID의 응답
     * @param block 영역 기본 서식이 있는 블록
     * @param common 공통 본문 서식
     * @param documentCopy 사본 여부
     */
    private static void updateBody(Map<String, Object> item, Map<String, Object> change, Map<String, Object> block,
                                   Map<String, Object> common, boolean documentCopy) {
        if ("TEXT".equals(item.get("type"))) {
            if (!change.keySet().equals(Set.of("id", "text"))) throw invalid();
            String text = required(change.get("text"));
            if (text.equals(item.get("text"))) return;
            if (documentCopy && item.get("runs") instanceof List<?> runs && !runs.isEmpty()) {
                item.put("runs", styledRuns(runs, text));
                item.put("text", text);
                return;
            }
            Map<String, Object> run = object(common.get("body"));
            for (Map<String, Object> area : PortfolioComponents.areas(block)) {
                if (item.get("areaId").equals(area.get("id")) && area.get("style") instanceof Map<?, ?> style) {
                    copyFont(run, style);
                }
            }
            if (item.get("runs") instanceof List<?> runList && runList.size() == 1) copyFont(run, object(runList.getFirst()));
            run.put("text", text);
            item.put("text", text);
            item.put("runs", List.of(run));
            return;
        }
        if (!change.keySet().equals(Set.of("id", "items")) || !(change.get("items") instanceof List<?> fieldList)
                || !(item.get("items") instanceof List<?> previousList) || fieldList.size() != previousList.size()) {
            throw invalid();
        }
        List<Map<String, Object>> updatedList = new ArrayList<>();
        for (int index = 0; index < fieldList.size(); index++) {
            Map<String, Object> field = object(fieldList.get(index));
            if (!field.keySet().equals(Set.of("label", "value"))) throw invalid();
            Map<String, Object> previous = object(previousList.get(index));
            if (previous.containsKey("label") || !"".equals(field.get("label"))) {
                previous.put("label", required(field.get("label")));
            }
            previous.put("value", required(field.get("value")));
            updatedList.add(previous);
        }
        item.put("items", updatedList);
    }

    /**
     * 텍스트·카드가 표시되는 방식만 변경하고 문구나 항목을 다시 받지 않는다.
     * @param item 기존 요소의 사본
     * @param change 표시 속성
     * @param common 공통 역할별 스타일
     */
    private static void updateDesign(Map<String, Object> item, Map<String, Object> change, Map<String, Object> common) {
        if (change.containsKey("dividerBefore") && !(change.get("dividerBefore") instanceof Boolean)) throw invalid();
        if ("TEXT".equals(item.get("type"))) {
            if (!TEXT_DESIGN.containsAll(change.keySet())) throw invalid();
            String role = required(change.getOrDefault("role", item.getOrDefault("role", "body")));
            if (!Set.of("body", "heading", "subheading").contains(role)) throw invalid();
            Map<String, Object> run = object(common.get(role));
            copyFont(run, change);
            run.put("text", item.get("text"));
            item.put("role", role);
            item.put("runs", List.of(run));
            for (String key : List.of("align", "list")) {
                if (change.containsKey(key)) item.put(key, required(change.get(key)));
            }
        } else {
            if (!CARD_DESIGN.containsAll(change.keySet())) throw invalid();
            if (change.containsKey("direction")) {
                String direction = required(change.get("direction"));
                if (!Set.of("ROW", "COLUMN").contains(direction)) throw invalid();
                item.put("direction", direction);
            }
            if (change.containsKey("backgroundColor")) {
                Map<String, Object> style = object(item.getOrDefault("style", Map.of()));
                style.put("backgroundColor", color(change.get("backgroundColor")));
                item.put("style", style);
            }
        }
    }

    /**
     * 글자 수가 달라지면 원래 서식 구간 길이 비율로 새 문구를 나눈다.
     * @param runs 이전 문구의 서식 구간
     * @param text 교체할 본문
     * @return 유니코드 코드 포인트 경계를 지킨 서식 구간
     */
    private static List<Map<String, Object>> styledRuns(List<?> runs, String text) {
        List<Map<String, Object>> resultList = new ArrayList<>();
        int total = runs.stream().mapToInt(value -> object(value).get("text").toString().length()).sum();
        int count = text.codePointCount(0, text.length());
        int offset = 0;
        int length = 0;
        for (Object value : runs) {
            Map<String, Object> run = object(value);
            length += run.get("text").toString().length();
            int end = total == 0 ? text.length() : text.offsetByCodePoints(0, (int) Math.round((double) count * length / total));
            if (end > offset) {
                run.put("text", text.substring(offset, end));
                resultList.add(run);
            }
            offset = end;
        }
        return resultList;
    }

    /** 입력에서 공통 서식으로 사용할 수 있는 속성만 복사한다. */
    private static void copyFont(Map<String, Object> target, Map<?, ?> source) {
        for (String key : FONT) {
            if (source.containsKey(key)) target.put(key, "color".equals(key) ? color(source.get(key)) : source.get(key));
        }
    }

    /** @return 블록에 저장된 콘텐츠 배열 또는 빈 목록 */
    private static List<?> content(Map<?, ?> block) {
        return block.get("content") instanceof List<?> itemList ? itemList : List.of();
    }

    /** @return 해당 요소의 영역이 선택됐는지 여부 */
    private static boolean selected(Map<?, ?> item, List<String> selected) {
        return item.get("areaId") instanceof String id && selected.contains(id);
    }

    /** @return 마커·구분선과 본문 모드의 제목을 제외한 수정 가능 여부 */
    private static boolean editable(Map<?, ?> item, RegenerationMode mode) {
        return "METRIC_CARD".equals(item.get("type")) || "TEXT".equals(item.get("type"))
                && (mode != RegenerationMode.BODY || !item.containsKey("role") || "body".equals(item.get("role")));
    }

    /** @return 응답 또는 원본 JSON 객체의 얕은 사본 */
    private static Map<String, Object> object(Object value) {
        if (!(value instanceof Map<?, ?> map)) throw invalid();
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, field) -> result.put((String) key, field));
        return result;
    }

    /** @return 여섯 자리 RGB 색상 */
    private static String color(Object value) {
        if (value instanceof String color && color.matches("#[A-Fa-f0-9]{6}")) return color;
        throw invalid();
    }

    /** @return 공백이 아닌 필수 문구 */
    private static String required(Object value) {
        if (value instanceof String text && !text.isBlank()) return text;
        throw invalid();
    }

    /** @return 외부 응답 내용을 노출하지 않는 공통 오류 */
    private static ApiException invalid() {
        return new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
    }
}

package com.moon.catchup.service.guid;

import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.generation.GenerationSourceInputVo;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.guid.WritingPlanVo;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 모델이 사실이나 완성 문장을 삽입할 수 없도록 계획 선택지와 위치별 소재 ID만 허용한다.
 * <p>같은 문항에서 별개로 기록한 기여와 성과를 각각 한 번 인용할 때만 경험을 공유한다.
 * 다른 문항과 블록은 문서 전체에서 중복을 조정한다. 직접 편집한 계획에는 자동 조정을 적용하지 않는다.
 */
public final class PlanSuggestions {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).build();
    private static final List<String> FLOW = List.of("핵심 역량 → 적용 경험 → 기여 방안", "지원 동기 → 문제 해결 → 성장",
            "경력 요약 → 주요 성과 → 직무 적합성", "문제 상황 → 실행 과정 → 결과와 교훈");
    private static final Map<String, List<String>> OPTIONS = Map.of(
            "direction", List.of("직무 역량 요약", "지원 동기 연결", "문제와 원인 분석", "담당 역할 구체화", "해결 과정 설명",
                    "기술 선택 이유", "협업 방식 강조", "성과와 근거 제시", "학습과 성장", "자격과 전문성", "입사 후 기여"),
            "tone", List.of("간결한 개조식", "차분한 서술형", "능동적인 문장", "격식 있는 설명체"),
            "length", List.of("한 줄", "2~3문장", "4~5문장", "100자 이내", "300자 이내", "500자 이내"),
            "missing", List.of("", "담당 역할 확인", "정량 성과 확인", "기술 선택 이유 확인", "직무 관련 경험 추가", "기간 확인"));

    private PlanSuggestions() {
    }

    /** @return 제안 전용 구조화 출력 스키마 */
    public static Map<String, Object> schema() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("key", Map.of("type", "string"));
        fields.put("sourceIds", Map.of("type", "array", "items", Map.of("type", "integer")));
        OPTIONS.forEach((name, values) -> fields.put(name, Map.of("type", "string", "enum", values)));
        Map<String, Object> item = Map.of("type", "object", "properties", fields, "required", fields.keySet(),
                "additionalProperties", false);
        return Map.of("type", "object", "additionalProperties", false, "required", List.of("flow", "sections"),
                "properties", Map.of("flow", Map.of("type", "string", "enum", FLOW),
                        "sections", Map.of("type", "array", "items", item)));
    }

    /**
     * 잘못된 위치와 다른 위치의 근거를 거부한 후 중복을 조정한다.
     * @param output 모델 제안
     * @param updatedAt 요청 시각의 문서 버전
     * @param targetList 저장된 문서 순서
     * @param positions 검토 화면의 위치 정보
     * @return 저장 전 제안
     * @throws ApiException 출력 계약 위반
     */
    public static WritingPlanVo read(String output, Instant updatedAt, List<GenerationTargetInputVo> targetList,
                                      Map<String, Map<String, Object>> positions) {
        try {
            JsonNode root = JSON.readTree(output == null ? "" : output);
            if (root.size() != 2 || !FLOW.contains(root.path("flow").asString(""))
                    || !root.path("sections").isArray() || root.path("sections").size() != targetList.size()) throw invalid();
            Map<String, JsonNode> byKey = new LinkedHashMap<>();
            for (JsonNode item : root.path("sections")) {
                if (item.size() != 6 || !item.path("sourceIds").isArray()
                        || byKey.put(item.path("key").asString(""), item) != null) throw invalid();
            }
            Map<Long, String> nextUse = new LinkedHashMap<>();
            Set<String> claims = new HashSet<>();
            Map<String, Map<String, Object>> sections = new LinkedHashMap<>();
            for (GenerationTargetInputVo target : targetList) {
                JsonNode item = byKey.get(target.planKey());
                if (item == null) throw invalid();
                Map<String, Object> fields = new LinkedHashMap<>();
                OPTIONS.forEach((name, options) -> {
                    if (!item.path(name).isString() || !options.contains(item.path(name).asString())) throw invalid();
                    fields.put(name, item.path(name).asString());
                });
                List<Long> allowedList = target.getMaterialList().stream().map(GenerationSourceInputVo::getSourceId).toList();
                Set<Long> chosen = new LinkedHashSet<>();
                for (JsonNode id : item.path("sourceIds")) {
                    if (!id.isIntegralNumber() || !id.canConvertToLong() || !allowedList.contains(id.asLong())
                            || !chosen.add(id.asLong())) throw invalid();
                }
                String field = GenerationTargetInputVo.factField(fields.get("direction").toString());
                String page = target.getCurrent().getPosition().getPageNumber() + ":";
                if (chosen.removeIf(id -> nextUse.containsKey(id) && !nextUse.get(id).equals(page + field))
                        && chosen.isEmpty()) {
                    allowedList.stream().filter(id -> !nextUse.containsKey(id)).findFirst().ifPresent(chosen::add);
                }
                for (GenerationSourceInputVo source : target.getMaterialList()) {
                    long id = source.getSourceId();
                    if (!chosen.contains(id)) continue;
                    boolean share = !nextUse.containsKey(id) && target.getCurrent().getPosition().getParagraphId() != null
                            && !field.isEmpty() && GenerationTargetInputVo.hasSeparateFacts(source);
                    nextUse.put(id, share ? page + (field.equals("outcome") ? "contribution" : "outcome") : "");
                }
                if (!claims.add(fields.get("direction").toString())) {
                    fields.put("missing", "앞선 주장과 구분되는 근거를 확인해 주세요.");
                }
                if (chosen.isEmpty()) {
                    fields.put("missing", "다른 위치와 겹치지 않는 사실 소재가 필요해요.");
                }
                fields.put("sourceIds", List.copyOf(chosen));
                for (String setting : List.of("tone", "length")) {
                    if (target.getPreferences().containsKey(setting)) fields.put(setting, target.getPreferences().get(setting).toString());
                }
                if (target.getDirectWritingStyle() != null && !target.getDirectWritingStyle().isBlank()) {
                    fields.put("tone", target.getDirectWritingStyle());
                }
                sections.put(target.planKey(), fields);
            }
            return WritingPlanVo.of(updatedAt, root.path("flow").asString(), sections, positions);
        } catch (JacksonException exception) {
            throw invalid();
        }
    }

    private static ApiException invalid() {
        return new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
    }
}

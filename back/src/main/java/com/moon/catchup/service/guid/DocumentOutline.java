package com.moon.catchup.service.guid;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** AI가 고른 항목만 허용해 본문이나 임의의 배치가 문서 구조에 섞이지 않게 한다. */
public final class DocumentOutline {
    private static final List<String> OPTIONS = List.of("핵심 역량", "경력 요약", "주요 경험", "기술", "학력",
            "자격증", "프로젝트", "담당 역할", "문제 해결", "주요 성과", "지원 동기", "성장 과정", "입사 후 포부");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).build();

    private DocumentOutline() {
    }

    /** @return 문서 항목명만 선택할 수 있는 출력 스키마 */
    public static Map<String, Object> schema() {
        return Map.of("type", "object", "additionalProperties", false, "required", List.of("headings"),
                "properties", Map.of("headings", Map.of("type", "array",
                        "items", Map.of("type", "string", "enum", OPTIONS))));
    }

    /**
     * 중복 없는 항목을 한 페이지에 배치할 순서로 읽는다.
     * @param output AI 응답
     * @return 하나에서 다섯 개의 항목
     * @throws ApiException 잘못된 JSON 또는 허용하지 않은 항목
     */
    public static List<String> read(String output) {
        try {
            JsonNode root = JSON.readTree(output == null ? "" : output);
            JsonNode headings = root.path("headings");
            if (root.size() != 1 || !headings.isArray() || headings.isEmpty() || headings.size() > 5) {
                throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
            }
            List<String> headingList = new ArrayList<>();
            for (JsonNode item : headings) {
                String heading = item.asString("");
                if (!OPTIONS.contains(heading) || headingList.contains(heading)) {
                    throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
                }
                headingList.add(heading);
            }
            return List.copyOf(headingList);
        } catch (JacksonException exception) {
            throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
        }
    }
}

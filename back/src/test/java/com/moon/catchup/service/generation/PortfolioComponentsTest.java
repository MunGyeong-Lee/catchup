package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.service.export.DocumentExportInputReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 생성 응답에서 작성 영역의 대응과 허용된 디자인 요소를 검증한다. */
public class PortfolioComponentsTest {
    protected static final String PLAN = """
            {"designAnalysis":"간결한 네이비","commonStyle":{
            "heading":{"fontSize":22,"color":"#112233","bold":true},
            "subheading":{"fontSize":15,"color":"#334455","bold":true},
            "body":{"fontSize":11,"color":"#222222","bold":false},
            "accentColor":"#335599","dividerColor":"#bbbbbb","cardColor":"#eeeeee","gap":3,"radius":2}}
            """;
    protected static final String BODY = """
            {"areas":[{"areaId":"body","components":[{"type":"TEXT","role":"body","text":"새 본문"}]}]}
            """;
    private static final Map<String, Object> STYLE = Map.of("body",
            Map.of("color", "#000000", "fontSize", 11, "bold", false), "dividerColor", "#AAAAAA");

    /** 지정된 한 영역의 여러 요소만 갱신하고 고정 문구와 다른 영역의 순서는 유지한다. */
    @Test
    public void replacesOnlySelectedAreaAndKeepsStyle() {
        Map<String, Object> fixed = Map.of("type", "TEXT", "text", "고정");
        Map<String, Object> other = Map.of("type", "TEXT", "areaId", "other", "text", "보존");
        Map<String, Object> block = Map.of("areas", List.of(Map.of("id", "body", "style", Map.of("fontSize", 17)),
                Map.of("id", "other")), "content", List.of(fixed, Map.of("areaId", "body"), Map.of("areaId", "body"), other));
        Map<String, Object> updated = PortfolioComponents.replace(BODY, block, List.of("body"), STYLE);
        assertThat(DocumentExportInputReader.getDefaultContent(updated)).isEqualTo("고정\n새 본문\n보존");
        List<?> contentList = (List<?>) updated.get("content");
        assertThat(contentList.getFirst()).isSameAs(fixed);
        assertThat(contentList.getLast()).isSameAs(other);
        Map<?, ?> run = (Map<?, ?>) ((List<?>) ((Map<?, ?>) contentList.get(1)).get("runs")).getFirst();
        assertThat(run.get("fontSize")).isEqualTo(17);
    }

    /** 본문 영역만 선언한 블록은 표시용 마커가 없어도 본문 뒤에 컴포넌트를 삽입한다. */
    @Test
    public void acceptsImplicitBodyAndCard() {
        String response = """
                {"areas":[{"areaId":"body","components":[{"type":"TEXT","role":"body","text":"개선"},
                {"type":"DIVIDER"},{"type":"METRIC_CARD","direction":"ROW","title":"성과",
                "items":[{"label":"이전","value":"20초"},{"label":"이후","value":"10초"}]}]}]}
                """;
        Map<String, Object> updated = PortfolioComponents.replace(response, Map.of("areas", List.of(Map.of("id", "body"))),
                List.of("body"), STYLE);
        assertThat(DocumentExportInputReader.getDefaultContent(updated)).isEqualTo("개선\n성과\n이전 20초\n이후 10초");
    }

    /**
     * 빈 응답, 중복되거나 범위를 벗어난 영역과 필수값이 빠진 컴포넌트를 거부한다.
     * @param json 잘못된 응답
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"areas\":[]}",
            "{\"areas\":[{\"areaId\":\"other\",\"components\":[{\"type\":\"TEXT\",\"role\":\"body\",\"text\":\"x\"}]}]}",
            "{\"areas\":[{\"areaId\":\"body\",\"components\":[{\"type\":\"TEXT\",\"role\":\"body\",\"text\":\"x\"}]},"
                    + "{\"areaId\":\"body\",\"components\":[{\"type\":\"TEXT\",\"role\":\"body\",\"text\":\"y\"}]}]}",
            "{\"areas\":[{\"areaId\":\"body\",\"components\":[{\"type\":\"IMAGE\"}]}]}",
            "{\"areas\":[{\"areaId\":\"body\",\"components\":[{\"type\":\"TEXT\",\"role\":\"body\"}]}]}",
            "{\"areas\":[{\"areaId\":\"body\",\"components\":[{\"type\":\"METRIC_CARD\",\"items\":[]}]}]}",
            "{\"areas\":[{\"areaId\":\"body\",\"components\":[{\"type\":\"DIVIDER\"}]}]}"
    })
    public void rejectsInvalidResponse(String json) {
        assertThatThrownBy(() -> PortfolioComponents.replace(json, Map.of(), List.of("body"), STYLE))
                .isInstanceOf(ApiException.class);
    }

    /**
     * 공통 서식과 구조만 저장하고 제공자가 전달한 원본 사진·좌표 변경은 무시한다.
     * @param type 편집 가능한 묶음 유형
     */
    @ParameterizedTest
    @ValueSource(strings = {"COLUMNS", "TABLE", "TAGS", "TIMELINE"})
    public void storesEditableFieldsWithoutImages(String type) {
        String answer = """
                {"areas":[{"areaId":"body","components":[
                  {"type":"TEXT","role":"heading","text":"제목"},
                  {"type":"TEXT","role":"body","list":"NUMBER","align":"RIGHT","text":"목록"},
                  {"type":"%s","x":100,"photo":"data:image","items":[{"label":"기술","value":"Java"}]}]}]}
                """.formatted(type);
        Map<String, Object> common = new LinkedHashMap<>();
        Map<?, ?> plan = (Map<?, ?>) PortfolioComponents.plan(PLAN).get("commonStyle");
        plan.forEach((key, value) -> common.put((String) key, value));
        Map<String, Object> block = PortfolioComponents.replace(answer, Map.of("x", 2), List.of("body"), common);
        assertThat(block).containsEntry("x", 2);
        assertThat(block.toString()).contains("variant=" + type, "list=NUMBER", "align=RIGHT", "fontSize=22")
                .doesNotContain("data:image");
        assertThat(DocumentExportInputReader.getDefaultContent(block)).isEqualTo("제목\n목록\n기술 Java");
    }

    /** 임의 목록과 원본 이미지 지시를 거절한다. */
    @Test
    public void rejectsUnknownDisplayOptions() {
        assertThatThrownBy(() -> PortfolioComponents.replace(BODY.replace("\"role\"", "\"list\":\"HTML\",\"role\""),
                Map.of(), List.of("body"), STYLE)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> PortfolioComponents.plan(PLAN.replace("\"gap\"", "\"elements\":[\"IMAGE\"],\"gap\"")))
                .isInstanceOf(ApiException.class);
    }

    /** 전체 계획이 유효한 경우만 적용한다. */
    @Test
    public void validatesPlan() {
        assertThat(PortfolioComponents.plan(PLAN)).containsEntry("designAnalysis", "간결한 네이비");
        assertThatThrownBy(() -> PortfolioComponents.plan(PLAN.replace("#112233", "navy")))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> PortfolioComponents.plan(PLAN.replace(":22", ":100")))
                .isInstanceOf(ApiException.class);
    }
}

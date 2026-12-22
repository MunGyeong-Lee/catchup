package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.generation.RegenerationMode;
import com.moon.catchup.service.export.DocumentExportInputReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 컴포넌트 ID와 현재 문구를 기준으로 모드별 보호 규칙을 검증한다. */
public class PortfolioRegenerationTest {
    private static final Map<String, Object> COMMON = Map.of(
            "body", Map.of("fontSize", 11, "bold", false, "color", "#123456"),
            "heading", Map.of("fontSize", 20, "bold", true, "color", "#234567"),
            "dividerColor", "#112233");
    private static final List<Map<String, Object>> CONTENT = List.of(
            Map.of("id", "fixed", "type", "TEXT", "text", "고정 문구"),
            Map.of("id", "title", "type", "TEXT", "areaId", "intro", "role", "heading", "text", "문제 해결"),
            Map.of("id", "line", "type", "DIVIDER", "areaId", "intro"),
            Map.of("id", "body", "type", "TEXT", "areaId", "intro", "role", "body",
                    "text", "내용", "align", "CENTER", "lineHeight", 185,
                    "runs", List.of(Map.of("text", "내", "underline", true), Map.of("text", "용"))),
            Map.of("id", "metric", "type", "METRIC_CARD", "areaId", "result", "title", "성과",
                    "direction", "ROW", "items", List.of(Map.of("label", "배포", "value", "3.12초"))),
            Map.of("id", "marker", "type", "AREA", "areaId", "other"));
    private static final Map<String, Object> BLOCK = Map.of("content", CONTENT, "x", 10, "height", 60);

    /** 본문이 바뀐 부분의 강조만 지우고 제목·구분선·문단 설정·다른 영역을 유지한다. */
    @Test
    public void updatesOnlyUnlockedText() {
        Map<String, Object> result = PortfolioRegeneration.apply("""
                {"components":[{"id":"body","text":"다른 내용"}]}
                """, BLOCK, List.of("intro"), RegenerationMode.BODY, COMMON);
        List<?> contentList = (List<?>) result.get("content");
        assertThat(contentList).hasSameSizeAs(CONTENT);
        for (int index : List.of(0, 1, 2, 4, 5)) assertThat(contentList.get(index)).isSameAs(CONTENT.get(index));
        Map<?, ?> paragraph = (Map<?, ?>) contentList.get(3);
        assertThat(paragraph.get("align")).isEqualTo("CENTER");
        assertThat(paragraph.get("lineHeight")).isEqualTo(185);
        assertThat(paragraph.get("runs")).isEqualTo(List.of(
                Map.of("text", "다른 내용", "fontSize", 11, "bold", false, "color", "#123456")));
        assertThat(PortfolioRegeneration.generatedAreas(BLOCK, RegenerationMode.BODY))
                .containsExactlyInAnyOrder("intro", "result");
    }

    /** 사본은 변경한 문구의 강조와 나머지 요소를 보존하고 기존 문구를 생성 입력에서 제외한다. */
    @Test
    public void keepsCopyFormattingWithoutReusingPreviousAnswers() {
        String prompt = PortfolioRegeneration.describe(BLOCK, List.of("intro"), RegenerationMode.BODY, true);
        assertThat(prompt).contains("body").doesNotContain("내용", "배포", "3.12초");
        Map<String, Object> updated = PortfolioRegeneration.apply("""
                {"components":[{"id":"body","text":"새로운 내용"}]}
                """, BLOCK, List.of("intro"), RegenerationMode.BODY, COMMON, true);
        List<?> contentList = (List<?>) updated.get("content");
        Map<?, ?> paragraph = (Map<?, ?>) contentList.get(3);
        assertThat(paragraph.get("runs")).isEqualTo(List.of(
                Map.of("text", "새로운", "underline", true), Map.of("text", " 내용")));
        for (int index : List.of(0, 1, 2, 4, 5)) assertThat(contentList.get(index)).isSameAs(CONTENT.get(index));
    }

    /** 디자인 응답의 순서와 무관하게 기존 순서와 수치·항목명을 서버에서 보존한다. */
    @Test
    public void designsUsingOriginalTextAndMetrics() {
        Map<String, Object> result = PortfolioRegeneration.apply("""
                {"components":[{"id":"metric","direction":"COLUMN","backgroundColor":"#EEEEDD","dividerBefore":true},
                {"id":"body","align":"LEFT","list":"BULLET"},{"id":"title","fontSize":18}]}
                """, BLOCK, List.of("intro", "result"), RegenerationMode.DESIGN, COMMON);
        assertThat(DocumentExportInputReader.getDefaultContent(result))
                .isEqualTo(DocumentExportInputReader.getDefaultContent(BLOCK)).contains("배포 3.12초");
        List<?> contentList = (List<?>) result.get("content");
        assertThat(((Map<?, ?>) contentList.get(2)).get("list")).isEqualTo("BULLET");
        assertThat(((Map<?, ?>) contentList.get(3)).get("type")).isEqualTo("DIVIDER");
        assertThat(((Map<?, ?>) contentList.get(4)).get("direction")).isEqualTo("COLUMN");
        assertThat(result.get("x")).isEqualTo(10);
        assertThat(result.get("height")).isEqualTo(60);
    }

    /**
     * 대상 외 요소, 중복, 응답 누락, 본문 이외의 변경을 거부한다.
     * @param json 부적합 응답
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"components\":[]}",
            "{\"components\":[{\"id\":\"body\",\"text\":\"변경\",\"color\":\"#112233\"}]}",
            "{\"components\":[{\"id\":\"title\",\"text\":\"제목 변경\"}]}",
            "{\"components\":[{\"id\":\"body\",\"text\":\"첫째\"},{\"id\":\"body\",\"text\":\"둘째\"}]}",
            "{\"components\":[{\"id\":\"body\",\"text\":\"변경\"},{\"id\":\"fixed\",\"text\":\"잠금 해제\"}]}"
    })
    public void rejectsUnauthorizedChanges(String json) {
        assertThatThrownBy(() -> PortfolioRegeneration.apply(json, BLOCK, List.of("intro"), RegenerationMode.BODY, COMMON))
                .isInstanceOf(ApiException.class);
    }

    /** 보호한 수치를 응답으로 대체하려는 경우 거부한다. */
    @Test
    public void rejectsMetricReplacementInDesign() {
        assertThatThrownBy(() -> PortfolioRegeneration.apply("""
                {"components":[{"id":"metric","items":[{"label":"배포","value":"2초"}]}]}
                """, BLOCK, List.of("result"), RegenerationMode.DESIGN, COMMON)).isInstanceOf(ApiException.class);
    }
}

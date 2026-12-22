package com.moon.catchup.service.template;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** 필드별 상속과 선택 해제의 의미를 검증한다. */
public class WritingSettingsTest {
    /** 개인 설정의 사본에서 각 필드를 상속하며 원문이나 식별자는 생성 지침으로 보내지 않는다. */
    @Test
    public void resolvesPersonalSnapshotBelowTemplateAndDocumentFields() {
        Map<String, Object> settings = Map.of(
                "personal", Map.of("references", List.of(7), "design", "남색", "exclusions", "최고", "rules", "사실"),
                "defaults", Map.of("global", Map.of("design", "흰색"), "b1", Map.of("design", "검정")),
                "overrides", Map.of("global", Map.of("rules", "")),
                "copies", Map.of("7", Map.of("name", "비공개 이름", "analysis", Map.of("style", "단문"))));
        assertThat(WritingSettings.effective(settings, "b1")).containsExactlyInAnyOrderEntriesOf(Map.of(
                "design", "검정", "exclusions", "최고", "rules", "", "styleHints", List.of(Map.of("style", "단문"))));
        assertThat(WritingSettings.effective(Map.of(), "b1")).isEmpty();
    }

    /** 직접 작성, 빈 문자열과 빈 목록을 개인 기본값으로 대체하지 않는다. */
    @Test
    public void preservesExplicitSelections() {
        Map<String, Object> settings = Map.of(
                "defaults", Map.of("global", Map.of("ai", true, "references", List.of(1)),
                        "b3", Map.of("ai", false, "tone", "요약")),
                "overrides", Map.of("b3", Map.of("tone", "", "references", List.of())));
        Map<String, Object> resolved = WritingSettings.effective(settings, "b3", Map.of("length", "100자"));
        assertThat(resolved).containsEntry("ai", false).containsEntry("tone", "")
                .containsEntry("length", "100자").containsEntry("styleHints", List.of());
        assertThat(WritingSettings.effective(Map.of(), "b3", Map.of())).isEmpty();
    }
}

package com.moon.catchup.service.template;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** 필드별 상속과 선택 해제의 의미를 검증한다. */
public class WritingSettingsTest {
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

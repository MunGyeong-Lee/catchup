package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import com.moon.catchup.domain.template.TemplatePageOrientation;
import org.junit.jupiter.api.Test;

/** 출력 배치 후보가 고정 콘텐츠와 용지 경계를 지키는지 검사한다. */
public class GenerationLayoutTest {
    /** 본문 일부만 선택했거나 수동 작성·그룹·고정 문구가 있는 블록은 옮기지 않는다. */
    @Test
    public void protectsFixedElements() {
        List<String> selected = List.of("body");
        assertThat(GenerationLayout.movable(Map.of("mode", "MANUAL"), selected)).isFalse();
        assertThat(GenerationLayout.movable(Map.of("groupId", "g"), selected)).isFalse();
        assertThat(GenerationLayout.movable(Map.of("content", List.of(Map.of("text", "직접 작성"))), selected)).isFalse();
        assertThat(GenerationLayout.movable(Map.of("areas", List.of(Map.of("id", "body"), Map.of("id", "locked"))),
                selected)).isFalse();
        assertThat(GenerationLayout.movable(Map.of("mode", "AI"), selected)).isTrue();
    }

    /** 가로 용지에서 여백과 기존 블록을 제외한 공간만 사용하며 새 페이지도 같은 여백을 사용한다. */
    @Test
    public void measuresLandscapeWithMarginsAndObstacles() {
        Map<String, Object> design = Map.of("margins", Map.of("left", 10, "right", 20, "top", 20, "bottom", 10));
        Map<String, Object> block = Map.of("x", 10, "y", 0, "width", 1, "height", 1, "zIndex", 1,
                "content", List.of(Map.of("id", "a", "type", "TEXT", "text", "실제 출력 글꼴로 측정")));
        GenerationLayout layout = new GenerationLayout(TemplatePageOrientation.LANDSCAPE, design,
                List.of(Map.of("x", 0, "y", 0, "width", 10, "height", 180),
                        Map.of("x", 10, "y", 150, "width", 257, "height", 30)));
        Map<String, Object> fitted = layout.fit(block, Map.of(), false);
        assertThat(fitted).containsEntry("x", 10.0).containsEntry("width", 257.0).containsEntry("height", 150.0);
        assertThat(layout.fit(block, Map.of(), true)).containsEntry("width", 267.0).containsEntry("height", 180.0);
        assertThat(block).containsEntry("width", 1);
    }
}

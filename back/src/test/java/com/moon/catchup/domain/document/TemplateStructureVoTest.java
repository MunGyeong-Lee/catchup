package com.moon.catchup.domain.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 허용한 디자인 필드와 페이지 경계 검사를 검증한다. */
public class TemplateStructureVoTest {
    @ParameterizedTest
    @ValueSource(strings = {"TEXT", "TABLE", "IMAGE", "LINE", "SHAPE"})
    public void keepsOnlyLayout(String type) {
        Map<String, Object> block = Map.of("blockId", UUID.randomUUID().toString(), "type", type,
                "x", 0, "y", 0, "width", 180, "height", 267, "text", "private",
                "style", Map.of("source", "private"), "color", "#abc123");
        Map<String, Object> structure = this.structure(List.of(block));
        assertThat(TemplateStructureVo.of(structure, false).getContent().toString())
                .contains("#abc123", type).doesNotContain("private");
        assertThatThrownBy(() -> TemplateStructureVo.of(this.structure(List.of(block, block)), false))
                .isInstanceOf(ApiException.class);
    }

    @ParameterizedTest
    @ValueSource(doubles = {-1, 0, 180.01, Double.NaN})
    public void rejectsInvalidWidth(double width) {
        Map<String, Object> block = Map.of("blockId", UUID.randomUUID().toString(), "type", "TEXT",
                "x", 0, "y", 0, "width", width, "height", 12);
        assertThatThrownBy(() -> TemplateStructureVo.of(this.structure(List.of(block)), false))
                .isInstanceOf(ApiException.class);
    }

    @Test
    public void rejectsQuestionStructure() {
        assertThatThrownBy(() -> TemplateStructureVo.of(Map.of("schemaVersion", 1, "questions", List.of()), false))
                .isInstanceOf(ApiException.class);
    }

    private Map<String, Object> structure(List<Map<String, Object>> blockList) {
        return Map.of("schemaVersion", 1, "pages", List.of(Map.of(
                "pageId", UUID.randomUUID().toString(), "blocks", blockList)));
    }
}

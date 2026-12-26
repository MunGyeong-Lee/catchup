package com.moon.catchup.domain.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import org.junit.jupiter.api.Test;

/** 문항 제약과 여백 안쪽의 배치 범위를 검사한다. */
public class DocumentContentVoTest {
    @Test
    public void countsUnicodeCodePointsAndRejectsImages() {
        assertThat(DocumentContentVo.of(DocumentType.COVER_LETTER, this.letter("\uD83D\uDE00", 1))
                .getAssetIds()).isEmpty();
        assertThatThrownBy(() -> DocumentContentVo.of(DocumentType.COVER_LETTER, this.letter("두글", 1)))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> DocumentContentVo.of(DocumentType.COVER_LETTER, this.letter("![x](url)", 50)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    public void rejectsOverflowAndDuplicateSources() {
        Map<String, Object> block = Map.of("blockId", UUID.randomUUID().toString(), "type", "TEXT",
                "x", 1, "y", 0, "width", 180, "height", 10);
        Map<String, Object> page = Map.of("pageId", UUID.randomUUID().toString(), "blocks", List.of(block));
        Map<String, Object> content = Map.of("schemaVersion", 1, "pages", List.of(page));
        assertThatThrownBy(() -> DocumentContentVo.of(DocumentType.RESUME, content)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> DocumentEditVo.of("문서", null, null, List.of(3L, 3L)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    public void requiresNonemptyRectangularTextCellsAndAllowsEmptyLetters() {
        assertThat(DocumentContentVo.of(DocumentType.COVER_LETTER, null).getContent())
                .containsEntry("questions", List.of());
        assertThat(this.table(List.of(List.of(""), List.of("셀"))).getAssetIds()).isEmpty();
        for (Object cells : List.of(List.of(), List.of(List.of()), List.of("행"),
                List.of(List.of("셀"), List.of("두", "칸")), List.of(List.of(1)))) {
            assertThatThrownBy(() -> this.table(cells)).isInstanceOf(ApiException.class);
        }
    }

    private DocumentContentVo table(Object cells) {
        Map<String, Object> block = Map.of("blockId", UUID.randomUUID().toString(), "type", "TABLE",
                "x", 0, "y", 0, "width", 180, "height", 10, "cells", cells);
        Map<String, Object> page = Map.of("pageId", UUID.randomUUID().toString(), "blocks", List.of(block));
        return DocumentContentVo.of(DocumentType.RESUME, Map.of("schemaVersion", 1, "pages", List.of(page)));
    }

    private Map<String, Object> letter(String answer, int limit) {
        return Map.of("schemaVersion", 1, "questions", List.of(Map.of("questionId", UUID.randomUUID().toString(),
                "question", "동기", "answer", answer, "maxLength", limit)));
    }
}

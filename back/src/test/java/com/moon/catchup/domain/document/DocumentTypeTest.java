package com.moon.catchup.domain.document;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import org.junit.jupiter.api.Test;

/** 유형별 배열과 페이지 간 식별자 검증을 확인한다. */
public class DocumentTypeTest {
    @Test
    public void acceptsEmptyDocumentsAndRejectsMixedContent() {
        for (DocumentType type : DocumentType.values()) {
            String key = type == DocumentType.COVER_LETTER ? "questions" : "pages";
            assertDoesNotThrow(() -> type.validateContent(Map.of("schemaVersion", 1, key, List.of())));
            assertThrows(ApiException.class, () -> type.validateContent(Map.of("schemaVersion", 2, key, List.of())));
            assertThrows(ApiException.class, () -> type.validateContent(Map.of(
                    "schemaVersion", 1, "pages", List.of(), "questions", List.of())));
        }
    }

    @Test
    public void rejectsMalformedQuestionsAndDuplicateBlocksAcrossPages() {
        assertThrows(ApiException.class, () -> DocumentType.COVER_LETTER.validateContent(Map.of(
                "schemaVersion", 1, "questions", List.of(Map.of("questionId", "1")))));
        UUID blockId = UUID.randomUUID();
        assertThrows(ApiException.class, () -> DocumentType.RESUME.validateContent(Map.of(
                "schemaVersion", 1, "pages", List.of(
                        Map.of("pageId", UUID.randomUUID(), "blocks", List.of(Map.of("blockId", blockId))),
                        Map.of("pageId", UUID.randomUUID(), "blocks", List.of(Map.of("blockId", blockId)))))));
    }
}

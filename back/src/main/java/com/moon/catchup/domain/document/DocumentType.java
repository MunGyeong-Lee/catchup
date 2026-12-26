package com.moon.catchup.domain.document;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;

/** 자유배치 문서와 문항형 자기소개서의 저장 구조를 구분한다. */
public enum DocumentType {
    RESUME, CAREER_DESCRIPTION, PORTFOLIO, COVER_LETTER;

    /**
     * 버전 1 본문의 배열과 항목별 UUID를 확인한다.
     * <p>페이지를 옮겨도 같은 블록을 식별하도록 블록 ID는 문서 전체에서 중복을 검사한다.
     *
     * @param content 저장할 JSON 본문
     * @throws ApiException 유형에 맞는 배열이 없거나 식별자가 누락, 중복 또는 잘못된 형식인 경우
     */
    public void validateContent(Map<String, Object> content) {
        if (content == null || !Integer.valueOf(1).equals(content.get("schemaVersion"))
                || content.containsKey(this == COVER_LETTER ? "pages" : "questions")) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        Set<UUID> itemIds = new HashSet<>();
        if (this == COVER_LETTER) {
            for (Object question : getItems(content, "questions")) {
                validateItem(question, "questionId", itemIds);
            }
            return;
        }
        Set<UUID> blockIds = new HashSet<>();
        for (Object page : getItems(content, "pages")) {
            Map<?, ?> fields = validateItem(page, "pageId", itemIds);
            for (Object block : getItems(fields, "blocks")) {
                validateItem(block, "blockId", blockIds);
            }
        }
    }

    private static List<?> getItems(Map<?, ?> content, String key) {
        if (content.get(key) instanceof List<?> itemList) return itemList;
        throw new ApiException(ErrorCode.VALIDATION_FAILED);
    }

    private static Map<?, ?> validateItem(Object item, String key, Set<UUID> ids) {
        if (item instanceof Map<?, ?> fields && fields.get(key) != null) {
            String value = fields.get(key).toString();
            try {
                UUID id = UUID.fromString(value);
                if (id.toString().equalsIgnoreCase(value) && ids.add(id)) return fields;
            } catch (IllegalArgumentException exception) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, exception);
            }
        }
        throw new ApiException(ErrorCode.VALIDATION_FAILED);
    }
}

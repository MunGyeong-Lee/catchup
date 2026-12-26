package com.moon.catchup.domain.document;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import lombok.Getter;

/** 유형별 본문을 검증하고 복사 시 이미지 참조만 새 식별자로 바꾼다. */
@Getter
public final class DocumentContentVo {
    private static final Set<String> BLOCK_TYPES = Set.of("TEXT", "IMAGE", "TABLE", "SHAPE", "LINE");
    private static final Pattern IMAGE = Pattern.compile(
            "<\\s*(?:img|picture|svg|image)\\b|!\\[[^]]*]\\s*[(\\[]|data:image/", Pattern.CASE_INSENSITIVE);
    private final Map<String, Object> content;
    private final Set<UUID> assetIds;

    private DocumentContentVo(Map<String, Object> content, Set<UUID> assetIds) {
        this.content = content;
        this.assetIds = Set.copyOf(assetIds);
    }

    /** 본문 구조와 배치 또는 문항을 검사한다.
     * @param type 문서 유형
     * @param input 등록 시 생략하면 빈 문서로 초기화할 본문
     * @return 검증된 본문과 이미지 식별자
     * @throws ApiException 유형, 좌표, 이미지 식별자 또는 문항 제약 위반
     */
    public static DocumentContentVo of(DocumentType type, Map<String, Object> input) {
        boolean letter = type == DocumentType.COVER_LETTER;
        Map<String, Object> content = input == null
                ? Map.of("schemaVersion", 1, letter ? "questions" : "pages", List.of()) : input;
        type.validateContent(content);
        Set<UUID> ids = new HashSet<>();
        if (letter) {
            require(content.size() == 2);
            for (Map<String, Object> question : items(content, "questions")) {
                require(question.size() == 4 && question.get("question") instanceof String text && !text.isBlank());
                require(question.get("answer") instanceof String && question.get("maxLength") instanceof Integer);
                String answer = (String) question.get("answer");
                int limit = (int) question.get("maxLength");
                require(limit > 0 && answer.codePointCount(0, answer.length()) <= limit && !IMAGE.matcher(answer).find());
            }
        } else {
            require(!content.containsKey("questions"));
            for (Map<String, Object> page : items(content, "pages")) {
                validatePage(page, ids);
            }
        }
        return new DocumentContentVo(content, ids);
    }

    private static void validatePage(Map<String, Object> page, Set<UUID> ids) {
        boolean landscape = "LANDSCAPE".equals(page.get("orientation"));
        require(landscape || "PORTRAIT".equals(page.getOrDefault("orientation", "PORTRAIT")));
        require(page.getOrDefault("margins", Map.of()) instanceof Map);
        Map<?, ?> margins = (Map<?, ?>) page.getOrDefault("margins", Map.of());
        double width = (landscape ? 297 : 210) - margin(margins, "left") - margin(margins, "right");
        double height = (landscape ? 210 : 297) - margin(margins, "top") - margin(margins, "bottom");
        require(width > 0 && height > 0);
        for (Map<String, Object> block : items(page, "blocks")) {
            require(block.get("type") instanceof String type && BLOCK_TYPES.contains(type));
            if ("TEXT".equals(block.get("type"))) require(block.getOrDefault("text", "") instanceof String);
            if ("TABLE".equals(block.get("type"))) validateCells(block.get("cells"));
            double blockWidth = number(block.get("width"));
            double blockHeight = number(block.get("height"));
            require(blockWidth > 0 && blockHeight > 0 && number(block.get("x")) + blockWidth <= width + 1e-9
                    && number(block.get("y")) + blockHeight <= height + 1e-9);
            if (block.get("assetId") != null) {
                require("IMAGE".equals(block.get("type")));
                ids.add(assetId(block));
            }
        }
    }

    private static void validateCells(Object cells) {
        require(cells instanceof List<?> rows && !rows.isEmpty());
        int columns = -1;
        for (Object row : (List<?>) cells) {
            require(row instanceof List<?> values && !values.isEmpty());
            List<?> values = (List<?>) row;
            if (columns == -1) columns = values.size();
            require(columns == values.size() && values.stream().allMatch(String.class::isInstance));
        }
    }

    private static double margin(Map<?, ?> margins, String side) {
        return margins.containsKey(side) ? number(margins.get(side)) : 15;
    }

    private static double number(Object value) {
        require(value instanceof Number number && Double.isFinite(number.doubleValue()) && number.doubleValue() >= 0);
        return ((Number) value).doubleValue();
    }

    private static UUID assetId(Map<String, Object> block) {
        String value = block.get("assetId").toString();
        try {
            UUID id = UUID.fromString(value);
            require(id.toString().equalsIgnoreCase(value));
            return id;
        } catch (IllegalArgumentException exception) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, exception);
        }
    }

    private static void require(boolean valid) {
        if (!valid) throw new ApiException(ErrorCode.VALIDATION_FAILED);
    }

    // DocumentType.validateContent에서 각 배열과 항목의 구조를 확인했다.
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> parent, String key) {
        return (List<Map<String, Object>>) parent.get(key);
    }

    /** 같은 이미지를 여러 번 사용한 경우에도 하나의 새 이미지에 연결한다.
     * @param replacements 원본별 새 식별자
     * @return 원본을 변경하지 않은 사본 본문
     */
    public Map<String, Object> copyWithAssets(Map<UUID, UUID> replacements) {
        if (this.assetIds.isEmpty()) return this.content;
        Map<String, Object> copy = new LinkedHashMap<>(this.content);
        List<Map<String, Object>> pageList = new ArrayList<>();
        for (Map<String, Object> page : items(this.content, "pages")) {
            Map<String, Object> newPage = new LinkedHashMap<>(page);
            List<Map<String, Object>> blockList = new ArrayList<>();
            for (Map<String, Object> block : items(page, "blocks")) {
                Map<String, Object> newBlock = new LinkedHashMap<>(block);
                if (block.get("assetId") != null) {
                    newBlock.put("assetId", replacements.get(assetId(block)).toString());
                }
                blockList.add(newBlock);
            }
            newPage.put("blocks", blockList);
            pageList.add(newPage);
        }
        copy.put("pages", pageList);
        return copy;
    }
}

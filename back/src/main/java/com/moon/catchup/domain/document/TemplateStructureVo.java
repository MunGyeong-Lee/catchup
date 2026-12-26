package com.moon.catchup.domain.document;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import lombok.Getter;

/** 편집기에서 사용하는 배치와 디자인만 새 구조에 담는다.
 * <p>소재나 설정이 중첩돼 있어도 복사하지 않도록 허용한 단일 값만 읽고 표는 빈 칸으로 재구성한다. */
@Getter
public final class TemplateStructureVo {
    private final Map<String, Object> content;

    private TemplateStructureVo(Map<String, Object> content) {
        this.content = content;
    }

    /** 페이지와 블록의 순서를 유지하고 A4 여백 안쪽 mm 범위를 검사한다.
     * @param structure 편집기 구조
     * @param copy 적용 시 모든 ID를 교체할지 여부
     * @return 소재를 제거한 구조
     * @throws ApiException 지원하지 않는 구조, 중복 UUID 또는 범위 오류 */
    public static TemplateStructureVo of(Map<String, Object> structure, boolean copy) {
        require(Integer.valueOf(1).equals(structure.get("schemaVersion")) && !structure.containsKey("questions"));
        List<?> pages = list(structure.get("pages"));
        require(!pages.isEmpty());
        Set<UUID> ids = new HashSet<>();
        return new TemplateStructureVo(Map.of("schemaVersion", 1, "pages", pages.stream()
                .map(page -> page(map(page), ids, copy)).toList()));
    }

    private static Map<String, Object> page(Map<?, ?> page, Set<UUID> ids, boolean copy) {
        String orientation = option(page, "orientation", "PORTRAIT", "LANDSCAPE");
        boolean landscape = orientation.equals("LANDSCAPE");
        Map<?, ?> input = page.containsKey("margins") ? map(page.get("margins")) : Map.of();
        Map<String, Double> margins = new LinkedHashMap<>();
        for (String side : List.of("left", "right", "top", "bottom")) {
            margins.put(side, input.containsKey(side) ? number(input.get(side)) : 15.0);
        }
        double width = (landscape ? 297 : 210) - margins.get("left") - margins.get("right");
        double height = (landscape ? 210 : 297) - margins.get("top") - margins.get("bottom");
        require(width > 0 && height > 0);
        return Map.of("pageId", id(page.get("pageId"), ids, copy), "orientation", orientation,
                "margins", margins, "blocks", list(page.get("blocks")).stream()
                        .map(block -> block(map(block), ids, copy, width, height)).toList());
    }

    private static Map<String, Object> block(Map<?, ?> block, Set<UUID> ids, boolean copy,
            double innerWidth, double innerHeight) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("blockId", id(block.get("blockId"), ids, copy));
        require(block.containsKey("type"));
        String type = option(block, "type", "TEXT", "IMAGE", "TABLE", "SHAPE", "LINE");
        result.put("type", type);
        double width = number(block.get("width"));
        double height = number(block.get("height"));
        require(width > 0 && height > 0 && number(block.get("x")) + width <= innerWidth + 1e-9
                && number(block.get("y")) + height <= innerHeight + 1e-9);
        for (String key : List.of("x", "y", "width", "height")) {
            result.put(key, block.get(key));
        }
        if (block.containsKey("color")) {
            require(block.get("color") instanceof String color && color.matches("#[a-fA-F0-9]{6}"));
            result.put("color", block.get("color"));
        }
        if (block.containsKey("fontFamily")) {
            result.put("fontFamily", option(block, "fontFamily", "Noto Sans KR", "serif", "sans-serif", "monospace"));
        }
        if (block.containsKey("fontSize")) {
            require(number(block.get("fontSize")) > 0);
            result.put("fontSize", block.get("fontSize"));
        }
        if (block.containsKey("round")) {
            require(block.get("round") instanceof Boolean);
            result.put("round", block.get("round"));
        }
        if (block.containsKey("fit")) {
            result.put("fit", option(block, "fit", "cover", "contain"));
        }
        if (type.equals("TABLE")) {
            List<?> rows = block.containsKey("cells") ? list(block.get("cells")) : List.of(List.of(""));
            require(!rows.isEmpty());
            int columns = list(rows.getFirst()).size();
            require(columns > 0 && rows.stream().allMatch(row -> list(row).size() == columns));
            result.put("cells", rows.stream().map(row -> list(row).stream().map(cell -> "").toList()).toList());
        }
        return Map.copyOf(result);
    }

    private static String id(Object value, Set<UUID> ids, boolean copy) {
        try {
            UUID id = UUID.fromString(String.valueOf(value));
            require(id.toString().equalsIgnoreCase(String.valueOf(value)) && ids.add(id));
            return (copy ? UUID.randomUUID() : id).toString();
        } catch (IllegalArgumentException exception) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    private static String option(Map<?, ?> values, String key, String... options) {
        Object value = values.containsKey(key) ? values.get(key) : options[0];
        require(value instanceof String && List.of(options).contains(value));
        return (String) value;
    }

    private static double number(Object value) {
        require(value instanceof Number number && Double.isFinite(number.doubleValue()) && number.doubleValue() >= 0);
        return ((Number) value).doubleValue();
    }

    private static Map<?, ?> map(Object value) {
        require(value instanceof Map<?, ?>);
        return (Map<?, ?>) value;
    }

    private static List<?> list(Object value) {
        require(value instanceof List<?>);
        return (List<?>) value;
    }

    private static void require(boolean valid) {
        if (!valid) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }
}

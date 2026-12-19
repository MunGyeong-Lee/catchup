package com.moon.catchup.domain.template;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;

/**
 * 자유 배치 페이지의 용지 범위, 블록 연결, 서식과 중첩 콘텐츠를 검증한다.
 *
 * <p>그리드 배치는 기존 식별자와 본문 연결에 사용한다. 자유 좌표는 여백 안쪽을 원점으로 하며
 * 블록끼리 겹칠 수 있다. 작성 영역의 내용 초과는 저장 시 차단하지 않고 출력할 때 판단한다.
 */
public final class GridPageDesign {
    private static final Set<String> SIDES = Set.of("top", "right", "bottom", "left");
    private static final Pattern COLOR = Pattern.compile("#[0-9a-fA-F]{6}|transparent");
    private static final Set<String> BLOCKED_KEYS = Set.of("html", "innerHTML", "outerHTML", "dangerouslySetInnerHTML",
            "__proto__", "constructor", "prototype", "srcdoc", "script");
    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;
    private static final int MAX_IMAGE_PIXELS = 20_000_000;
    private static final int MAX_NESTING = 32;
    private static final double COORDINATE_TOLERANCE_MM = 0.001;

    private GridPageDesign() {
    }

    /**
     * 페이지에 있는 블록의 디자인을 검증하고 내부 컬렉션까지 복사한다.
     * @param design 선택적 페이지 디자인
     * @param orientation 용지 크기를 결정하는 방향
     * @param blockList 같은 페이지에서 연결할 수 있는 블록 목록
     * @return 기존 그리드 형식은 빈 맵, 자유 배치는 불변 디자인
     * @throws ApiException 용지 범위 또는 블록·스타일·콘텐츠 규칙을 위반한 경우
     */
    public static Map<String, Object> validateAndCopy(Map<?, ?> design, TemplatePageOrientation orientation,
                                                       List<GridTemplateBlockVo> blockList) {
        if (design == null || design.isEmpty()) {
            return Map.of();
        }
        Map<?, ?> margins = fields(design, "margins");
        validateSides(margins);
        double width = orientation.getWidth() - margin(margins, "left") - margin(margins, "right");
        double height = orientation.getHeight() - margin(margins, "top") - margin(margins, "bottom");
        if (width <= 0 || height <= 0) {
            throw invalid("용지 안에 작성할 공간을 남겨 주세요.");
        }
        validateBackground(fields(design, "background"));
        validateCommonStyle(fields(design, "commonStyle"));
        Map<?, ?> blocks = fields(design, "blocks");
        Set<String> blockIds = new HashSet<>();
        for (GridTemplateBlockVo block : blockList) {
            blockIds.add(Integer.toString(block.getId()));
        }
        if (!blocks.keySet().equals(blockIds)) {
            throw invalid("자유 배치의 블록 식별자를 페이지 블록과 일치시켜 주세요.");
        }
        for (String blockId : blockIds) {
            validateBlock(fields(blocks, blockId), width, height);
        }
        return copyFields(design, 0);
    }

    /**
     * 블록의 좌표·크기와 작성 방식, 중첩 콘텐츠를 확인한다.
     * @param block 블록의 배치와 서식
     * @param pageWidth 여백을 제외한 너비(mm)
     * @param pageHeight 여백을 제외한 높이(mm)
     */
    private static void validateBlock(Map<?, ?> block, double pageWidth, double pageHeight) {
        double width = number(block.get("width"), 0, pageWidth + COORDINATE_TOLERANCE_MM);
        double height = number(block.get("height"), 0, pageHeight + COORDINATE_TOLERANCE_MM);
        double x = number(block.get("x"), 0, pageWidth);
        double y = number(block.get("y"), 0, pageHeight);
        if (width <= 0 || height <= 0 || x + width > pageWidth + COORDINATE_TOLERANCE_MM
                || y + height > pageHeight + COORDINATE_TOLERANCE_MM) {
            throw invalid("블록이 용지의 작성 가능 영역을 벗어났습니다.");
        }
        double order = number(block.get("zIndex"), 0, Integer.MAX_VALUE);
        if (order != Math.floor(order)) {
            throw invalid("블록 순서는 정수여야 합니다.");
        }
        if (block.containsKey("mode") && !"MANUAL".equals(block.get("mode")) && !"AI".equals(block.get("mode"))) {
            throw invalid("작성 방식을 선택해 주세요.");
        }
        if (block.get("groupId") != null && !isIdentifier(block.get("groupId"))) {
            throw invalid("그룹 식별자를 확인해 주세요.");
        }
        validateStyle(fields(block, "style"));
        if (block.containsKey("content")) {
            if (!(block.get("content") instanceof List<?> elementList)) {
                throw invalid("블록 콘텐츠는 목록이어야 합니다.");
            }
            Set<Object> ids = new HashSet<>();
            for (Object element : elementList) {
                if (!(element instanceof Map<?, ?> item) || !isIdentifier(item.get("id"))
                        || !ids.add(item.get("id")) || !isIdentifier(item.get("type"))
                        || item.containsKey("text") && !(item.get("text") instanceof String)) {
                    throw invalid("콘텐츠의 식별자, 유형과 본문을 확인해 주세요.");
                }
            }
        }
    }

    /**
     * 블록 내부 여백과 방향별 테두리, 모서리와 그림자 범위를 검사한다.
     * @param style 블록 서식
     */
    private static void validateStyle(Map<?, ?> style) {
        validateCommonStyle(style);
        validateSides(fields(style, "padding"));
        validateBackground(fields(style, "background"));
        Map<?, ?> borders = fields(style, "borders");
        for (String side : SIDES) {
            Map<?, ?> border = fields(borders, side);
            if (!border.isEmpty() && !"NONE".equals(border.get("style"))) {
                if (!(border.get("style") instanceof String type)
                        || !Set.of("SOLID", "DASHED", "DOTTED", "DOUBLE").contains(type)) {
                    throw invalid("테두리 종류를 확인해 주세요.");
                }
                number(border.get("width"), 0.5, 10);
            }
        }
        if (!SIDES.containsAll(borders.keySet())) {
            throw invalid("테두리 방향을 확인해 주세요.");
        }
        Map<?, ?> shadow = fields(style, "shadow");
        if (!shadow.isEmpty()) {
            number(shadow.get("x"), -297, 297);
            number(shadow.get("y"), -297, 297);
            number(shadow.get("blur"), 0, 297);
        }
    }

    /**
     * 문서 공통 제목·소제목·본문 서식과 카드 모서리, 간격의 허용 범위를 확인한다.
     * @param style 문서 공통 서식 또는 블록별 재정의 서식
     */
    private static void validateCommonStyle(Map<?, ?> style) {
        for (String role : List.of("heading", "subheading", "body")) {
            Map<?, ?> font = fields(style, role);
            if (font.containsKey("fontSize")) {
                number(font.get("fontSize"), 6, 72);
            }
            if (font.containsKey("bold") && !(font.get("bold") instanceof Boolean)) {
                throw invalid("글자 굵기 설정을 확인해 주세요.");
            }
        }
        for (String property : List.of("radius", "gap")) {
            if (style.containsKey(property)) {
                number(style.get(property), 0, 297);
            }
        }
    }

    /**
     * 배경 이미지의 맞춤 방식을 확인한다.
     * @param background 배경색과 이미지, 맞춤 방식
     */
    private static void validateBackground(Map<?, ?> background) {
        if (background.containsKey("fit") && (!(background.get("fit") instanceof String fit)
                || !Set.of("CONTAIN", "COVER", "STRETCH").contains(fit))) {
            throw invalid("배경 이미지 맞춤 방식을 확인해 주세요.");
        }
    }

    /**
     * 여백을 지정한 방향과 밀리미터 단위 범위를 확인한다.
     * @param sides 방향별 설정값
     */
    private static void validateSides(Map<?, ?> sides) {
        if (!SIDES.containsAll(sides.keySet())) {
            throw invalid("여백 방향을 확인해 주세요.");
        }
        for (Object value : sides.values()) {
            number(value, 0, 297);
        }
    }

    /**
     * 자유 배치에서 생략한 용지 여백은 15mm를 사용한다.
     * @param margins 용지 여백
     * @param side 확인할 방향
     * @return 해당 방향의 여백(mm)
     */
    private static double margin(Map<?, ?> margins, String side) {
        return margins.containsKey(side) ? number(margins.get(side), 0, 297) : 15;
    }

    /**
     * 선택적 객체의 누락은 빈 객체로 처리하고 타입 오류는 거절한다.
     * @param source 상위 필드
     * @param key 확인할 속성 이름
     * @return 하위 필드 또는 빈 객체
     */
    private static Map<?, ?> fields(Map<?, ?> source, String key) {
        if (!source.containsKey(key)) {
            return Map.of();
        }
        if (!(source.get(key) instanceof Map<?, ?> value)) {
            throw invalid("디자인 객체의 형식을 확인해 주세요.");
        }
        return value;
    }

    /**
     * 유한한 JSON 숫자만 입력 범위에 허용한다.
     * @param value 검사할 입력
     * @param min 허용 최솟값
     * @param max 허용 최댓값
     * @return 검증한 숫자
     */
    private static double number(Object value, double min, double max) {
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())
                || number.doubleValue() < min || number.doubleValue() > max) {
            throw invalid("디자인 수치가 허용 범위를 벗어났습니다.");
        }
        return number.doubleValue();
    }

    /**
     * 비어 있지 않은 문자열만 그룹과 콘텐츠 식별자로 허용한다.
     * @param value 검사할 입력
     * @return 식별자로 사용할 수 있는지 여부
     */
    private static boolean isIdentifier(Object value) {
        return value instanceof String text && !text.isBlank() && text.length() <= 128;
    }

    /**
     * 사용자 입력의 객체 순서와 컴포넌트 계층을 유지하고 실행 코드에 해당하는 키를 거절한다.
     * @param fields 복사할 객체
     * @param depth 페이지 디자인 루트부터 센 현재 깊이
     * @return 수정할 수 없는 객체 사본
     */
    private static Map<String, Object> copyFields(Map<?, ?> fields, int depth) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : fields.entrySet()) {
            if (!(entry.getKey() instanceof String key) || !isIdentifier(key) || BLOCKED_KEYS.contains(key)) {
                throw invalid("지원하지 않는 디자인 속성입니다.");
            }
            Object value = entry.getValue();
            if (key.equals("opacity")) {
                number(value, 0, 1);
            }
            if ((key.equals("color") || key.endsWith("Color"))
                    && (!(value instanceof String color) || !COLOR.matcher(color).matches())) {
                throw invalid("색상은 #RRGGBB 또는 transparent 형식이어야 합니다.");
            }
            if (key.equals("image") || key.equals("src")) {
                if (!(value instanceof String image)) {
                    throw invalid("이미지 주소를 확인해 주세요.");
                }
                readImageBytes(image);
            }
            if (key.equals("href") || key.equals("link")) {
                validateLink(value);
            }
            result.put(key, copyValue(value, depth + 1));
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * 깊이가 제한된 JSON 값만 복사한다.
     * @param value JSON 값
     * @param depth 페이지 디자인 루트부터 센 현재 깊이
     * @return 중첩 구조까지 복사한 값
     */
    private static Object copyValue(Object value, int depth) {
        if (depth > MAX_NESTING) {
            throw invalid("디자인 구성의 중첩 단계가 너무 많습니다.");
        }
        if (value instanceof Map<?, ?> fields) {
            return copyFields(fields, depth);
        }
        if (value instanceof List<?> itemList) {
            return itemList.stream().map(item -> copyValue(item, depth + 1)).toList();
        }
        if (value instanceof Number numeric && !Double.isFinite(numeric.doubleValue())) {
            throw invalid("유효한 숫자를 입력해 주세요.");
        }
        if (value instanceof String text && text.indexOf('\0') >= 0) {
            throw invalid("사용할 수 없는 문자가 포함되어 있습니다.");
        }
        return value;
    }

    /**
     * 외부 주소를 거절하고 PNG·JPEG의 실제 형식과 픽셀 크기를 확인한 뒤 원본 바이트를 반환한다.
     * @param image Base64로 인코딩한 PNG·JPEG 데이터 URL
     * @return 형식, 크기와 해상도를 검사한 이미지 원본
     * @throws ApiException 허용하지 않은 주소나 이미지이거나 5 MiB 또는 2천만 픽셀을 초과한 경우
     */
    public static byte[] readImageBytes(String image) {
        if (image == null || image.length() > 4 * ((MAX_IMAGE_BYTES + 2) / 3) + 23
                || !(image.startsWith("data:image/png;base64,") || image.startsWith("data:image/jpeg;base64,"))) {
            throw invalid("PNG 또는 JPEG 이미지로 등록해 주세요.");
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(image.substring(image.indexOf(',') + 1));
            try (MemoryCacheImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
                if (bytes.length > MAX_IMAGE_BYTES || !readers.hasNext()) {
                    throw invalid("이미지의 크기와 형식을 확인해 주세요.");
                }
                ImageReader reader = readers.next();
                try {
                    reader.setInput(input);
                    String format = image.startsWith("data:image/png;") ? "png" : "jpeg";
                    if (!format.equalsIgnoreCase(reader.getFormatName())
                            || (long) reader.getWidth(0) * reader.getHeight(0) > MAX_IMAGE_PIXELS) {
                        throw invalid("이미지의 크기와 형식을 확인해 주세요.");
                    }
                } finally {
                    reader.dispose();
                }
                return bytes;
            }
        } catch (IOException | IllegalArgumentException failure) {
            throw invalid("이미지를 읽을 수 없습니다.");
        }
    }

    /**
     * 클릭 가능한 링크는 호스트를 포함하는 웹 주소만 허용한다.
     * @param value 링크 주소
     */
    private static void validateLink(Object value) {
        if (value instanceof String link) {
            try {
                URI uri = new URI(link);
                if (uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme())
                        || "http".equalsIgnoreCase(uri.getScheme()))) {
                    return;
                }
            } catch (URISyntaxException ignored) {
                // 문법을 지키지 않은 주소에도 같은 필드 오류를 반환한다.
            }
        }
        throw invalid("링크에 올바른 HTTP 또는 HTTPS 주소를 입력해 주세요.");
    }

    /**
     * 클라이언트가 디자인 입력 오류를 표시할 수 있는 공통 오류를 반환한다.
     * @param message 입력 오류 안내
     * @return 디자인 검증 실패 예외
     */
    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("design", message));
    }
}

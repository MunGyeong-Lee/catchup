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
        if (design.containsKey("designBrief") && !(design.get("designBrief") instanceof String)) {
            throw invalid("디자인 요청사항은 문자열로 입력해 주세요.");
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
        for (GridTemplateBlockVo block : blockList) {
            Map<?, ?> layout = fields(blocks, Integer.toString(block.getId()));
            validateBlock(layout, width, height);
            if (layout.containsKey("photo")) {
                if (block.getType() != TemplateBlockType.IMAGE_PLACEHOLDER) {
                    throw invalid("이미지 편집 정보는 이미지 블록에만 적용할 수 있습니다.");
                }
                BlockPhotoVo.from(fields(layout, "photo"));
            }
            if (block.getType() != TemplateBlockType.TEXT && layout.get("content") instanceof List<?> itemList
                    && !itemList.isEmpty()) {
                throw invalid("본문은 텍스트 블록에만 작성할 수 있습니다.");
            }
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
        Set<String> areaIds = validateAreas(block);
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
                if ("AREA".equals(item.get("type")) && !areaIds.contains(item.get("areaId"))) {
                    throw invalid("등록한 작성 영역의 식별자를 확인해 주세요.");
                }
                validateContent(item);
            }
        }
    }

    /**
     * 편집 중인 블록도 저장 시 사용하는 범위 검사를 거친다. 위치는 용지 여백 안쪽의 상대 좌표다.
     * @param block 편집 중인 블록
     * @param commonStyle 공통 서식
     * @throws ApiException A4 범위를 넘거나 입력 서식이 유효하지 않은 경우
     */
    public static void validateForMeasurement(Map<String, Object> block, Map<String, Object> commonStyle) {
        validateCommonStyle(commonStyle);
        validateBlock(block, 297, 297);
        copyFields(block, 0);
        copyFields(commonStyle, 0);
    }

    /**
     * 작성 영역별 지침과 양의 정수 가중치를 검증한다.
     * @param block 블록 설정
     * @return 중복 없이 선언된 영역 식별자
     */
    private static Set<String> validateAreas(Map<?, ?> block) {
        if (block.containsKey("designRequest") && !(block.get("designRequest") instanceof String)) {
            throw invalid("블록 디자인 요청은 문자열로 입력해 주세요.");
        }
        Set<String> ids = new HashSet<>();
        if (!block.containsKey("areas")) return ids;
        if (!(block.get("areas") instanceof List<?> areaList)) throw invalid("작성 영역 목록을 확인해 주세요.");
        for (Object value : areaList) {
            if (!(value instanceof Map<?, ?> area) || !(area.get("id") instanceof String id)
                    || !isIdentifier(id) || !ids.add(id) || !isIdentifier(area.get("name"))) {
                throw invalid("영역마다 고유한 식별자와 이름이 필요합니다.");
            }
            if (area.containsKey("ratio") && number(area.get("ratio"), 1, 100) % 1 != 0) {
                throw invalid("작성 비율은 1~100 정수로 지정해 주세요.");
            }
            for (String key : List.of("material", "guidelines", "cautions", "example")) {
                if (area.containsKey(key) && !(area.get(key) instanceof String)) throw invalid("영역 지침을 확인해 주세요.");
            }
            Map<?, ?> style = fields(area, "style");
            validateRun(style);
            optionalNumber(style, "lineHeight", 100, 300);
        }
        return ids;
    }

    /**
     * 구분선과 문단 및 카드의 표시값을 검증한다. 기존 컴포넌트의 식별자와 작성 영역은 그대로 보존한다.
     * @param item 블록 내부 콘텐츠 하나
     */
    private static void validateContent(Map<?, ?> item) {
        if ("DIVIDER".equals(item.get("type"))) {
            optionalNumber(item, "width", 0.5, 10);
            oneOf(item, "style", Set.of("SOLID", "DASHED", "DOTTED", "DOUBLE"));
            return;
        }
        if (!"TEXT".equals(item.get("type"))) {
            if (item.containsKey("title") && !(item.get("title") instanceof String)) {
                throw invalid("카드 제목을 확인해 주세요.");
            }
            validateRun(fields(item, "titleStyle"));
            if (item.containsKey("items")) {
                if (!(item.get("items") instanceof List<?> fieldList)) throw invalid("카드 항목을 확인해 주세요.");
                for (Object value : fieldList) {
                    if (!(value instanceof Map<?, ?> field)) throw invalid("카드 항목을 확인해 주세요.");
                    if (field.containsKey("label") && !(field.get("label") instanceof String)
                            || field.containsKey("value") && !(field.get("value") instanceof String)) {
                        throw invalid("카드에 표시할 항목명과 값을 문자열로 입력해 주세요.");
                    }
                    validateRun(fields(field, "labelStyle"));
                    validateRun(fields(field, "valueStyle"));
                }
            }
            return;
        }
        oneOf(item, "align", Set.of("LEFT", "CENTER", "RIGHT", "JUSTIFY"));
        oneOf(item, "list", Set.of("NONE", "BULLET", "NUMBER"));
        optionalNumber(item, "lineHeight", 100, 300);
        for (String key : List.of("spaceBefore", "spaceAfter", "indent")) optionalNumber(item, key, 0, 200);
        if (!item.containsKey("runs")) return;
        if (!(item.get("runs") instanceof List<?> runList)) throw invalid("서식 구간 목록을 확인해 주세요.");
        StringBuilder text = new StringBuilder();
        for (Object value : runList) {
            if (!(value instanceof Map<?, ?> run) || !(run.get("text") instanceof String part)) {
                throw invalid("서식 구간에 문자를 입력해 주세요.");
            }
            validateRun(run);
            text.append(part);
        }
        if (!text.toString().equals(item.get("text"))) throw invalid("문단과 서식 구간의 내용이 다릅니다.");
    }

    /**
     * 카드 항목과 부분 서식의 공통 속성을 검사한다.
     * @param run 개별 서식
     */
    private static void validateRun(Map<?, ?> run) {
        optionalNumber(run, "fontSize", 6, 72);
        optionalNumber(run, "letterSpacing", -1, 20);
        for (String key : List.of("bold", "italic", "underline", "strike")) {
            if (run.containsKey(key) && !(run.get(key) instanceof Boolean)) throw invalid("글자 서식을 확인해 주세요.");
        }
        if (run.containsKey("highlight") && (!(run.get("highlight") instanceof String color)
                || !COLOR.matcher(color).matches())) throw invalid("형광펜 색상을 확인해 주세요.");
    }

    /**
     * 입력된 수치만 허용 범위를 검사한다.
     * @param source 서식 객체
     * @param key 속성명
     * @param min 최솟값
     * @param max 최댓값
     */
    private static void optionalNumber(Map<?, ?> source, String key, double min, double max) {
        if (source.containsKey(key)) number(source.get(key), min, max);
    }

    /**
     * 입력된 선택 항목을 검사한다.
     * @param source 서식 객체
     * @param key 속성명
     * @param allowed 허용된 값
     */
    private static void oneOf(Map<?, ?> source, String key, Set<String> allowed) {
        if (source.containsKey(key) && (!(source.get(key) instanceof String value) || !allowed.contains(value))) {
            throw invalid("지원하지 않는 문단 또는 구분선 서식입니다.");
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

package com.moon.catchup.service.export;

import static com.moon.catchup.domain.export.DocumentBlockBoundsVo.POINTS_PER_MILLIMETER;
import static com.moon.catchup.domain.export.DocumentBlockBoundsVo.fields;
import static com.moon.catchup.domain.export.DocumentBlockBoundsVo.number;

import java.io.IOException;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import com.moon.catchup.domain.export.DocumentBlockBoundsVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.export.DocumentParagraphVo;
import com.moon.catchup.domain.export.DocumentParagraphVo.RunVo;
import com.moon.catchup.domain.export.DocumentTextStyleVo;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

/**
 * 자유 배치의 문단, 구분선과 카드 내용을 같은 글꼴과 단위로 측정한다.
 *
 * <p>PDF에는 줄을 구성하는 각 서식 구간을 전달하고 Word에는 해당 위치의 편집 가능한 문단을
 * 전달한다. 좌표는 블록 안쪽의 왼쪽 위를 원점으로 하며, 측정만 할 때는 출력기를 사용하지 않는다.
 */
public final class RichTextLayout {

    /** 포인트 단위로 계산이 끝난 텍스트와 장식의 형식별 기록을 담당한다. */
    public interface Painter {
        /** PDF에 한 줄의 일부를 그린다. */
        default void fragment(RunVo run, String text, float left, float top, float width, float height,
                              float spacing) throws IOException {
        }

        /** Word에 편집할 수 있는 한 문단을 쓴다. */
        default void paragraph(DocumentParagraphVo paragraph, float left, float top, float width, float height) {
        }

        /** 구분선의 색, 두께, 선 종류를 적용한다. */
        void divider(Map<?, ?> item, float top, float width, float thickness) throws IOException;

        /** 카드와 내부 항목을 그리기 전에 바탕을 채운다. */
        void card(String color, float top, float width, float height, float radius) throws IOException;

        /** 현재 카드에만 적용한 서식을 해제한다. */
        default void endCard() {
        }
    }

    private final PDType0Font font;
    private final DocumentTextStyleVo body;
    private final Map<?, ?> common;
    private final float width;
    private float horizontalExcess;
    private float totalHeight;
    private float heightLimit;
    private int overflowLines;

    /**
     * 블록별 공통 글꼴과 유효한 본문 너비를 설정한다.
     * @param font 출력용 글꼴
     * @param body 블록 본문 서식
     * @param common 공통 카드 서식
     * @param width 안쪽 너비
     */
    private RichTextLayout(PDType0Font font, DocumentTextStyleVo body, Map<?, ?> common, float width) {
        this.font = font;
        this.body = body;
        this.common = common;
        this.width = width;
    }

    /**
     * 본문이 디자인을 작성했을 때와 다르면 저장된 새 본문만 일반 텍스트로 출력한다.
     * @param page 출력 페이지
     * @param text 가이드 본문 또는 기본 텍스트
     * @return 서식을 적용해도 되는 콘텐츠 목록
     */
    public static List<?> content(PageVo page, TextVo text) {
        Map<?, ?> block = DocumentBlockBoundsVo.block(page, text);
        if (block.get("content") instanceof List<?> items && !items.isEmpty()
                && text.getText().equals(DocumentExportInputReader.getDefaultContent(block))) {
            return items;
        }
        return List.of();
    }

    /**
     * 한 블록의 모든 내용을 배치하고 경계를 넘어간 거리를 계산한다.
     * @param font 실제 출력용 글꼴
     * @param page 원본 페이지
     * @param element 가이드 본문
     * @param bounds 테두리 및 여백을 뺀 영역
     * @param painter 형식별 출력기. 검사만 할 때는 null
     * @return 가로·세로 중 더 큰 초과 거리(포인트)
     * @throws IOException 사용한 글자가 글꼴에 없거나 출력에 실패한 경우
     */
    public static float layout(PDType0Font font, PageVo page, TextVo element, DocumentBlockBoundsVo bounds,
                               Painter painter) throws IOException {
        RichTextLayout result = measure(font, page, element, bounds, painter);
        return Math.max(result.horizontalExcess, result.totalHeight - bounds.getHeight());
    }

    /**
     * 실제 출력과 동일한 줄바꿈으로 사용 높이와 경계를 벗어난 줄을 계산한다.
     * @param font PDF 출력 글꼴
     * @param page 서식을 가진 페이지
     * @param element 대상 본문
     * @param bounds 사용 가능 영역
     * @param painter 출력하지 않을 때 null
     * @return 한 블록의 배치 결과
     * @throws IOException 글꼴이나 쓰기 실패
     */
    public static RichTextLayout measure(PDType0Font font, PageVo page, TextVo element,
                                         DocumentBlockBoundsVo bounds, Painter painter) throws IOException {
        RichTextLayout layout = new RichTextLayout(font, DocumentTextStyleVo.of(page, element),
                fields(page.getDesign(), "commonStyle"), bounds.getWidth());
        layout.heightLimit = bounds.getHeight();
        float top = 0;
        int ordinal = 0;
        for (Object value : content(page, element)) {
            if (!(value instanceof Map<?, ?> item)) {
                continue;
            }
            if ("AREA".equals(item.get("type"))) continue;
            ordinal = "NUMBER".equals(item.get("list")) ? ordinal + 1 : 0;
            if ("DIVIDER".equals(item.get("type"))) {
                float thickness = number(item, "width", 1);
                if (painter != null) {
                    painter.divider(item, top + 4, layout.width, thickness);
                }
                top += thickness + 8;
            } else if ("TEXT".equals(item.get("type"))) {
                String prefix = ordinal > 0 ? ordinal + ". " : "BULLET".equals(item.get("list")) ? "• " : "";
                DocumentParagraphVo paragraph = DocumentParagraphVo.of(item, prefix, layout.body);
                top = layout.paragraph(paragraph, 0, top, layout.width, painter);
            } else {
                float bottom = layout.card(item, top, null);
                if (painter != null) {
                    Map<?, ?> style = fields(item, "style");
                    String color = style.get("backgroundColor") instanceof String specific ? specific
                            : Objects.toString(layout.common.get("cardColor"), "#eef4ff");
                    float radius = number(style, "radius", number(layout.common, "radius", 2));
                    painter.card(color, top, layout.width, bottom - top, radius * POINTS_PER_MILLIMETER);
                    layout.card(item, top, painter);
                    painter.endCard();
                }
                top = bottom;
            }
        }
        layout.totalHeight = top;
        return layout;
    }

    /** @return 문단 여백을 포함한 전체 높이(pt) */
    public float getTotalHeight() {
        return this.totalHeight;
    }

    /** @return 가로 초과 또는 장식만 넘친 경우에도 최소 한 줄로 표시하는 초과량 */
    public int getOverflowLines() {
        return this.horizontalExcess > 0 || this.totalHeight > this.heightLimit ? Math.max(1, this.overflowLines) : 0;
    }

    /**
     * 카드 제목을 전체 너비로 쓴 다음 이름과 값을 한 묶음으로 유지한다.
     * @param item 카드의 구조와 개별 서식
     * @param top 카드 위쪽
     * @param painter 출력기 또는 측정 시 null
     * @return 다음 요소를 배치할 위치
     * @throws IOException 글꼴 측정 또는 출력 실패 시
     */
    private float card(Map<?, ?> item, float top, Painter painter) throws IOException {
        float padding = this.body.getFontSize() * 0.6f;
        float gap = number(this.common, "gap", 3) * POINTS_PER_MILLIMETER;
        float innerWidth = this.width - 2 * padding;
        float cursor = top + padding;
        List<?> items = item.get("items") instanceof List<?> values ? values : List.of();
        if (item.get("title") instanceof String title && !title.isEmpty()) {
            Map<Object, Object> style = new HashMap<>(fields(item, "titleStyle"));
            style.putIfAbsent("bold", true);
            style.putIfAbsent("color", this.common.get("accentColor"));
            DocumentParagraphVo heading = DocumentParagraphVo.card(List.of(RunVo.of(title, style, this.body)));
            cursor = this.paragraph(heading, padding, cursor, innerWidth, painter) + (items.isEmpty() ? 0 : gap);
        }
        boolean row = "ROW".equals(item.get("direction")) && items.size() > 1;
        float cellWidth = row ? (innerWidth - gap * (items.size() - 1)) / items.size() : innerWidth;
        float bottom = cursor;
        int index = 0;
        for (Object entry : items) {
            if (!(entry instanceof Map<?, ?> field)) {
                continue;
            }
            String label = Objects.toString(field.get("label"), "");
            String value = Objects.toString(field.get("value"), "");
            if ("TABLE".equals(item.get("variant")) && index > 0 && !row && painter != null) {
                painter.divider(Map.of("color", Objects.toString(this.common.get("dividerColor"), "#bbbbbb")),
                        bottom + gap / 2, this.width, 0.5f);
            }
            if ("TIMELINE".equals(item.get("variant")) && !row) label = "• " + label;
            if (item.containsKey("variant") && !row && !label.isEmpty()) {
                float labelWidth = (innerWidth - gap) * ("COLUMNS".equals(item.get("variant")) ? 0.5f : 0.32f);
                float rowTop = index == 0 ? cursor : bottom + gap;
                DocumentParagraphVo name = DocumentParagraphVo.card(List.of(
                        RunVo.of(label, fields(field, "labelStyle"), this.body)));
                DocumentParagraphVo detail = DocumentParagraphVo.card(List.of(
                        RunVo.of(value, fields(field, "valueStyle"), this.body)));
                bottom = Math.max(this.paragraph(name, padding, rowTop, labelWidth, painter),
                        this.paragraph(detail, padding + labelWidth + gap, rowTop, innerWidth - labelWidth - gap, painter));
                index++;
                continue;
            }
            String separator = label.isEmpty() || value.isEmpty() ? "" : " ";
            DocumentParagraphVo metric = DocumentParagraphVo.card(List.of(
                    RunVo.of(label + separator, fields(field, "labelStyle"), this.body),
                    RunVo.of(value, fields(field, "valueStyle"), this.body)));
            float x = padding + (row ? index * (cellWidth + gap) : 0);
            float y = row || index == 0 ? cursor : bottom + gap;
            bottom = Math.max(bottom, this.paragraph(metric, x, y, cellWidth, painter));
            index++;
        }
        return bottom + padding;
    }

    /**
     * 글꼴 폭과 자간으로 줄바꿈을 정하고 강제 개행은 문단 간격 없이 보존한다.
     * @param paragraph 하나의 문단
     * @param x 시작 위치
     * @param y 시작 높이
     * @param width 허용 너비
     * @param painter 출력기 또는 측정 시 null
     * @return 문단 뒤 간격까지 반영한 다음 위치
     * @throws IOException 글꼴에 없는 문자 또는 출력 실패 시
     */
    private float paragraph(DocumentParagraphVo paragraph, float x, float y, float width, Painter painter)
            throws IOException {
        StringBuilder text = new StringBuilder();
        List<RunVo> styleList = new ArrayList<>();
        for (RunVo run : paragraph.getRunList()) {
            text.append(run.getText());
            for (int index = 0; index < run.getText().length(); index++) {
                styleList.add(run);
            }
        }
        String source = text.toString();
        float[] advances = new float[source.length() + 1];
        float room = width - paragraph.getIndent();
        float start = y + paragraph.getSpaceBefore();
        float cursor = start;
        int lineStart = 0;
        int wordBreak = 0;
        BreakIterator breaks = BreakIterator.getLineInstance(Locale.KOREAN);
        breaks.setText(source);
        for (int index = 0; index < source.length();) {
            int next = source.offsetByCodePoints(index, 1);
            RunVo run = styleList.get(index);
            if (source.charAt(index) == '\n') {
                cursor += this.line(paragraph, source, styleList, advances, lineStart, index,
                        x, cursor, room, false, painter);
                lineStart = next;
                advances[next] = advances[index];
            } else {
                float glyph = this.glyphWidth(source.substring(index, next), run);
                advances[next] = advances[index] + glyph;
                if (index > lineStart && advances[next] - advances[lineStart] > room) {
                    int end = wordBreak > lineStart ? wordBreak : index;
                    cursor += this.line(paragraph, source, styleList, advances, lineStart, end,
                            x, cursor, room, true, painter);
                    lineStart = end;
                    continue;
                }
                this.horizontalExcess = Math.max(this.horizontalExcess, glyph - room);
                if (breaks.isBoundary(next)) {
                    wordBreak = next;
                }
            }
            index = next;
        }
        cursor += this.line(paragraph, source, styleList, advances, lineStart, source.length(),
                x, cursor, room, false, painter);
        if (painter != null) {
            painter.paragraph(paragraph, x, start, width, cursor - start);
        }
        return cursor + paragraph.getSpaceAfter();
    }

    /**
     * 실제 PDF 글꼴로 문자 하나와 그 뒤의 자간을 측정한다.
     * @param glyph 유니코드 문자
     * @param run 적용할 크기와 자간
     * @return 문자 진행 폭
     * @throws IOException 글꼴에서 지원하지 않는 문자인 경우
     */
    private float glyphWidth(String glyph, RunVo run) throws IOException {
        try {
            return this.font.getStringWidth(glyph) * run.getSize() / 1000 + run.getSpacing();
        } catch (IllegalArgumentException failure) {
            throw new IOException("PDF font cannot encode rich text", failure);
        }
    }

    /**
     * 한 줄의 최대 글자 크기로 높이를 정하고, 같은 스타일 구간을 묶어 정렬한다.
     * @param paragraph 문단 설정
     * @param source 본문
     * @param styleList 각 위치의 스타일
     * @param advances 누적 문자 너비
     * @param start 줄 시작
     * @param end 줄 끝 다음 위치
     * @param x 문단 왼쪽
     * @param top 줄 위쪽
     * @param room 들여쓰기를 뺀 폭
     * @param softWrap 자동 줄바꿈 여부
     * @param painter 출력기 또는 측정 시 null
     * @return 줄 높이
     * @throws IOException 출력에 실패한 경우
     */
    private float line(DocumentParagraphVo paragraph, String source, List<RunVo> styleList, float[] advances,
                       int start, int end, float x, float top, float room, boolean softWrap, Painter painter)
            throws IOException {
        float size = start == end ? this.body.getFontSize() : 0;
        for (int index = start; index < end; index++) {
            size = Math.max(size, styleList.get(index).getSize());
        }
        float height = size * paragraph.getLineHeight();
        if (top + height > this.heightLimit && painter == null) this.overflowLines++;
        if (painter == null || start == end) {
            return height;
        }
        float remainder = Math.max(0, room - (advances[end] - advances[start]));
        int gaps = source.codePointCount(start, end) - 1;
        float stretch = softWrap && "JUSTIFY".equals(paragraph.getAlign()) && gaps > 0 ? remainder / gaps : 0;
        float left = x + paragraph.getIndent() + switch (paragraph.getAlign()) {
            case "RIGHT" -> remainder;
            case "CENTER" -> remainder / 2;
            default -> 0;
        };
        for (int index = start; index < end;) {
            RunVo run = styleList.get(index);
            int stop = index + 1;
            while (stop < end && styleList.get(stop) == run) {
                stop++;
            }
            float width = advances[stop] - advances[index] + stretch * source.codePointCount(index, stop);
            painter.fragment(run, source.substring(index, stop), left, top, width, height, run.getSpacing() + stretch);
            left += width;
            index = stop;
        }
        return height;
    }
}

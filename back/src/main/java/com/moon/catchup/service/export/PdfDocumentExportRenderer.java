package com.moon.catchup.service.export;

import java.awt.Color;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;

import com.moon.catchup.config.document.DocumentRenderingSettings;
import com.moon.catchup.domain.export.DocumentBlockBoundsVo;
import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentOverflowVo;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TableVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.export.DocumentParagraphVo.RunVo;
import com.moon.catchup.domain.export.DocumentTextStyleVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.util.Matrix;
import org.springframework.stereotype.Component;

/**
 * 문서의 읽기 순서를 유지하며 한글 본문, 표, 이미지와 그림 설명을 단일 PDF에 기록한다.
 *
 * <p>그리드 블록은 원래 좌표에 고정하고 미리보기에서 넘친 부분은 블록 경계로 자른다.
 * 다운로드 전에는 {@link #inspect}로 초과 여부를 확인한다. 이미지의 비율을 유지하고 중앙에 놓는다.
 *
 * <p>배치 정보가 없는 문단형 문서는 20 mm 여백 안에서 흐름에 따라 배치하고 그림 아래에
 * 설명을 기록한다. 내용이 길면 같은 방향의 페이지를 추가한다. 기본 용지는 세로 A4다.
 *
 * <p>표의 연속 페이지에는 머리글을 반복한다. 머리글과 함께 한 페이지에 들어가는 행은
 * 통째로 배치하고, 그보다 긴 행만 셀의 줄 단위로 나눈다. 머리글이 페이지를 넘거나
 * 본문 한 줄도 함께 배치할 수 없으면 머리글은 줄 단위로 한 번만 출력한다.
 */
@Component
public class PdfDocumentExportRenderer implements DocumentExportRenderer {
    private static final float POINTS_PER_MILLIMETER = 72f / 25.4f;
    private static final float MARGIN = DocumentRenderingSettings.PAGE_MARGIN_MILLIMETERS * POINTS_PER_MILLIMETER;
    private static final float CELL_PADDING = 4;
    // 세로 A4의 기본 한 행에 머리글과 본문 한 줄씩을 함께 담는다.
    private static final float GRID_CELL_PADDING = 3;
    private static final float ELEMENT_GAP = 8;

    /**
     * 입력 순서에 따라 지정된 임시 파일 하나에 PDF를 저장하고 열린 자원을 닫는다.
     *
     * @param input 서비스에서 검증한 문서
     * @param format PDF 출력 형식
     * @param outputFileList 요청에서 할당한 임시 파일 목록
     * @throws IOException 글꼴, 이미지 또는 PDF 기록을 처리할 수 없는 경우
     * @throws IllegalArgumentException 출력 형식이 PDF가 아닌 경우
     */
    @Override
    public void render(DocumentExportInputVo input, DocumentExportFormat format, List<Path> outputFileList)
            throws IOException {
        if (format != DocumentExportFormat.PDF) {
            throw new IllegalArgumentException("PDF renderer requires PDF format");
        }
        try (PDDocument document = new PDDocument(); InputStream fontStream = DocumentRenderingSettings.openKoreanFont()) {
            document.getDocumentInformation().setTitle(input.getTitle());
            PDType0Font font = PDType0Font.load(document, fontStream, true);
            try (PageLayout layout = new PageLayout(document, font)) {
                for (PageVo page : input.getPages()) {
                    layout.writePage(page);
                }
            }
            document.save(outputFileList.getFirst().toFile());
        }
    }

    /**
     * 출력 글꼴과 동일한 줄바꿈을 적용해 고정 블록의 영역 초과를 검사한다.
     *
     * <p>이미지는 비율에 맞게 들어가므로 디코딩하지 않는다. 문단형 페이지는 자동으로
     * 이어지므로 제외한다. 파일이나 PDF 페이지를 생성하지 않는다.
     *
     * @param input 출력할 페이지 목록과 요소
     * @return 원본 페이지와 블록별로 가로·세로 초과량 중 큰 값이 양수인 항목
     * @throws IOException 글꼴을 읽을 수 없거나 글꼴에서 지원하지 않는 문자가 있는 경우
     */
    public List<DocumentOverflowVo> inspect(DocumentExportInputVo input) throws IOException {
        List<DocumentOverflowVo> overflowList = new ArrayList<>();
        try (PDDocument document = new PDDocument(); InputStream fontStream = DocumentRenderingSettings.openKoreanFont();
                PageLayout layout = new PageLayout(document, PDType0Font.load(document, fontStream, true))) {
            for (PageVo page : input.getPages()) {
                for (ElementVo element : page.getElements()) {
                    DocumentBlockBoundsVo frame = DocumentBlockBoundsVo.of(page, element);
                    if (frame != null) {
                        float excess = layout.layoutBlock(page, element, frame);
                        if (excess > 0) {
                            overflowList.add(DocumentOverflowVo.of(page.getPageNumber(), element.getBlockId(), excess));
                        }
                    }
                }
            }
        }
        return List.copyOf(overflowList);
    }

    /** 원문 기준 URL 범위를 보존해 줄이 바뀌어도 각 조각에 같은 링크를 연결한다. */
    private static final class WrappedLine {
        private final String text;
        private final int offset;
        private final List<MatchResult> linkList = new ArrayList<>();

        /**
         * 줄 끝 공백을 제외하고 현재 줄과 겹친 URL을 담는다.
         * @param paragraph 줄바꿈 전 원문
         * @param start 원문에서 시작하는 위치
         * @param end 다음 줄 시작 위치
         * @param links 다음 링크를 가리키거나 마지막 검색을 끝낸 매처
         */
        private WrappedLine(String paragraph, int start, int end, Matcher links) {
            this.text = paragraph.substring(start, end).stripTrailing();
            this.offset = start;
            while (links.hasMatch() && links.start() < end) {
                this.linkList.add(links.toMatchResult());
                if (links.end() > end) {
                    break;
                }
                links.find();
            }
        }
    }

    /** 한 변환의 현재 PDF 페이지와 요소별 세로 배치를 관리한다. */
    private static final class PageLayout implements AutoCloseable, RichTextLayout.Painter {
        private final PDDocument document;
        private final PDType0Font font;
        private PDRectangle pageSize;
        private PDPageContentStream content;
        private float cursor;
        private float fontSize = 11;
        private float lineHeight = 16;
        private float horizontalExcess;
        private PDRectangle clipBounds;

        private PageLayout(PDDocument document, PDType0Font font) {
            this.document = document;
            this.font = font;
        }

        private void writePage(PageVo page) throws IOException {
            TemplatePageOrientation orientation = page.getOrientation() == null
                    ? TemplatePageOrientation.PORTRAIT : page.getOrientation();
            this.pageSize = new PDRectangle(orientation.getWidth() * POINTS_PER_MILLIMETER,
                    orientation.getHeight() * POINTS_PER_MILLIMETER);
            this.fontSize = 11;
            this.lineHeight = 16;
            this.startPage();
            this.drawDecoration(DocumentDecoration.page(page, false));
            for (ElementVo element : DocumentBlockBoundsVo.drawingOrder(page)) {
                DocumentBlockBoundsVo frame = DocumentBlockBoundsVo.of(page, element);
                if (frame != null) {
                    this.drawDecoration(DocumentDecoration.block(DocumentBlockBoundsVo.style(page, element), frame));
                    this.layoutBlock(page, element, frame);
                    continue;
                }
                switch (element) {
                    case TextVo text -> this.writeLines(this.wrap(text.getText(), this.contentWidth()));
                    case TableVo table -> this.writeTable(table);
                    case ImageVo image -> this.writeImage(image);
                }
                this.cursor -= ELEMENT_GAP;
            }
        }

        /**
         * 래스터 장식을 현재 레이어의 텍스트와 이미지보다 먼저 배치한다.
         * @param decoration 용지 또는 블록 장식. 비어 있으면 건너뛴다.
         * @throws IOException PDF에 장식을 기록할 수 없는 경우
         */
        private void drawDecoration(DocumentDecoration decoration) throws IOException {
            if (decoration == null) {
                return;
            }
            PDImageXObject picture = LosslessFactory.createFromImage(this.document, decoration.getImage());
            float height = decoration.getHeight();
            this.content.drawImage(picture, decoration.getLeft(),
                    this.pageSize.getHeight() - decoration.getTop() - height, decoration.getWidth(), height);
        }

        /**
         * 내용 스트림이 열려 있으면 그리드 경계에 맞춰 그리고, 없으면 같은 계산으로 크기만 구한다.
         * @param page 원본 페이지
         * @param element 배치 정보가 있는 출력 요소
         * @param frame 여백과 테두리를 포함한 블록 외곽
         * @return 블록의 가로 또는 세로 초과 길이 중 최댓값
         * @throws IOException 출력 요소를 해석하거나 기록할 수 없는 경우
         */
        private float layoutBlock(PageVo page, ElementVo element, DocumentBlockBoundsVo frame) throws IOException {
            if (element instanceof TextVo text && text.getText().isEmpty() && RichTextLayout.content(page, text).isEmpty()) {
                return 0;
            }
            DocumentTextStyleVo textStyle = DocumentTextStyleVo.of(page, element);
            this.fontSize = textStyle.getFontSize();
            this.lineHeight = page.getDesign().isEmpty() ? 16 : this.fontSize * 1.5f;
            DocumentBlockBoundsVo bounds = frame.contentBounds(page, element);
            if (bounds.getWidth() <= 0 || bounds.getHeight() <= 0) {
                return this.lineHeight;
            }
            if (this.content == null && element instanceof ImageVo) {
                return 0;
            }
            this.horizontalExcess = 0;
            float top = this.content == null ? 0 : this.pageSize.getHeight() - bounds.getTop();
            this.cursor = top;
            if (this.content != null) {
                this.clipBounds = new PDRectangle(bounds.getLeft(), top - bounds.getHeight(),
                        bounds.getWidth(), bounds.getHeight());
                this.content.saveGraphicsState();
                Color color = Color.decode("#" + textStyle.getColor());
                this.content.setNonStrokingColor(color);
                if (textStyle.isBold()) {
                    this.content.setStrokingColor(color);
                    this.content.setLineWidth(this.fontSize / 35);
                    this.content.setRenderingMode(RenderingMode.FILL_STROKE);
                }
                this.content.addRect(bounds.getLeft(), this.clipBounds.getLowerLeftY(),
                        bounds.getWidth(), bounds.getHeight());
                this.content.clip();
            }
            switch (element) {
                case TextVo text -> {
                    if (!RichTextLayout.content(page, text).isEmpty()) {
                        this.horizontalExcess = RichTextLayout.layout(this.font, page, text, bounds,
                                this.content == null ? null : this);
                        break;
                    }
                    for (WrappedLine line : this.wrap(text.getText(), bounds.getWidth())) {
                        if (this.content != null && this.cursor > this.clipBounds.getLowerLeftY()) {
                            this.drawLine(line, bounds.getLeft(), this.cursor);
                        }
                        this.cursor -= this.lineHeight;
                    }
                }
                case TableVo table -> this.layoutGridTable(table, bounds);
                case ImageVo image -> this.drawCenteredImage(image, bounds);
            }
            if (this.content != null) {
                this.content.restoreGraphicsState();
                this.clipBounds = null;
            }
            return Math.max(this.horizontalExcess, top - this.cursor - bounds.getHeight());
        }

        /**
         * 표의 모든 행을 같은 열 너비로 계산하고 경계의 안쪽만 그린다.
         * @param table 원본 머리글과 본문 셀
         * @param bounds 표 블록의 위치와 크기
         * @throws IOException 셀의 글꼴 측정 또는 출력에 실패한 경우
         */
        private void layoutGridTable(TableVo table, DocumentBlockBoundsVo bounds) throws IOException {
            int columnCount = Math.max(table.getHeader().size(),
                    table.getRows().stream().mapToInt(List::size).max().orElse(0));
            if (columnCount == 0) {
                return;
            }
            float columnWidth = bounds.getWidth() / columnCount;
            float cellPadding = Math.min(GRID_CELL_PADDING, columnWidth / 8);
            for (int index = table.getHeader().isEmpty() ? 0 : -1; index < table.getRows().size(); index++) {
                List<String> row = index < 0 ? table.getHeader() : table.getRows().get(index);
                List<List<WrappedLine>> cellList = this.wrapRow(row, columnWidth - 2 * cellPadding);
                int lines = Math.max(1, lineCount(cellList));
                if (this.content != null && this.cursor > this.clipBounds.getLowerLeftY()) {
                    this.drawRow(cellList, 0, lines, columnCount, columnWidth, cellPadding);
                } else {
                    this.cursor -= this.rowHeight(lines, cellPadding);
                }
            }
        }

        /**
         * 원본 비율로 이미지를 블록에 맞추고 남는 공간을 양쪽에 균등하게 배분한다.
         * @param image 원본 이미지
         * @param bounds 이미지 영역
         * @throws IOException 원본을 읽거나 그릴 수 없는 경우
         */
        private void drawCenteredImage(ImageVo image, DocumentBlockBoundsVo bounds) throws IOException {
            PDImageXObject picture = this.readImage(image);
            float scale = Math.min(bounds.getWidth() / picture.getWidth(), bounds.getHeight() / picture.getHeight());
            float width = picture.getWidth() * scale;
            float height = picture.getHeight() * scale;
            this.content.drawImage(picture, bounds.getLeft() + (bounds.getWidth() - width) / 2,
                    this.cursor - (bounds.getHeight() + height) / 2, width, height);
        }

        private void startPage() throws IOException {
            this.close();
            PDPage page = new PDPage(this.pageSize);
            this.document.addPage(page);
            this.content = new PDPageContentStream(this.document, page);
            this.cursor = this.pageSize.getHeight() - MARGIN;
        }

        private float contentWidth() {
            return this.pageSize.getWidth() - 2 * MARGIN;
        }

        private float availableHeight() {
            return this.cursor - MARGIN;
        }

        private float pageContentHeight() {
            return this.pageSize.getHeight() - 2 * MARGIN;
        }

        private void writeLines(List<WrappedLine> lineList) throws IOException {
            for (WrappedLine line : lineList) {
                if (this.availableHeight() < this.lineHeight) {
                    this.startPage();
                }
                this.drawLine(line, MARGIN, this.cursor);
                this.cursor -= this.lineHeight;
            }
        }

        private void drawLine(WrappedLine line, float left, float top) throws IOException {
            if (line.text.isEmpty()) {
                return;
            }
            this.content.beginText();
            this.content.setFont(this.font, this.fontSize);
            this.content.newLineAtOffset(left, top - this.fontSize);
            this.content.showText(line.text);
            this.content.endText();
            for (MatchResult link : line.linkList) {
                this.addLink(line, link, left, top);
            }
        }

        /**
         * 현재 줄에 보이는 URL 범위에만 PDF URI 주석을 연결한다.
         * @param line 줄바꿈 후 본문
         * @param link 원본에 나타난 전체 URL
         * @param left 줄의 왼쪽 좌표
         * @param top 줄의 위쪽 좌표
         * @throws IOException 문자 폭 계산 또는 주석 추가에 실패한 경우
         */
        private void addLink(WrappedLine line, MatchResult link, float left, float top) throws IOException {
            String target = DocumentLinks.getTarget(link.group());
            if (target == null) {
                return;
            }
            int start = Math.max(0, link.start() - line.offset);
            int end = Math.min(line.text.length(), link.end() - line.offset);
            float x = left + this.textWidth(line.text.substring(0, start));
            float right = left + this.textWidth(line.text.substring(0, end));
            float bottom = top - this.lineHeight;
            this.addLink(target, x, top, right, bottom);
        }

        /**
         * 가시 범위 안에 링크 영역만 남기고 PDF 페이지에 등록한다.
         * @param target 검증된 URL
         * @param x 왼쪽
         * @param top 위쪽
         * @param right 오른쪽
         * @param bottom 아래쪽
         * @throws IOException 주석 저장에 실패한 경우
         */
        private void addLink(String target, float x, float top, float right, float bottom) throws IOException {
            if (this.clipBounds != null) {
                right = Math.min(right, this.clipBounds.getUpperRightX());
                bottom = Math.max(bottom, this.clipBounds.getLowerLeftY());
            }
            if (x >= right || bottom >= top) {
                return;
            }
            PDActionURI action = new PDActionURI();
            action.setURI(target);
            PDAnnotationLink annotation = new PDAnnotationLink();
            annotation.setAction(action);
            annotation.setRectangle(new PDRectangle(x, bottom, right - x, top - bottom));
            COSArray border = new COSArray();
            border.add(COSInteger.ZERO);
            border.add(COSInteger.ZERO);
            border.add(COSInteger.ZERO);
            annotation.setBorder(border);
            this.document.getPage(this.document.getNumberOfPages() - 1).getAnnotations().add(annotation);
        }

        /** {@inheritDoc} */
        @Override
        public void fragment(RunVo run, String text, float left, float top, float width, float height,
                             float spacing) throws IOException {
            if (top >= this.clipBounds.getHeight()) {
                return;
            }
            float x = this.clipBounds.getLowerLeftX() + left;
            float y = this.clipBounds.getUpperRightY() - top;
            float baseline = y - height * 0.8f;
            float size = run.getSize();
            this.content.saveGraphicsState();
            if (run.getHighlight() != null) {
                this.content.setNonStrokingColor(Color.decode("#" + run.getHighlight()));
                this.content.addRect(x, y - height, width, height);
                this.content.fill();
            }
            Color color = Color.decode("#" + run.getColor());
            this.content.setNonStrokingColor(color);
            this.content.setStrokingColor(color);
            this.content.setLineWidth(size / 35);
            this.content.beginText();
            this.content.setRenderingMode(run.isBold() ? RenderingMode.FILL_STROKE : RenderingMode.FILL);
            this.content.setCharacterSpacing(spacing);
            this.content.setFont(this.font, size);
            this.content.setTextMatrix(new Matrix(1, 0, run.isItalic() ? 0.2f : 0, 1, x, baseline));
            this.content.showText(text);
            this.content.endText();
            this.content.setLineWidth(Math.max(0.5f, size / 18));
            if (run.isUnderline()) {
                this.stroke(x, baseline - size * 0.1f, width);
            }
            if (run.isStrike()) {
                this.stroke(x, baseline + size * 0.3f, width);
            }
            this.content.restoreGraphicsState();
            String target = run.getHref() == null ? null : DocumentLinks.getTarget(run.getHref());
            if (target != null) {
                this.addLink(target, x, y, x + width, y - height);
            }
        }

        /**
         * 설정된 선 모양으로 수평선을 그린다.
         * @param x 시작점
         * @param y 기준선
         * @param width 선 길이
         * @throws IOException PDF 기록에 실패한 경우
         */
        private void stroke(float x, float y, float width) throws IOException {
            this.content.moveTo(x, y);
            this.content.lineTo(x + width, y);
            this.content.stroke();
        }

        /** {@inheritDoc} */
        @Override
        public void divider(Map<?, ?> item, float top, float width, float thickness) throws IOException {
            if (top >= this.clipBounds.getHeight()) {
                return;
            }
            float x = this.clipBounds.getLowerLeftX();
            float y = this.clipBounds.getUpperRightY() - top;
            String style = item.get("style") instanceof String value ? value : "SOLID";
            this.content.saveGraphicsState();
            this.content.setStrokingColor(item.get("color") instanceof String color && color.startsWith("#")
                    ? Color.decode(color) : Color.BLACK);
            if ("DASHED".equals(style)) {
                this.content.setLineDashPattern(new float[]{4 * thickness, 2 * thickness}, 0);
            } else if ("DOTTED".equals(style)) {
                this.content.setLineDashPattern(new float[]{thickness, thickness}, 0);
            }
            if ("DOUBLE".equals(style)) {
                this.content.setLineWidth(thickness / 3);
                this.stroke(x, y - thickness / 6, width);
                this.stroke(x, y - 5 * thickness / 6, width);
            } else {
                this.content.setLineWidth(thickness);
                this.stroke(x, y - thickness / 2, width);
            }
            this.content.restoreGraphicsState();
        }

        /** {@inheritDoc} */
        @Override
        public void card(String color, float top, float width, float height, float radius) throws IOException {
            if (top >= this.clipBounds.getHeight() || !color.matches("#[0-9a-fA-F]{6}")) {
                return;
            }
            float x = this.clipBounds.getLowerLeftX();
            float y = this.clipBounds.getUpperRightY() - top - height;
            float right = x + width;
            float upper = y + height;
            float r = Math.min(radius, Math.min(width, height) / 2);
            float offset = r * 0.55228475f;
            this.content.saveGraphicsState();
            this.content.setNonStrokingColor(Color.decode(color));
            this.content.moveTo(x + r, y);
            this.content.lineTo(right - r, y);
            this.content.curveTo(right - r + offset, y, right, y + r - offset, right, y + r);
            this.content.lineTo(right, upper - r);
            this.content.curveTo(right, upper - r + offset, right - r + offset, upper, right - r, upper);
            this.content.lineTo(x + r, upper);
            this.content.curveTo(x + r - offset, upper, x, upper - r + offset, x, upper - r);
            this.content.lineTo(x, y + r);
            this.content.curveTo(x, y + r - offset, x + r - offset, y, x + r, y);
            this.content.fill();
            this.content.restoreGraphicsState();
        }

        /**
         * 문단형과 그리드형 문서의 원본 이미지를 읽는다.
         * @param image 출력할 원본
         * @return PDF에서 그릴 이미지 객체
         * @throws IOException 지원하지 않는 형식이거나 이미지가 손상된 경우
         */
        private PDImageXObject readImage(ImageVo image) throws IOException {
            try {
                return PDImageXObject.createFromByteArray(this.document, image.getBytes(), null);
            } catch (IllegalArgumentException failure) {
                throw new IOException("PDF cannot decode document image", failure);
            }
        }

        private void writeImage(ImageVo image) throws IOException {
            PDImageXObject picture = this.readImage(image);
            List<WrappedLine> captionList = image.getAlt() == null || image.getAlt().isBlank()
                    ? List.of() : this.wrap(image.getAlt(), this.contentWidth());
            int captionLinesOnImagePage = Math.min(captionList.size(), (int) (this.pageContentHeight() / (2 * this.lineHeight)));
            float captionHeight = captionLinesOnImagePage * this.lineHeight;
            float scale = Math.min(1, Math.min(this.contentWidth() / picture.getWidth(),
                    (this.pageContentHeight() - captionHeight) / picture.getHeight()));
            float imageHeight = picture.getHeight() * scale;
            if (this.availableHeight() < imageHeight + captionHeight) {
                this.startPage();
            }
            this.content.drawImage(picture, MARGIN, this.cursor - imageHeight, picture.getWidth() * scale, imageHeight);
            this.cursor -= imageHeight;
            this.writeLines(captionList);
        }

        private void writeTable(TableVo table) throws IOException {
            int columnCount = table.getRows().stream().mapToInt(List::size).max().orElse(0);
            columnCount = Math.max(columnCount, table.getHeader().size());
            if (columnCount == 0) {
                return;
            }
            float columnWidth = this.contentWidth() / columnCount;
            float cellPadding = Math.min(CELL_PADDING, columnWidth / 8);
            List<List<WrappedLine>> header = this.wrapRow(table.getHeader(), columnWidth - 2 * cellPadding);
            float headerHeight = header.isEmpty() ? 0 : this.rowHeight(lineCount(header), cellPadding);
            float bodyCapacity = this.pageContentHeight() - headerHeight;
            if (bodyCapacity < this.rowHeight(1, cellPadding) || table.getRows().isEmpty()) {
                this.writeRow(header, List.of(), columnCount, columnWidth, cellPadding);
                header = List.of();
            }

            boolean firstRow = true;
            for (List<String> row : table.getRows()) {
                List<List<WrappedLine>> wrappedRow = this.wrapRow(row.isEmpty() ? List.of("") : row,
                        columnWidth - 2 * cellPadding);
                if (firstRow && !header.isEmpty()) {
                    float firstRowHeight = this.rowHeight(lineCount(wrappedRow), cellPadding);
                    float minimumBodyHeight = firstRowHeight <= bodyCapacity
                            ? firstRowHeight : this.rowHeight(1, cellPadding);
                    if (this.availableHeight() < headerHeight + minimumBodyHeight) {
                        this.startPage();
                    }
                    this.drawRow(header, 0, lineCount(header), columnCount, columnWidth, cellPadding);
                }
                this.writeRow(wrappedRow, header, columnCount, columnWidth, cellPadding);
                firstRow = false;
            }
        }

        private void writeRow(List<List<WrappedLine>> row, List<List<WrappedLine>> repeatedHeader,
                              int columnCount, float columnWidth, float cellPadding) throws IOException {
            if (row.isEmpty()) {
                return;
            }
            int totalLines = lineCount(row);
            float height = this.rowHeight(totalLines, cellPadding);
            float headerHeight = repeatedHeader.isEmpty() ? 0 : this.rowHeight(lineCount(repeatedHeader), cellPadding);
            boolean fitsWholePage = height <= this.pageContentHeight() - headerHeight;
            for (int firstLine = 0; firstLine < totalLines;) {
                float requiredHeight = fitsWholePage ? height : this.rowHeight(1, cellPadding);
                if (this.availableHeight() < requiredHeight) {
                    this.startPage();
                    if (!repeatedHeader.isEmpty()) {
                        this.drawRow(repeatedHeader, 0, lineCount(repeatedHeader), columnCount, columnWidth, cellPadding);
                    }
                }
                int availableLines = (int) ((this.availableHeight() - 2 * cellPadding) / this.lineHeight);
                int fragmentLines = Math.min(availableLines, totalLines - firstLine);
                this.drawRow(row, firstLine, fragmentLines, columnCount, columnWidth, cellPadding);
                firstLine += fragmentLines;
            }
        }

        private void drawRow(List<List<WrappedLine>> row, int firstLine, int fragmentLines,
                             int columnCount, float columnWidth, float cellPadding) throws IOException {
            float height = this.rowHeight(fragmentLines, cellPadding);
            for (int column = 0; column < columnCount; column++) {
                float left = (this.clipBounds == null ? MARGIN : this.clipBounds.getLowerLeftX()) + column * columnWidth;
                this.content.addRect(left, this.cursor - height, columnWidth, height);
                this.content.stroke();
                if (column < row.size()) {
                    PDRectangle blockBounds = this.clipBounds;
                    if (blockBounds != null && this.horizontalExcess > 0) {
                        this.content.saveGraphicsState();
                        this.content.addRect(left, this.cursor - height, columnWidth, height);
                        this.content.clip();
                        this.clipBounds = new PDRectangle(left, blockBounds.getLowerLeftY(),
                                columnWidth, blockBounds.getHeight());
                    }
                    List<WrappedLine> cellLineList = row.get(column);
                    int endLine = Math.min(firstLine + fragmentLines, cellLineList.size());
                    for (int line = firstLine; line < endLine; line++) {
                        float top = this.cursor - cellPadding - (line - firstLine) * this.lineHeight;
                        if (this.clipBounds != null && top <= this.clipBounds.getLowerLeftY()) {
                            break;
                        }
                        this.drawLine(cellLineList.get(line), left + cellPadding, top);
                    }
                    if (blockBounds != this.clipBounds) {
                        this.content.restoreGraphicsState();
                        this.clipBounds = blockBounds;
                    }
                }
            }
            this.cursor -= height;
        }

        private List<List<WrappedLine>> wrapRow(List<String> row, float width) throws IOException {
            List<List<WrappedLine>> cellLineList = new ArrayList<>(row.size());
            for (String cell : row) {
                cellLineList.add(this.wrap(cell, width));
            }
            return cellLineList;
        }

        private static int lineCount(List<List<WrappedLine>> row) {
            return row.stream().mapToInt(List::size).max().orElse(0);
        }

        private float rowHeight(int lineCount, float cellPadding) {
            return lineCount * this.lineHeight + 2 * cellPadding;
        }

        private List<WrappedLine> wrap(String text, float width) throws IOException {
            List<WrappedLine> lineList = new ArrayList<>();
            BreakIterator lineBreaks = BreakIterator.getLineInstance(Locale.KOREAN);
            BreakIterator characterBreaks = BreakIterator.getCharacterInstance(Locale.KOREAN);
            for (String paragraph : text.replace("\t", "    ").split("\\R", -1)) {
                Matcher links = DocumentLinks.HTTP_URL.matcher(paragraph);
                links.find();
                lineBreaks.setText(paragraph);
                characterBreaks.setText(paragraph);
                int lineStart = 0;
                int lastBreak = 0;
                int previous = 0;
                int end = characterBreaks.first();
                while ((end = characterBreaks.following(end)) != BreakIterator.DONE) {
                    if (this.textWidth(paragraph.substring(lineStart, end)) > width) {
                        int split = lastBreak > lineStart ? lastBreak : previous;
                        if (split == lineStart) {
                            // 한 글자도 들어가지 않는 좁은 셀은 가로 초과량을 기록하고 다음 글자로 진행한다.
                            this.horizontalExcess = Math.max(this.horizontalExcess,
                                    this.textWidth(paragraph.substring(lineStart, end)) - width);
                            split = end;
                        }
                        lineList.add(new WrappedLine(paragraph, lineStart, split, links));
                        lineStart = split;
                        previous = split;
                        end = split;
                        continue;
                    }
                    if (lineBreaks.isBoundary(end)) {
                        lastBreak = end;
                    }
                    previous = end;
                }
                if (lineStart < paragraph.length() || paragraph.isEmpty()) {
                    lineList.add(new WrappedLine(paragraph, lineStart, paragraph.length(), links));
                }
            }
            return lineList;
        }

        private float textWidth(String text) throws IOException {
            try {
                return this.font.getStringWidth(text) * this.fontSize / 1000;
            } catch (IllegalArgumentException failure) {
                throw new IOException("PDF font cannot encode document text", failure);
            }
        }

        /** 현재 페이지의 콘텐츠 스트림을 닫는다. */
        @Override
        public void close() throws IOException {
            if (this.content != null) {
                PDPageContentStream previousContent = this.content;
                this.content = null;
                previousContent.close();
            }
        }
    }
}

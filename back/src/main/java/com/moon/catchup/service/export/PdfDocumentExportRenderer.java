package com.moon.catchup.service.export;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.moon.catchup.config.document.DocumentRenderingSettings;
import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TableVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.stereotype.Component;

/**
 * 문서의 읽기 순서를 유지하며 한글 본문, 표, 이미지와 그림 설명을 단일 PDF에 기록한다.
 *
 * <p>입력 페이지마다 새 A4 페이지를 열고, 넘치는 내용에는 같은 방향의 페이지를 추가한다.
 * 방향이 없으면 세로를 사용한다. 요소는 20 mm 여백 안에서 흐름에 따라 배치한다.
 * 제목은 PDF 속성에, 그림 설명은 이미지 아래에 기록한다.
 *
 * <p>표의 연속 페이지에는 머리글을 반복한다. 머리글과 함께 한 페이지에 들어가는 행은
 * 통째로 배치하고, 그보다 긴 행만 셀의 줄 단위로 나눈다. 머리글이 페이지를 넘거나
 * 본문 한 줄도 함께 배치할 수 없으면 머리글은 줄 단위로 한 번만 출력한다.
 */
@Component
public class PdfDocumentExportRenderer implements DocumentExportRenderer {
    private static final float POINTS_PER_MILLIMETER = 72f / 25.4f;
    private static final float MARGIN = DocumentRenderingSettings.PAGE_MARGIN_MILLIMETERS * POINTS_PER_MILLIMETER;
    private static final float FONT_SIZE = 11;
    private static final float LINE_HEIGHT = 16;
    private static final float CELL_PADDING = 4;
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

    /** 한 변환의 현재 PDF 페이지와 요소별 세로 배치를 관리한다. */
    private static final class PageLayout implements AutoCloseable {
        private final PDDocument document;
        private final PDType0Font font;
        private PDRectangle pageSize;
        private PDPageContentStream content;
        private float cursor;

        private PageLayout(PDDocument document, PDType0Font font) {
            this.document = document;
            this.font = font;
        }

        private void writePage(PageVo page) throws IOException {
            TemplatePageOrientation orientation = page.getOrientation() == null
                    ? TemplatePageOrientation.PORTRAIT : page.getOrientation();
            this.pageSize = new PDRectangle(orientation.getWidth() * POINTS_PER_MILLIMETER,
                    orientation.getHeight() * POINTS_PER_MILLIMETER);
            this.startPage();
            for (ElementVo element : page.getElements()) {
                switch (element) {
                    case TextVo text -> this.writeLines(this.wrap(text.getText(), this.contentWidth()));
                    case TableVo table -> this.writeTable(table);
                    case ImageVo image -> this.writeImage(image);
                }
                this.cursor -= ELEMENT_GAP;
            }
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

        private void writeLines(List<String> lineList) throws IOException {
            for (String line : lineList) {
                if (this.availableHeight() < LINE_HEIGHT) {
                    this.startPage();
                }
                this.drawLine(line, MARGIN, this.cursor);
                this.cursor -= LINE_HEIGHT;
            }
        }

        private void drawLine(String line, float left, float top) throws IOException {
            if (line.isEmpty()) {
                return;
            }
            this.content.beginText();
            this.content.setFont(this.font, FONT_SIZE);
            this.content.newLineAtOffset(left, top - FONT_SIZE);
            this.content.showText(line);
            this.content.endText();
        }

        private void writeImage(ImageVo image) throws IOException {
            PDImageXObject picture;
            try {
                picture = PDImageXObject.createFromByteArray(this.document, image.getBytes(), null);
            } catch (IllegalArgumentException failure) {
                throw new IOException("PDF cannot decode document image", failure);
            }
            List<String> captionList = image.getAlt() == null || image.getAlt().isBlank()
                    ? List.of() : this.wrap(image.getAlt(), this.contentWidth());
            int captionLinesOnImagePage = Math.min(captionList.size(), (int) (this.pageContentHeight() / (2 * LINE_HEIGHT)));
            float captionHeight = captionLinesOnImagePage * LINE_HEIGHT;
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
            List<List<String>> header = this.wrapRow(table.getHeader(), columnWidth - 2 * cellPadding);
            float headerHeight = header.isEmpty() ? 0 : rowHeight(lineCount(header), cellPadding);
            float bodyCapacity = this.pageContentHeight() - headerHeight;
            if (bodyCapacity < rowHeight(1, cellPadding) || table.getRows().isEmpty()) {
                this.writeRow(header, List.of(), columnCount, columnWidth, cellPadding);
                header = List.of();
            }

            boolean firstRow = true;
            for (List<String> row : table.getRows()) {
                List<List<String>> wrappedRow = this.wrapRow(row.isEmpty() ? List.of("") : row,
                        columnWidth - 2 * cellPadding);
                if (firstRow && !header.isEmpty()) {
                    float firstRowHeight = rowHeight(lineCount(wrappedRow), cellPadding);
                    float minimumBodyHeight = firstRowHeight <= bodyCapacity
                            ? firstRowHeight : rowHeight(1, cellPadding);
                    if (this.availableHeight() < headerHeight + minimumBodyHeight) {
                        this.startPage();
                    }
                    this.drawRow(header, 0, lineCount(header), columnCount, columnWidth, cellPadding);
                }
                this.writeRow(wrappedRow, header, columnCount, columnWidth, cellPadding);
                firstRow = false;
            }
        }

        private void writeRow(List<List<String>> row, List<List<String>> repeatedHeader,
                              int columnCount, float columnWidth, float cellPadding) throws IOException {
            if (row.isEmpty()) {
                return;
            }
            int totalLines = lineCount(row);
            float height = rowHeight(totalLines, cellPadding);
            float headerHeight = repeatedHeader.isEmpty() ? 0 : rowHeight(lineCount(repeatedHeader), cellPadding);
            boolean fitsWholePage = height <= this.pageContentHeight() - headerHeight;
            for (int firstLine = 0; firstLine < totalLines;) {
                float requiredHeight = fitsWholePage ? height : rowHeight(1, cellPadding);
                if (this.availableHeight() < requiredHeight) {
                    this.startPage();
                    if (!repeatedHeader.isEmpty()) {
                        this.drawRow(repeatedHeader, 0, lineCount(repeatedHeader), columnCount, columnWidth, cellPadding);
                    }
                }
                int availableLines = (int) ((this.availableHeight() - 2 * cellPadding) / LINE_HEIGHT);
                int fragmentLines = Math.min(availableLines, totalLines - firstLine);
                this.drawRow(row, firstLine, fragmentLines, columnCount, columnWidth, cellPadding);
                firstLine += fragmentLines;
            }
        }

        private void drawRow(List<List<String>> row, int firstLine, int fragmentLines,
                             int columnCount, float columnWidth, float cellPadding) throws IOException {
            float height = rowHeight(fragmentLines, cellPadding);
            for (int column = 0; column < columnCount; column++) {
                float left = MARGIN + column * columnWidth;
                this.content.addRect(left, this.cursor - height, columnWidth, height);
                this.content.stroke();
                if (column < row.size()) {
                    List<String> cellLineList = row.get(column);
                    int endLine = Math.min(firstLine + fragmentLines, cellLineList.size());
                    for (int line = firstLine; line < endLine; line++) {
                        this.drawLine(cellLineList.get(line), left + cellPadding,
                                this.cursor - cellPadding - (line - firstLine) * LINE_HEIGHT);
                    }
                }
            }
            this.cursor -= height;
        }

        private List<List<String>> wrapRow(List<String> row, float width) throws IOException {
            List<List<String>> cellLineList = new ArrayList<>(row.size());
            for (String cell : row) {
                cellLineList.add(this.wrap(cell, width));
            }
            return cellLineList;
        }

        private static int lineCount(List<List<String>> row) {
            return row.stream().mapToInt(List::size).max().orElse(0);
        }

        private static float rowHeight(int lineCount, float cellPadding) {
            return lineCount * LINE_HEIGHT + 2 * cellPadding;
        }

        private List<String> wrap(String text, float width) throws IOException {
            List<String> lineList = new ArrayList<>();
            BreakIterator lineBreaks = BreakIterator.getLineInstance(Locale.KOREAN);
            BreakIterator characterBreaks = BreakIterator.getCharacterInstance(Locale.KOREAN);
            for (String paragraph : text.replace("\t", "    ").split("\\R", -1)) {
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
                            throw new IOException("PDF column is too narrow for a character");
                        }
                        lineList.add(paragraph.substring(lineStart, split).stripTrailing());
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
                lineList.add(paragraph.substring(lineStart).stripTrailing());
            }
            return lineList;
        }

        private float textWidth(String text) throws IOException {
            try {
                return this.font.getStringWidth(text) * FONT_SIZE / 1000;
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

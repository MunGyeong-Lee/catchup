package com.moon.catchup.service.export;

import com.moon.catchup.config.document.DocumentRenderingSettings;
import com.moon.catchup.domain.export.DocumentBlockBoundsVo;
import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TableVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.export.DocumentTextStyleVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.poi.common.usermodel.PictureType;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.util.Units;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.openxmlformats.schemas.drawingml.x2006.wordprocessingDrawing.CTAnchor;
import org.openxmlformats.schemas.drawingml.x2006.wordprocessingDrawing.CTInline;
import org.openxmlformats.schemas.drawingml.x2006.wordprocessingDrawing.STRelFromH;
import org.openxmlformats.schemas.drawingml.x2006.wordprocessingDrawing.STRelFromV;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTDrawing;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFramePr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageSz;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblGrid;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblPPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STHAnchor;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STHeightRule;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STPageOrientation;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STSectionMark;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STTblLayoutType;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STVAnchor;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STWrap;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;

/** 한글 본문과 표를 편집할 수 있는 DOCX 파일을 생성한다. */
@Component
public final class DocxDocumentExportRenderer implements DocumentExportRenderer {

    private static final int PAGE_MARGIN_MM = DocumentRenderingSettings.PAGE_MARGIN_MILLIMETERS;
    private static final int TWIPS_PER_POINT = 20;
    // Word가 기본으로 사용하는 상대 높이부터 시작한다. 일부 뷰어는 낮은 값의 표시 순서를 무시한다.
    private static final int FIRST_DRAWING_HEIGHT = 251_658_240;
    private static final int CELL_PADDING = 3 * TWIPS_PER_POINT;

    /**
     * 편집 가능한 문단과 표, 내장 PNG를 페이지 배치와 함께 DOCX에 기록한다.
     *
     * <p>페이지마다 새 A4 구역을 만들고 배치가 있는 문단과 그리드 그림은 Word 프레임,
     * 표는 부동 표로 출력한다. 자유 배치 사진은 블록 장식과 같은 문단에 표시 순서대로 고정한다.
     * 여백과 빈칸을 포함하는 PDF와 같은 좌표를 사용한다.
     * 마지막 페이지 배치가 끝나면 측정에 사용한 글꼴에서 {@link DocxEmbeddedFont}가 서브셋을 만든다.
     * 배치가 없는 자기소개서 문단은 기존처럼 읽기 순서로 흐르게 둔다.
     *
     * @param input 변환 서비스가 검증한 입력. 이미지 원본은 PNG
     * @param format DOCX 출력 형식
     * @param outputFileList {@link DocumentExportResult#render}가 할당한 단일 파일
     * @throws IOException 그림·글꼴 포함 또는 파일 기록에 실패한 경우
     * @throws IllegalArgumentException 출력 형식이 DOCX가 아닌 경우
     */
    @Override
    public void render(DocumentExportInputVo input, DocumentExportFormat format, List<Path> outputFileList)
            throws IOException {
        if (format != DocumentExportFormat.DOCX) {
            throw new IllegalArgumentException("DOCX renderer requires DOCX format");
        }

        try (XWPFDocument document = new XWPFDocument(); PDDocument metrics = new PDDocument();
             InputStream fontStream = DocumentRenderingSettings.openKoreanFont();
             TrueTypeFont sourceFont = new TTFParser().parseEmbedded(fontStream)) {
            PDType0Font font = PDType0Font.load(metrics, sourceFont, true);
            document.getProperties().getCoreProperties().setTitle(input.getTitle());
            List<PageVo> pageList = input.getPages();
            for (int pageIndex = 0; pageIndex < pageList.size(); pageIndex++) {
                PageVo page = pageList.get(pageIndex);
                TemplatePageOrientation orientation = page.getOrientation() == null
                        ? TemplatePageOrientation.PORTRAIT : page.getOrientation();
                List<ElementVo> elementList = DocumentBlockBoundsVo.drawingOrder(page);
                boolean separateLayers = !page.getDesign().isEmpty()
                        && elementList.stream().anyMatch(element -> element instanceof ImageVo);
                DocumentDecoration decoration = DocumentDecoration.page(page, !separateLayers);
                XWPFParagraph canvas = separateLayers || decoration != null ? document.createParagraph() : null;
                if (decoration != null) {
                    writeBackground(canvas, decoration, orientation.getWidth() * 36000, orientation.getHeight() * 36000);
                } else if (elementList.isEmpty()) {
                    document.createParagraph();
                }
                for (ElementVo element : elementList) {
                    DocumentBlockBoundsVo frame = DocumentBlockBoundsVo.of(page, element);
                    DocumentBlockBoundsVo bounds = frame == null ? null : frame.contentBounds(page, element);
                    if (separateLayers && frame != null) {
                        DocumentDecoration layer = DocumentDecoration.block(DocumentBlockBoundsVo.style(page, element), frame);
                        if (layer != null) {
                            writeBackground(canvas, layer, Units.toEMU(layer.getWidth()), Units.toEMU(layer.getHeight()));
                        }
                    }
                    DocumentTextStyleVo style = DocumentTextStyleVo.of(page, element);
                    switch (element) {
                        case TextVo text -> {
                            if (bounds != null && !RichTextLayout.content(page, text).isEmpty()) {
                                RichTextLayout.layout(font, page, text, bounds, new DocxRichTextWriter(document, bounds));
                                break;
                            }
                            XWPFParagraph paragraph = document.createParagraph();
                            if (bounds != null) {
                                positionParagraph(paragraph, bounds.getLeft(), bounds.getTop(),
                                        bounds.getWidth(), bounds.getHeight());
                            }
                            writeText(paragraph, text.getText(), style);
                        }
                        case TableVo table -> writeTable(document, table, orientation, bounds, style);
                        case ImageVo image -> {
                            boolean layered = separateLayers && bounds != null;
                            writeImage(layered ? canvas : document.createParagraph(), image, orientation, bounds, layered);
                        }
                    }
                }

                CTSectPr section = pageIndex == pageList.size() - 1
                        ? document.getDocument().getBody().addNewSectPr()
                        : endSection(document);
                setPageLayout(section, orientation, page);
            }

            DocxEmbeddedFont.embed(document, sourceFont);
            try (OutputStream outputStream = Files.newOutputStream(outputFileList.getFirst())) {
                document.write(outputStream);
            }
        } catch (InvalidFormatException failure) {
            throw new IOException("Failed to add a document resource to DOCX", failure);
        }
    }

    private static CTSectPr endSection(XWPFDocument document) {
        // 구역 나눔은 일반 문단에 둔다. 표나 프레임 내부에 두면 다음 페이지가 합쳐질 수 있다.
        IBodyElement lastElement = document.getBodyElements().getLast();
        XWPFParagraph paragraph = lastElement instanceof XWPFParagraph lastParagraph
                && (!lastParagraph.getCTP().isSetPPr() || !lastParagraph.getCTP().getPPr().isSetFramePr())
                ? lastParagraph : document.createParagraph();
        return paragraph.getCTP().isSetPPr()
                ? paragraph.getCTP().getPPr().addNewSectPr()
                : paragraph.getCTP().addNewPPr().addNewSectPr();
    }

    /**
     * 원본 페이지의 방향과 개별 여백을 Word 구역에 적용한다.
     * @param section 출력 구역
     * @param orientation 기본값을 반영한 용지 방향
     * @param page 출력 페이지
     */
    private static void setPageLayout(CTSectPr section, TemplatePageOrientation orientation, PageVo page) {
        section.addNewType().setVal(STSectionMark.NEXT_PAGE);
        CTPageSz size = section.addNewPgSz();
        size.setOrient(orientation == TemplatePageOrientation.LANDSCAPE
                ? STPageOrientation.LANDSCAPE : STPageOrientation.PORTRAIT);
        size.setW(BigInteger.valueOf(twips(orientation.getWidth())));
        size.setH(BigInteger.valueOf(twips(orientation.getHeight())));
        CTPageMar margins = section.addNewPgMar();
        margins.setTop(BigInteger.valueOf(twips(DocumentBlockBoundsVo.marginMillimeters(page, "top"))));
        margins.setBottom(BigInteger.valueOf(twips(DocumentBlockBoundsVo.marginMillimeters(page, "bottom"))));
        margins.setLeft(BigInteger.valueOf(twips(DocumentBlockBoundsVo.marginMillimeters(page, "left"))));
        margins.setRight(BigInteger.valueOf(twips(DocumentBlockBoundsVo.marginMillimeters(page, "right"))));
        margins.setHeader(BigInteger.ZERO);
        margins.setFooter(BigInteger.ZERO);
        margins.setGutter(BigInteger.ZERO);
    }

    /**
     * 본문·표를 편집 가능한 상태로 유지하고 페이지 장식은 본문 뒤에 고정한다.
     * @param paragraph 장식을 연결할 문단
     * @param decoration 블록 표시 순서를 적용한 배경
     * @param width 장식 너비(EMU)
     * @param height 장식 높이(EMU)
     * @throws IOException PNG 기록 실패 시
     * @throws InvalidFormatException PNG를 Word에 삽입할 수 없는 경우
     */
    private static void writeBackground(XWPFParagraph paragraph, DocumentDecoration decoration,
                                        int width, int height) throws IOException, InvalidFormatException {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(decoration.getImage(), "png", png);
        XWPFRun run = paragraph.createRun();
        try (ByteArrayInputStream source = new ByteArrayInputStream(png.toByteArray())) {
            run.addPicture(source, PictureType.PNG, "background.png", width, height);
        }
        anchorDrawing(paragraph, decoration.getLeft(), decoration.getTop());
    }

    /**
     * 방금 추가한 그림을 본문 뒤의 동일한 문단에 연결한다.
     * <p>사진을 문단 프레임에 두면 위쪽 블록의 배경보다 항상 앞에 보인다.
     * 사진과 장식을 그리기 순서대로 별도 앵커에 배치하여 사진 원본과 대체 설명을 함께 유지한다.
     * @param paragraph 페이지 장식과 사진을 연결하는 전용 문단
     * @param left 페이지 왼쪽 기준 위치(포인트)
     * @param top 페이지 위쪽 기준 위치(포인트)
     */
    private static void anchorDrawing(XWPFParagraph paragraph, float left, float top) {
        List<XWPFRun> runList = paragraph.getRuns();
        CTDrawing drawing = runList.getLast().getCTR().getDrawingArray(0);
        CTInline inline = drawing.getInlineArray(0);
        CTAnchor anchor = drawing.addNewAnchor();
        anchor.setSimplePos2(false);
        anchor.addNewSimplePos().setX(0);
        anchor.getSimplePos().setY(0);
        anchor.addNewPositionH().setRelativeFrom(STRelFromH.PAGE);
        anchor.getPositionH().setPosOffset(Units.toEMU(left));
        anchor.addNewPositionV().setRelativeFrom(STRelFromV.PAGE);
        anchor.getPositionV().setPosOffset(Units.toEMU(top));
        anchor.setExtent(inline.getExtent());
        anchor.addNewWrapNone();
        anchor.setDocPr(inline.getDocPr());
        anchor.setGraphic(inline.getGraphic());
        anchor.setRelativeHeight(FIRST_DRAWING_HEIGHT + runList.size() - 1);
        anchor.setBehindDoc(true);
        anchor.setLocked(true);
        anchor.setLayoutInCell(false);
        anchor.setAllowOverlap(true);
        drawing.removeInline(0);
        paragraph.setSpacingBefore(0);
        paragraph.setSpacingAfter(0);
    }

    private static int twips(float millimeters) {
        return (int) Math.round(millimeters * 1440 / 25.4);
    }

    /**
     * Word의 편집 가능한 문단을 용지 기준 절대 좌표에 놓고 본문 흐름에서 분리한다.
     * @param paragraph 배치할 새 문단
     * @param left 왼쪽 좌표(포인트)
     * @param top 위쪽 좌표(포인트)
     * @param width 프레임 너비(포인트)
     * @param height 프레임 높이(포인트)
     */
    public static void positionParagraph(XWPFParagraph paragraph, float left, float top, float width, float height) {
        CTFramePr frame = paragraph.getCTP().addNewPPr().addNewFramePr();
        frame.setHAnchor(STHAnchor.PAGE);
        frame.setVAnchor(STVAnchor.PAGE);
        frame.setX(Math.round(left * TWIPS_PER_POINT));
        frame.setY(Math.round(top * TWIPS_PER_POINT));
        frame.setW(Math.round(width * TWIPS_PER_POINT));
        frame.setH(Math.round(height * TWIPS_PER_POINT));
        frame.setHRule(STHeightRule.AT_LEAST);
        frame.setWrap(STWrap.NONE);
        paragraph.setSpacingBefore(0);
        paragraph.setSpacingAfter(0);
    }

    /**
     * 본문과 표에 포함된 HTTP(S) 주소를 편집 가능한 링크로 쓰고 줄바꿈을 보존한다.
     * @param paragraph 대상 문단
     * @param text 입력 본문
     * @param style 공통 및 개별 본문 서식
     */
    private static void writeText(XWPFParagraph paragraph, String text, DocumentTextStyleVo style) {
        Matcher matcher = DocumentLinks.HTTP_URL.matcher(text);
        int offset = 0;
        while (matcher.find()) {
            String address = matcher.group();
            String target = DocumentLinks.getTarget(address);
            if (target == null) {
                continue;
            }
            if (offset < matcher.start()) {
                writeRun(paragraph.createRun(), text.substring(offset, matcher.start()), style);
            }
            writeRun(paragraph.createHyperlinkRun(target), address, style);
            offset = matcher.end();
        }
        if (offset < text.length() || text.isEmpty()) {
            writeRun(paragraph.createRun(), text.substring(offset), style);
        }
    }

    /**
     * 문단 또는 링크의 한 구간에 한글 글꼴과 줄바꿈을 적용한다.
     * @param run 새 텍스트 구간
     * @param text 출력할 문자열
     * @param style 본문 서식
     */
    private static void writeRun(XWPFRun run, String text, DocumentTextStyleVo style) {
        run.setFontSize(style.getFontSize());
        run.setBold(style.isBold());
        run.setColor(style.getColor());
        run.setFontFamily(DocumentRenderingSettings.KOREAN_FONT_FAMILY, XWPFRun.FontCharRange.ascii);
        run.setFontFamily(DocumentRenderingSettings.KOREAN_FONT_FAMILY, XWPFRun.FontCharRange.hAnsi);
        run.setFontFamily(DocumentRenderingSettings.KOREAN_FONT_FAMILY, XWPFRun.FontCharRange.eastAsia);
        String[] lines = text.split("\\r\\n|\\r|\\n", -1);
        run.setText(lines[0]);
        for (int lineIndex = 1; lineIndex < lines.length; lineIndex++) {
            run.addBreak();
            run.setText(lines[lineIndex]);
        }
    }

    /**
     * 셀을 수정할 수 있는 Word 표를 생성하고 블록이 있으면 페이지에 고정한다.
     * @param document 작성 중인 문서
     * @param input 행과 열, 셀 내용
     * @param orientation 배치가 없는 표의 본문 폭을 계산할 용지 방향
     * @param bounds 페이지 기준 블록 범위 또는 흐름 배치 시 null
     * @param style 표 안의 본문 서식
     */
    private static void writeTable(XWPFDocument document, TableVo input, TemplatePageOrientation orientation,
                                   DocumentBlockBoundsVo bounds, DocumentTextStyleVo style) {
        int headerRows = input.getHeader().isEmpty() ? 0 : 1;
        int columnCount = Math.max(1, input.getHeader().size());
        for (List<String> row : input.getRows()) {
            columnCount = Math.max(columnCount, row.size());
        }
        XWPFTable table = document.createTable(Math.max(1, headerRows + input.getRows().size()), columnCount);
        int tableWidth = bounds == null ? twips(orientation.getWidth()) - 2 * twips(PAGE_MARGIN_MM)
                : Math.round(bounds.getWidth() * TWIPS_PER_POINT);
        if (bounds != null) {
            CTTblPPr position = table.getCTTbl().getTblPr().addNewTblpPr();
            position.setHorzAnchor(STHAnchor.PAGE);
            position.setVertAnchor(STVAnchor.PAGE);
            // Word의 부동 표 가로 기준점은 첫 셀 왼쪽 테두리에서 셀 여백만큼 안쪽이다.
            position.setTblpX(Math.round(bounds.getLeft() * TWIPS_PER_POINT) + CELL_PADDING);
            position.setTblpY(Math.round(bounds.getTop() * TWIPS_PER_POINT));
            table.setCellMargins(CELL_PADDING, CELL_PADDING, CELL_PADDING, CELL_PADDING);
        }
        table.setWidth(tableWidth);
        table.getCTTbl().getTblPr().addNewTblLayout().setType(STTblLayoutType.FIXED);
        CTTblGrid grid = table.getCTTbl().addNewTblGrid();
        // 셀 너비의 합을 본문 너비와 맞춰 긴 내용이 가로로 밀리지 않고 줄바꿈되게 한다.
        for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
            int columnWidth = tableWidth / columnCount + (columnIndex < tableWidth % columnCount ? 1 : 0);
            grid.addNewGridCol().setW(BigInteger.valueOf(columnWidth));
            for (XWPFTableRow row : table.getRows()) {
                row.getCell(columnIndex).setWidth(Integer.toString(columnWidth));
            }
        }
        if (headerRows > 0) {
            writeRow(table.getRow(0), input.getHeader(), style);
        }
        for (int rowIndex = 0; rowIndex < input.getRows().size(); rowIndex++) {
            writeRow(table.getRow(rowIndex + headerRows), input.getRows().get(rowIndex), style);
        }
    }

    /**
     * 표의 한 행을 공통 본문 서식으로 작성한다.
     * @param row 출력 행
     * @param cellList 열 순서대로 나열한 셀 값
     * @param style 본문 서식
     */
    private static void writeRow(XWPFTableRow row, List<String> cellList, DocumentTextStyleVo style) {
        for (int columnIndex = 0; columnIndex < cellList.size(); columnIndex++) {
            writeText(row.getCell(columnIndex).getParagraphs().getFirst(), cellList.get(columnIndex), style);
        }
    }

    /**
     * 원본 종횡비를 유지해 블록 중앙에 그림을 배치하고 대체 설명을 보존한다.
     * @param paragraph 그림을 넣을 새 문단
     * @param image 이미지 원본과 크기
     * @param orientation 배치가 없는 이미지의 최대 크기를 계산할 용지 방향
     * @param bounds 페이지 기준 블록 범위 또는 흐름 배치 시 null
     * @param layered 자유 배치의 배경과 같은 표시 순서를 적용할지 여부
     * @throws IOException 이미지 입력을 읽지 못한 경우
     * @throws InvalidFormatException 그림을 문서에 포함할 수 없는 경우
     */
    private static void writeImage(XWPFParagraph paragraph, ImageVo image, TemplatePageOrientation orientation,
                                   DocumentBlockBoundsVo bounds, boolean layered)
            throws IOException, InvalidFormatException {
        double width = (double) image.getWidth() * Units.EMU_PER_PIXEL;
        double height = (double) image.getHeight() * Units.EMU_PER_PIXEL;
        double maxWidth = (orientation.getWidth() - 2 * PAGE_MARGIN_MM) * 36000.0;
        double maxHeight = (orientation.getHeight() - 2 * PAGE_MARGIN_MM) * 36000.0;
        double scale = Math.min(1, Math.min(maxWidth / width, maxHeight / height));
        float left = 0;
        float top = 0;
        if (bounds != null) {
            float pointScale = Math.min(bounds.getWidth() / image.getWidth(), bounds.getHeight() / image.getHeight());
            float targetWidth = image.getWidth() * pointScale;
            float targetHeight = image.getHeight() * pointScale;
            left = bounds.getLeft() + (bounds.getWidth() - targetWidth) / 2;
            top = bounds.getTop() + (bounds.getHeight() - targetHeight) / 2;
            if (!layered) {
                positionParagraph(paragraph, left, top, targetWidth, targetHeight);
            }
            scale = pointScale * Units.EMU_PER_POINT / Units.EMU_PER_PIXEL;
        }
        XWPFRun run = paragraph.createRun();
        try (ByteArrayInputStream imageStream = new ByteArrayInputStream(image.getBytes())) {
            run.addPicture(imageStream, PictureType.PNG, "image.png",
                    Math.max(1, (int) Math.round(width * scale)), Math.max(1, (int) Math.round(height * scale)));
        }
        if (image.getAlt() != null) {
            run.getCTR().getDrawingArray(0).getInlineArray(0).getDocPr().setDescr(image.getAlt());
        }
        if (layered) {
            anchorDrawing(paragraph, left, top);
        }
    }
}

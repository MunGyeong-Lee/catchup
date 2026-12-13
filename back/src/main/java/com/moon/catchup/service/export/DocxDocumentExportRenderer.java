package com.moon.catchup.service.export;

import com.moon.catchup.config.document.DocumentRenderingSettings;
import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TableVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import org.apache.poi.common.usermodel.PictureType;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.util.Units;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageSz;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblGrid;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STPageOrientation;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STSectionMark;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STTblLayoutType;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** 한글 본문과 표를 편집할 수 있는 DOCX 파일을 생성한다. */
@Component
public final class DocxDocumentExportRenderer implements DocumentExportRenderer {

    private static final int PAGE_MARGIN_MM = DocumentRenderingSettings.PAGE_MARGIN_MILLIMETERS;

    /**
     * 읽기 순서대로 편집 가능한 문단과 표, 내장 PNG를 단일 DOCX 파일에 기록한다.
     *
     * <p>그리드 좌표는 사용하지 않는다. 입력 페이지마다 A4 구역을 만들고 새 페이지에서 시작한다.
     * 방향 정보가 없으면 세로를 적용한다. 표에는 고정 행 높이와 행 분할 금지를 지정하지 않아
     * Word가 긴 셀을 줄바꿈하고 긴 행을 다음 페이지로 나눌 수 있다. 원본 이미지의 대체 설명은
     * 그림에 연결하고 그림 설명 문단은 입력에 주어진 순서대로 기록한다.
     *
     * @param input 변환 서비스가 검증한 입력. 이미지 원본은 PNG
     * @param format DOCX 출력 형식
     * @param outputFileList {@link DocumentExportResult#render}가 할당한 단일 파일
     * @throws IOException 그림 추가 또는 파일 기록에 실패한 경우
     * @throws IllegalArgumentException 출력 형식이 DOCX가 아닌 경우
     */
    @Override
    public void render(DocumentExportInputVo input, DocumentExportFormat format, List<Path> outputFileList)
            throws IOException {
        if (format != DocumentExportFormat.DOCX) {
            throw new IllegalArgumentException("DOCX renderer requires DOCX format");
        }

        try (XWPFDocument document = new XWPFDocument()) {
            document.getProperties().getCoreProperties().setTitle(input.getTitle());
            List<PageVo> pageList = input.getPages();
            for (int pageIndex = 0; pageIndex < pageList.size(); pageIndex++) {
                PageVo page = pageList.get(pageIndex);
                TemplatePageOrientation orientation = page.getOrientation() == null
                        ? TemplatePageOrientation.PORTRAIT : page.getOrientation();
                if (page.getElements().isEmpty()) {
                    document.createParagraph();
                }
                for (ElementVo element : page.getElements()) {
                    switch (element) {
                        case TextVo text -> writeText(document.createParagraph(), text.getText());
                        case TableVo table -> writeTable(document, table, orientation);
                        case ImageVo image -> writeImage(document.createParagraph(), image, orientation);
                    }
                }

                CTSectPr section = pageIndex == pageList.size() - 1
                        ? document.getDocument().getBody().addNewSectPr()
                        : endSection(document);
                setPageLayout(section, orientation);
            }

            try (OutputStream outputStream = Files.newOutputStream(outputFileList.getFirst())) {
                document.write(outputStream);
            }
        } catch (InvalidFormatException failure) {
            throw new IOException("Failed to add a PNG to DOCX", failure);
        }
    }

    private static CTSectPr endSection(XWPFDocument document) {
        // 중간 구역 속성은 반드시 문단에 둔다. 표로 끝나는 페이지에는 문단을 추가한다.
        IBodyElement lastElement = document.getBodyElements().getLast();
        XWPFParagraph paragraph = lastElement instanceof XWPFParagraph lastParagraph
                ? lastParagraph : document.createParagraph();
        return paragraph.getCTP().isSetPPr()
                ? paragraph.getCTP().getPPr().addNewSectPr()
                : paragraph.getCTP().addNewPPr().addNewSectPr();
    }

    private static void setPageLayout(CTSectPr section, TemplatePageOrientation orientation) {
        section.addNewType().setVal(STSectionMark.NEXT_PAGE);
        CTPageSz size = section.addNewPgSz();
        size.setOrient(orientation == TemplatePageOrientation.LANDSCAPE
                ? STPageOrientation.LANDSCAPE : STPageOrientation.PORTRAIT);
        size.setW(BigInteger.valueOf(twips(orientation.getWidth())));
        size.setH(BigInteger.valueOf(twips(orientation.getHeight())));
        BigInteger margin = BigInteger.valueOf(twips(PAGE_MARGIN_MM));
        CTPageMar margins = section.addNewPgMar();
        margins.setTop(margin);
        margins.setBottom(margin);
        margins.setLeft(margin);
        margins.setRight(margin);
        margins.setHeader(BigInteger.ZERO);
        margins.setFooter(BigInteger.ZERO);
        margins.setGutter(BigInteger.ZERO);
    }

    private static int twips(int millimeters) {
        return (int) Math.round(millimeters * 1440 / 25.4);
    }

    private static void writeText(XWPFParagraph paragraph, String text) {
        XWPFRun run = paragraph.createRun();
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

    private static void writeTable(XWPFDocument document, TableVo input, TemplatePageOrientation orientation) {
        int headerRows = input.getHeader().isEmpty() ? 0 : 1;
        int columnCount = Math.max(1, input.getHeader().size());
        for (List<String> row : input.getRows()) {
            columnCount = Math.max(columnCount, row.size());
        }
        XWPFTable table = document.createTable(Math.max(1, headerRows + input.getRows().size()), columnCount);
        int tableWidth = twips(orientation.getWidth()) - 2 * twips(PAGE_MARGIN_MM);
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
            writeRow(table.getRow(0), input.getHeader());
        }
        for (int rowIndex = 0; rowIndex < input.getRows().size(); rowIndex++) {
            writeRow(table.getRow(rowIndex + headerRows), input.getRows().get(rowIndex));
        }
    }

    private static void writeRow(XWPFTableRow row, List<String> cellList) {
        for (int columnIndex = 0; columnIndex < cellList.size(); columnIndex++) {
            writeText(row.getCell(columnIndex).getParagraphs().getFirst(), cellList.get(columnIndex));
        }
    }

    private static void writeImage(XWPFParagraph paragraph, ImageVo image, TemplatePageOrientation orientation)
            throws IOException, InvalidFormatException {
        double width = (double) image.getWidth() * Units.EMU_PER_PIXEL;
        double height = (double) image.getHeight() * Units.EMU_PER_PIXEL;
        double maxWidth = (orientation.getWidth() - 2 * PAGE_MARGIN_MM) * 36000.0;
        double maxHeight = (orientation.getHeight() - 2 * PAGE_MARGIN_MM) * 36000.0;
        double scale = Math.min(1, Math.min(maxWidth / width, maxHeight / height));
        XWPFRun run = paragraph.createRun();
        try (ByteArrayInputStream imageStream = new ByteArrayInputStream(image.getBytes())) {
            run.addPicture(imageStream, PictureType.PNG, "image.png",
                    Math.max(1, (int) Math.round(width * scale)), Math.max(1, (int) Math.round(height * scale)));
        }
        if (image.getAlt() != null) {
            run.getCTR().getDrawingArray(0).getInlineArray(0).getDocPr().setDescr(image.getAlt());
        }
    }
}

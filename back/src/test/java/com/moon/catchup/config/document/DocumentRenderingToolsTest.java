package com.moon.catchup.config.document;

import com.moon.catchup.domain.template.TemplatePageOrientation;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageSz;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 실제 PDF, DOCX, JPEG 파일 생성과 다시 열기를 Java 21에서 검증한다. */
public class DocumentRenderingToolsTest {

    private static final String FIRST_PAGE = "첫째 페이지 작업 요약";
    private static final String SECOND_PAGE = "둘째 페이지 작업 이미지";
    private static final String TABLE_CELL = "문장이 빠짐없이 표시됩니다.";
    private static final TemplatePageOrientation PORTRAIT = TemplatePageOrientation.PORTRAIT;

    @TempDir
    private Path outputDirectory;

    @Test
    public void embedsKoreanTextAndRasterizesEachPdfPage() throws IOException {
        Path pdfPath = this.outputDirectory.resolve("two-page-ko.pdf");
        float width = points(PORTRAIT.getWidth());
        float height = points(PORTRAIT.getHeight());
        float margin = points(DocumentRenderingSettings.PAGE_MARGIN_MILLIMETERS);
        try (PDDocument pdf = new PDDocument(); InputStream fontStream = DocumentRenderingSettings.openKoreanFont()) {
            PDType0Font font = PDType0Font.load(pdf, fontStream, true);
            for (String heading : List.of(FIRST_PAGE, SECOND_PAGE)) {
                PDPage page = new PDPage(new PDRectangle(width, height));
                pdf.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(pdf, page)) {
                    content.beginText();
                    content.setFont(font, 14);
                    content.newLineAtOffset(margin, height - margin - 14);
                    content.showText(heading);
                    content.endText();
                }
            }
            pdf.save(pdfPath.toFile());
        }

        try (PDDocument pdf = Loader.loadPDF(pdfPath.toFile())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(2);
            PDFTextStripper textStripper = new PDFTextStripper();
            PDFRenderer renderer = new PDFRenderer(pdf);
            List<String> headingList = List.of(FIRST_PAGE, SECOND_PAGE);
            for (int pageIndex = 0; pageIndex < headingList.size(); pageIndex++) {
                PDPage page = pdf.getPage(pageIndex);
                assertThat(page.getMediaBox().getWidth()).isEqualTo(width);
                assertThat(page.getMediaBox().getHeight()).isEqualTo(height);
                assertThat(page.getResources().getFont(page.getResources().getFontNames().iterator().next()).isEmbedded())
                        .isTrue();
                int pageNumber = pageIndex + 1;
                textStripper.setStartPage(pageNumber);
                textStripper.setEndPage(pageNumber);
                assertThat(textStripper.getText(pdf).strip()).isEqualTo(headingList.get(pageIndex));

                // 도구의 동작을 검증하는 72 DPI 표본이다.
                BufferedImage image = renderer.renderImageWithDPI(pageIndex, 72, ImageType.RGB);
                Path jpgPath = this.outputDirectory.resolve("page-" + pageNumber + ".jpg");
                assertThat(ImageIO.write(image, "JPEG", jpgPath.toFile())).isTrue();
                BufferedImage decodedImage = ImageIO.read(jpgPath.toFile());
                assertThat(decodedImage.getWidth()).isEqualTo((int) width);
                assertThat(decodedImage.getHeight()).isEqualTo((int) height);
                assertThat(containsPrintedText(decodedImage, (int) margin)).isTrue();
            }
        }
    }

    @Test
    public void preservesKoreanParagraphsAndTableCellsInDocx() throws IOException {
        Path docxPath = this.outputDirectory.resolve("two-page-ko.docx");
        BigInteger margin = twips(DocumentRenderingSettings.PAGE_MARGIN_MILLIMETERS);
        try (XWPFDocument docx = new XWPFDocument()) {
            CTSectPr section = docx.getDocument().getBody().addNewSectPr();
            CTPageSz pageSize = section.addNewPgSz();
            pageSize.setW(twips(PORTRAIT.getWidth()));
            pageSize.setH(twips(PORTRAIT.getHeight()));
            CTPageMar pageMargin = section.addNewPgMar();
            pageMargin.setTop(margin);
            pageMargin.setBottom(margin);
            pageMargin.setLeft(margin);
            pageMargin.setRight(margin);

            addKoreanRun(docx.createParagraph(), FIRST_PAGE);
            XWPFTable table = docx.createTable(1, 1);
            addKoreanRun(table.getRow(0).getCell(0).getParagraphs().getFirst(), TABLE_CELL);
            XWPFParagraph secondPage = docx.createParagraph();
            secondPage.setPageBreak(true);
            addKoreanRun(secondPage, SECOND_PAGE);
            try (OutputStream outputStream = Files.newOutputStream(docxPath)) {
                docx.write(outputStream);
            }
        }

        try (InputStream inputStream = Files.newInputStream(docxPath); XWPFDocument docx = new XWPFDocument(inputStream)) {
            assertThat(docx.getBodyElements()).hasExactlyElementsOfTypes(
                    XWPFParagraph.class, XWPFTable.class, XWPFParagraph.class);
            assertThat(docx.getParagraphs()).extracting(XWPFParagraph::getText).containsExactly(FIRST_PAGE, SECOND_PAGE);
            assertThat(docx.getParagraphs().getLast().isPageBreak()).isTrue();
            XWPFRun tableRun = docx.getTables().getFirst().getRow(0).getCell(0)
                    .getParagraphs().getFirst().getRuns().getFirst();
            assertThat(tableRun.getText(0)).isEqualTo(TABLE_CELL);
            assertThat(tableRun.getFontFamily(XWPFRun.FontCharRange.eastAsia))
                    .isEqualTo(DocumentRenderingSettings.KOREAN_FONT_FAMILY);
            CTSectPr section = docx.getDocument().getBody().getSectPr();
            assertThat(section.getPgSz().getW()).isEqualTo(twips(PORTRAIT.getWidth()));
            assertThat(section.getPgSz().getH()).isEqualTo(twips(PORTRAIT.getHeight()));
            assertThat(List.of(section.getPgMar().getTop(), section.getPgMar().getBottom(),
                    section.getPgMar().getLeft(), section.getPgMar().getRight())).containsOnly(margin);
        }
    }

    private static float points(int millimeters) {
        return millimeters * 72 / 25.4f;
    }

    private static BigInteger twips(int millimeters) {
        return BigInteger.valueOf(Math.round(millimeters * 1440 / 25.4));
    }

    private static void addKoreanRun(XWPFParagraph paragraph, String text) {
        XWPFRun run = paragraph.createRun();
        run.setFontFamily(DocumentRenderingSettings.KOREAN_FONT_FAMILY, XWPFRun.FontCharRange.ascii);
        run.setFontFamily(DocumentRenderingSettings.KOREAN_FONT_FAMILY, XWPFRun.FontCharRange.eastAsia);
        run.setFontSize(14);
        run.setText(text);
    }

    private static boolean containsPrintedText(BufferedImage image, int margin) {
        for (int y = margin; y < margin + 24; y++) {
            for (int x = margin; x < image.getWidth() - margin; x++) {
                if ((image.getRGB(x, y) & 0xffffff) < 0x555555) {
                    return true;
                }
            }
        }
        return false;
    }
}

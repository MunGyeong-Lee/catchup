package com.moon.catchup.service.export;

import com.moon.catchup.config.document.DocumentRenderingSettings;
import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TableVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFPicture;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STPageOrientation;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STSectionMark;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 실제 DOCX의 네이티브 요소, 페이지 구역과 편집 후 재저장을 검증한다. */
public class DocxDocumentExportRendererTest {

    private static final Path FIXTURE_DIRECTORY = Path.of("../specs/issues/contracts/fixtures/document-export");
    private static final String EDITED_BODY = "편집한 한글 본문";
    private static final String EDITED_CELL = "편집한 표 셀";

    private final DocxDocumentExportRenderer docxDocumentExportRenderer = new DocxDocumentExportRenderer();

    @TempDir
    private Path outputDirectory;

    @Test
    public void rendersAndReopensContractFixtureWithEditableKoreanTextAndTable() throws IOException {
        DocumentExportInputVo input = this.readFixture();
        Path samplePath = this.render(input, "two-page-ko.docx");
        Path editedPath = this.outputDirectory.resolve("two-page-ko-edited.docx");
        try (InputStream inputStream = Files.newInputStream(samplePath);
             XWPFDocument document = new XWPFDocument(inputStream)) {
            assertThat(document.getProperties().getCoreProperties().getTitle()).isEqualTo(input.getTitle());
            List<IBodyElement> elementList = document.getBodyElements();
            assertThat(elementList).hasExactlyElementsOfTypes(XWPFParagraph.class, XWPFParagraph.class,
                    XWPFTable.class, XWPFParagraph.class, XWPFParagraph.class, XWPFParagraph.class,
                    XWPFParagraph.class, XWPFParagraph.class);
            for (int pageIndex = 0; pageIndex < input.getPages().size(); pageIndex++) {
                List<ElementVo> expectedElementList = input.getPages().get(pageIndex).getElements();
                for (int elementIndex = 0; elementIndex < expectedElementList.size(); elementIndex++) {
                    this.assertElement(elementList.get(pageIndex * 4 + elementIndex),
                            expectedElementList.get(elementIndex));
                }
            }
            XWPFParagraph firstPageEnd = (XWPFParagraph) elementList.get(3);
            this.assertSection(firstPageEnd.getCTP().getPPr().getSectPr(), STPageOrientation.PORTRAIT, 11906, 16838);
            this.assertSection(document.getDocument().getBody().getSectPr(), STPageOrientation.PORTRAIT, 11906, 16838);

            ((XWPFParagraph) elementList.getFirst()).getRuns().getFirst().setText(EDITED_BODY, 0);
            document.getTables().getFirst().getRow(2).getCell(0)
                    .getParagraphs().getFirst().getRuns().getFirst().setText(EDITED_CELL, 0);
            try (OutputStream outputStream = Files.newOutputStream(editedPath)) {
                document.write(outputStream);
            }
        }

        try (InputStream inputStream = Files.newInputStream(editedPath);
             XWPFDocument document = new XWPFDocument(inputStream)) {
            assertThat(document.getParagraphs().getFirst().getText()).isEqualTo(EDITED_BODY);
            assertThat(document.getTables().getFirst().getRow(2).getCell(0).getText()).isEqualTo(EDITED_CELL);
            assertThat(document.getAllPictures().getFirst().getData())
                    .isEqualTo(Files.readAllBytes(FIXTURE_DIRECTORY.resolve("workflow.png")));
        }
    }

    @Test
    public void keepsInputOrderAndAllowsVeryLongTableRowToFlowBeforeNextLandscapeSection() throws IOException {
        String longCell = "페이지를 넘기는 한글 셀입니다.\n".repeat(100) + "긴 셀의 마지막 문장";
        DocumentExportInputVo input = DocumentExportInputVo.of("구역 검증", List.of(
                PageVo.of(TemplatePageOrientation.PORTRAIT, List.of(TextVo.of("먼저 읽는 문단",
                                GridTemplateBlockPlacementVo.of(2, 1, 1, 1)),
                        TableVo.of(List.of("제목"), List.of(List.of(longCell)),
                                GridTemplateBlockPlacementVo.of(1, 1, 1, 1)))),
                PageVo.of(TemplatePageOrientation.LANDSCAPE, List.of(TextVo.of("가로 페이지", null)))));
        Path samplePath = this.render(input, "long-table-and-landscape.docx");
        try (InputStream inputStream = Files.newInputStream(samplePath);
             XWPFDocument document = new XWPFDocument(inputStream)) {
            assertThat(document.getBodyElements()).hasExactlyElementsOfTypes(XWPFParagraph.class,
                    XWPFTable.class, XWPFParagraph.class, XWPFParagraph.class);
            assertThat(document.getParagraphs()).extracting(XWPFParagraph::getText)
                    .containsExactly("먼저 읽는 문단", "", "가로 페이지");
            XWPFTable table = document.getTables().getFirst();
            assertThat(table.getRow(1).getCell(0).getText()).isEqualTo(longCell);
            assertThat(table.getRow(1).isCantSplitRow()).isFalse();
            assertThat(table.getRow(1).getHeight()).isZero();
            this.assertSection(document.getParagraphs().get(1).getCTP().getPPr().getSectPr(),
                    STPageOrientation.PORTRAIT, 11906, 16838);
            this.assertSection(document.getDocument().getBody().getSectPr(), STPageOrientation.LANDSCAPE, 16838, 11906);
        }
    }

    @Test
    public void reportsUnsupportedFormatAndFileWriteFailure() throws IOException {
        DocumentExportInputVo input = DocumentExportInputVo.of("출력 실패 검증",
                List.of(PageVo.of(null, List.of(TextVo.of("본문", null)))));
        Path outputFile = this.outputDirectory.resolve("invalid.docx");
        assertThatThrownBy(() -> this.docxDocumentExportRenderer.render(input, DocumentExportFormat.PDF,
                List.of(outputFile))).isInstanceOf(IllegalArgumentException.class);
        assertThat(outputFile).doesNotExist();
        assertThatThrownBy(() -> this.docxDocumentExportRenderer.render(input, DocumentExportFormat.DOCX,
                List.of(this.outputDirectory))).isInstanceOf(IOException.class);
    }

    private Path render(DocumentExportInputVo input, String fileName) throws IOException {
        Path outputFile = this.outputDirectory.resolve(fileName);
        try (DocumentExportResult result = DocumentExportResult.render(input, DocumentExportFormat.DOCX,
                this.docxDocumentExportRenderer);
             OutputStream outputStream = Files.newOutputStream(outputFile)) {
            assertThat(result.getFileCount()).isOne();
            assertThat(result.writeFileTo(0, outputStream)).isPositive();
        }
        return outputFile;
    }

    private void assertElement(IBodyElement actual, ElementVo expected) {
        switch (expected) {
            case TextVo text -> {
                XWPFParagraph paragraph = (XWPFParagraph) actual;
                assertThat(paragraph.getText()).isEqualTo(text.getText());
                this.assertKoreanRun(paragraph.getRuns().getFirst());
            }
            case TableVo table -> {
                List<List<String>> expectedRowList = new ArrayList<>();
                expectedRowList.add(table.getHeader());
                expectedRowList.addAll(table.getRows());
                XWPFTable actualTable = (XWPFTable) actual;
                assertThat(actualTable.getRows()).hasSize(expectedRowList.size());
                for (int rowIndex = 0; rowIndex < expectedRowList.size(); rowIndex++) {
                    List<XWPFTableCell> cellList = actualTable.getRow(rowIndex).getTableCells();
                    assertThat(cellList).extracting(XWPFTableCell::getText)
                            .containsExactlyElementsOf(expectedRowList.get(rowIndex));
                    for (XWPFTableCell cell : cellList) {
                        this.assertKoreanRun(cell.getParagraphs().getFirst().getRuns().getFirst());
                    }
                }
            }
            case ImageVo image -> {
                XWPFRun run = ((XWPFParagraph) actual).getRuns().getFirst();
                assertThat(run.getEmbeddedPictures()).hasSize(1);
                XWPFPicture picture = run.getEmbeddedPictures().getFirst();
                assertThat(picture.getPictureData().getData()).isEqualTo(image.getBytes());
                assertThat(run.getCTR().getDrawingArray(0).getInlineArray(0).getDocPr().getDescr())
                        .isEqualTo(image.getAlt());
            }
        }
    }

    private void assertKoreanRun(XWPFRun run) {
        assertThat(run.getFontFamily(XWPFRun.FontCharRange.ascii))
                .isEqualTo(DocumentRenderingSettings.KOREAN_FONT_FAMILY);
        assertThat(run.getFontFamily(XWPFRun.FontCharRange.eastAsia))
                .isEqualTo(DocumentRenderingSettings.KOREAN_FONT_FAMILY);
    }

    private void assertSection(CTSectPr section, STPageOrientation.Enum orientation, int width, int height) {
        assertThat(section.getType().getVal()).isEqualTo(STSectionMark.NEXT_PAGE);
        assertThat(section.getPgSz().getOrient()).isEqualTo(orientation);
        assertThat(section.getPgSz().getW()).isEqualTo(BigInteger.valueOf(width));
        assertThat(section.getPgSz().getH()).isEqualTo(BigInteger.valueOf(height));
        CTPageMar margins = section.getPgMar();
        assertThat(List.of(margins.getTop(), margins.getBottom(), margins.getLeft(), margins.getRight()))
                .containsOnly(BigInteger.valueOf(1134));
    }

    private DocumentExportInputVo readFixture() throws IOException {
        JsonNode fixture = JsonMapper.builder().build().readTree(FIXTURE_DIRECTORY.resolve("two-page-ko.json").toFile());
        List<PageVo> pageList = new ArrayList<>();
        for (JsonNode page : fixture.required("pages")) {
            List<ElementVo> elementList = new ArrayList<>();
            for (JsonNode element : page.required("elements")) {
                elementList.add(switch (element.required("kind").stringValue()) {
                    case "text" -> TextVo.of(element.required("text").stringValue(), null);
                    case "table" -> TableVo.of(this.readCells(element.required("header")),
                            element.required("rows").valueStream().map(this::readCells).toList(), null);
                    case "image" -> ImageVo.of(Files.readAllBytes(
                                    FIXTURE_DIRECTORY.resolve(element.required("file").stringValue())),
                            element.required("alt").stringValue(), element.required("width").intValue(),
                            element.required("height").intValue(), null);
                    default -> throw new IllegalArgumentException("Unknown fixture element kind");
                });
            }
            pageList.add(PageVo.of(null, elementList));
        }
        return DocumentExportInputVo.of(fixture.required("title").stringValue(), pageList);
    }

    private List<String> readCells(JsonNode row) {
        return row.valueStream().map(JsonNode::stringValue).toList();
    }
}

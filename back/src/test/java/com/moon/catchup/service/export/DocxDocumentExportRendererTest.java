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
import org.apache.fontbox.ttf.CmapLookup;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFPicture;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openxmlformats.schemas.drawingml.x2006.wordprocessingDrawing.CTAnchor;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFramePr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblPPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STHAnchor;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STPageOrientation;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STSectionMark;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STVAnchor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/** 실제 DOCX의 네이티브 요소, 페이지 구역과 편집 후 재저장을 검증한다. */
public class DocxDocumentExportRendererTest {

    private static final Path FIXTURE_DIRECTORY = Path.of("../specs/issues/contracts/fixtures/document-export");
    private static final String EDITED_BODY = "편집한 한글 본문";
    private static final String EDITED_CELL = "편집한 표 셀";

    private final DocxDocumentExportRenderer docxDocumentExportRenderer = new DocxDocumentExportRenderer();

    @TempDir
    private Path outputDirectory;

    /** 실제 압축 파일의 관계와 글꼴 키를 사용해 본문·링크·표의 유니코드 매핑을 검증한다. */
    @Test
    public void embedsOnlyUsedGlyphsForTextLinksAndCells() throws IOException {
        String text = "정산 https://example.org";
        DocumentExportInputVo input = DocumentExportInputVo.of("문서", List.of(
                PageVo.of(TemplatePageOrientation.PORTRAIT, List.of(TextVo.of(text, null),
                        TableVo.of(List.of("기여"), List.of(List.of("성과")), null)))));
        Path path = this.render(input, "subset.docx");
        try (ZipFile archive = new ZipFile(path.toFile())) {
            assertThat(readXml(archive, "word/_rels/document.xml.rels")).contains("fontTable.xml");
            assertThat(readXml(archive, "word/_rels/fontTable.xml.rels")).contains("fonts/NotoSansKR.odttf");
            assertThat(readXml(archive, "word/settings.xml")).contains("embedTrueTypeFonts", "saveSubsetFonts");
            String table = readXml(archive, "word/fontTable.xml");
            assertThat(table).contains("Noto Sans KR", "embedRegular", "w:subsetted=\"true\"");
            byte[] bytes = decodeFont(archive, table);
            try (TrueTypeFont font = new TTFParser().parseEmbedded(new ByteArrayInputStream(bytes))) {
                assertThat(font.getNaming().getFontFamily()).isEqualTo(DocumentRenderingSettings.KOREAN_FONT_FAMILY);
                CmapLookup cmap = font.getUnicodeCmapLookup();
                (text + "기여성과").codePoints().forEach(code -> assertThat(cmap.getGlyphId(code)).isPositive());
                assertThat(cmap.getGlyphId('힣')).isZero();
            }
        }
    }

    /** BMP 밖에 있는 지원 문자는 원본 TTF를 포함해 보존한다. */
    @Test
    public void embedsOriginalForSupplementaryGlyph() throws IOException {
        DocumentExportInputVo input = DocumentExportInputVo.of("문서", List.of(
                PageVo.of(TemplatePageOrientation.PORTRAIT, List.of(TextVo.of(Character.toString(0x1f100), null)))));
        try (ZipFile archive = new ZipFile(this.render(input, "full.docx").toFile());
             InputStream original = DocumentRenderingSettings.openKoreanFont()) {
            String table = readXml(archive, "word/fontTable.xml");
            assertThat(table).contains("w:subsetted=\"false\"");
            assertThat(decodeFont(archive, table)).isEqualTo(original.readAllBytes());
        }
    }

    /**
     * 패키지 내부 XML을 읽는다.
     * @param archive 출력한 DOCX
     * @param name 문서 내부 경로
     * @return UTF-8 XML
     * @throws IOException 파일을 읽을 수 없는 경우
     */
    private static String readXml(ZipFile archive, String name) throws IOException {
        try (InputStream input = archive.getInputStream(archive.getEntry(name))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * 문서의 글꼴 키로 처음 32바이트를 복원한다.
     * @param archive 출력한 DOCX
     * @param table 글꼴 키가 포함된 XML
     * @return 복원한 TTF
     * @throws IOException 글꼴을 읽을 수 없는 경우
     */
    private static byte[] decodeFont(ZipFile archive, String table) throws IOException {
        String key = table.substring(table.indexOf('{') + 1, table.indexOf('}')).replace("-", "");
        byte[] mask = HexFormat.of().parseHex(key);
        try (InputStream input = archive.getInputStream(archive.getEntry("word/fonts/NotoSansKR.odttf"))) {
            byte[] bytes = input.readAllBytes();
            for (int index = 0; index < 32; index++) bytes[index] ^= mask[15 - index % 16];
            return bytes;
        }
    }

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

    /** 빈칸이 있어도 페이지와 그리드에 고정된 원본 문단, 내장 이미지와 표를 보존한다. */
    @Test
    public void placesGridElementsAtPageCoordinates() throws IOException {
        byte[] png = Files.readAllBytes(FIXTURE_DIRECTORY.resolve("workflow.png"));
        DocumentExportInputVo input = DocumentExportInputVo.of("그리드 배치", List.of(
                PageVo.of(TemplatePageOrientation.PORTRAIT, List.of(
                        TextVo.of("왼쪽 본문\nhttps://example.org/guide", GridTemplateBlockPlacementVo.of(1, 1, 5, 4)),
                        ImageVo.of(png, "오른쪽 그림", 240, 120, GridTemplateBlockPlacementVo.of(1, 7, 6, 4)),
                        TableVo.of(List.of("구분", "세부 내용"), List.of(List.of("상태", "완료")),
                                GridTemplateBlockPlacementVo.of(6, 1, 12, 3)),
                        TextVo.of("아래쪽 본문", GridTemplateBlockPlacementVo.of(14, 8, 5, 2))), 1, 16),
                PageVo.of(TemplatePageOrientation.PORTRAIT, List.of(), 2, 16),
                PageVo.of(TemplatePageOrientation.LANDSCAPE, List.of(
                        TextVo.of("가로 페이지", GridTemplateBlockPlacementVo.of(6, 7, 6, 2))), 5, 16)));
        Path samplePath = this.render(input, "grid.docx");
        Path editedPath = this.outputDirectory.resolve("edited-grid.docx");
        try (InputStream inputStream = Files.newInputStream(samplePath);
             XWPFDocument document = new XWPFDocument(inputStream)) {
            List<XWPFParagraph> paragraphList = document.getParagraphs();
            assertThat(paragraphList).hasSize(6);
            XWPFParagraph left = paragraphList.getFirst();
            assertThat(left.getText()).isEqualTo("왼쪽 본문\nhttps://example.org/guide");
            String linkId = left.getCTP().getHyperlinkArray(0).getId();
            assertThat(document.getHyperlinkByID(linkId).getURL()).isEqualTo("https://example.org/guide");
            this.assertFrame(left, 1134, 1134, 4016, 3643);
            XWPFParagraph image = paragraphList.get(1);
            this.assertFrame(image, 5953, 1750, 4819, 2409);
            assertThat(image.getRuns().getFirst().getEmbeddedPictures().getFirst().getPictureData().getData())
                    .isEqualTo(png);
            XWPFTable table = document.getTables().getFirst();
            CTTblPPr position = table.getCTTbl().getTblPr().getTblpPr();
            assertThat(position.getHorzAnchor()).isEqualTo(STHAnchor.PAGE);
            assertThat(position.getVertAnchor()).isEqualTo(STVAnchor.PAGE);
            assertThat(position.getTblpX()).isEqualTo(BigInteger.valueOf(1134 + table.getCellMarginLeft()));
            assertThat(position.getTblpY()).isEqualTo(BigInteger.valueOf(5687));
            assertThat(table.getWidth()).isEqualTo(9638);
            assertThat(table.getRow(1).getCell(1).getText()).isEqualTo("완료");
            this.assertFrame(paragraphList.get(2), 6756, 12972, 4016, 1821);
            this.assertSection(paragraphList.get(3).getCTP().getPPr().getSectPr(), STPageOrientation.PORTRAIT,
                    11906, 16838);
            this.assertSection(paragraphList.get(4).getCTP().getPPr().getSectPr(), STPageOrientation.PORTRAIT,
                    11906, 16838);
            this.assertFrame(paragraphList.getLast(), 8419, 4146, 7285, 1205);
            this.assertSection(document.getDocument().getBody().getSectPr(), STPageOrientation.LANDSCAPE,
                    16838, 11906);

            left.getRuns().getFirst().setText(EDITED_BODY, 0);
            table.getRow(1).getCell(1).getParagraphs().getFirst().getRuns().getFirst().setText(EDITED_CELL, 0);
            try (OutputStream outputStream = Files.newOutputStream(editedPath)) {
                document.write(outputStream);
            }
        }
        try (InputStream inputStream = Files.newInputStream(editedPath);
             XWPFDocument document = new XWPFDocument(inputStream)) {
            assertThat(document.getParagraphs().getFirst().getText()).startsWith(EDITED_BODY);
            this.assertFrame(document.getParagraphs().getFirst(), 1134, 1134, 4016, 3643);
            assertThat(document.getTables().getFirst().getRow(1).getCell(1).getText()).isEqualTo(EDITED_CELL);
        }
    }

    /**
     * 자유 배치 장식은 본문 뒤에 고정하고 실제 텍스트는 지정한 여백과 서식을 가진 문단으로 보존한다.
     * @throws IOException DOCX를 기록하거나 읽지 못하는 경우
     */
    @Test
    public void anchorsFreeformBackgroundBehindEditableParagraphs() throws IOException {
        Map<String, Object> block = Map.of("x", 5, "y", 10, "width", 65, "height", 40, "zIndex", 1, "style",
                Map.of("body", Map.of("color", "#123456"), "background", Map.of("color", "#eeeeee")));
        Map<String, Object> design = Map.of("margins", Map.of("left", 10, "top", 20),
                "commonStyle", Map.of("body", Map.of("fontSize", 16, "bold", true)), "blocks", Map.of("1", block));
        PageVo page = PageVo.of(TemplatePageOrientation.PORTRAIT,
                List.of(TextVo.of("원본", null, 1)), 1, 16, design);
        Path path = this.render(DocumentExportInputVo.of("서식", List.of(page)), "free.docx");
        try (XWPFDocument document = new XWPFDocument(Files.newInputStream(path))) {
            assertThat(document.getAllPictures()).hasSize(1);
            assertThat(document.getParagraphs().getFirst().getRuns().getFirst().getCTR()
                    .getDrawingArray(0).getAnchorArray(0).getBehindDoc()).isTrue();
            XWPFParagraph text = document.getParagraphs().getLast();
            this.assertFrame(text, 964, 1814, 3458, 2041);
            XWPFRun run = text.getRuns().getFirst();
            assertThat(run.isBold()).isTrue();
            assertThat(run.getFontSizeAsDouble()).isEqualTo(16);
            assertThat(run.getColor()).isEqualTo("123456");
            run.setText(EDITED_BODY, 0);
            assertThat(text.getText()).isEqualTo(EDITED_BODY);
        }
    }

    /**
     * 같은 위치에서 사진의 앞뒤로 장식이 겹치면 사진을 본문 프레임으로 올리지 않고
     * 세 개의 그림으로 나누어 배치한다. 입력 순서와 무관하게 배경 순서와 대체 설명을 유지한다.
     * @throws IOException 원본 그림이나 출력 문서를 읽지 못한 경우
     */
    @Test
    public void ordersFreeformPhotosBetweenBackgroundsWithoutFlatteningThem() throws IOException {
        byte[] png = Files.readAllBytes(FIXTURE_DIRECTORY.resolve("workflow.png"));
        Map<String, Object> photo = Map.of("x", 2, "y", 4, "width", 48, "height", 24, "zIndex", 1,
                "style", Map.of("background", Map.of("color", "#101010")));
        Map<String, Object> label = Map.of("x", 33, "y", 10, "width", 120, "height", 40, "zIndex", 2,
                "style", Map.of("background", Map.of("color", "#eaf3ff")));
        PageVo page = PageVo.of(TemplatePageOrientation.PORTRAIT, List.of(
                TextVo.of("겹치는 제목", null, 2), ImageVo.of(png, "작업 흐름", 240, 120, null, 1)),
                1, 16, Map.of("blocks", Map.of("1", photo, "2", label)));
        Path path = this.render(DocumentExportInputVo.of("겹치는 사진", List.of(page)), "layered.docx");
        try (XWPFDocument document = new XWPFDocument(Files.newInputStream(path))) {
            assertThat(document.getAllPictures()).hasSize(3);
            assertThat(document.getAllPictures().get(1).getData()).isEqualTo(png);
            List<CTAnchor> anchorList = document.getParagraphs().getFirst().getRuns().stream()
                    .map(run -> run.getCTR().getDrawingArray(0).getAnchorArray(0)).toList();
            assertThat(anchorList).hasSize(3).allMatch(CTAnchor::getBehindDoc);
            CTAnchor picture = anchorList.get(1);
            assertThat(picture.getDocPr().getDescr()).isEqualTo("작업 흐름");
            assertThat(picture.getRelativeHeight()).isGreaterThan(anchorList.getFirst().getRelativeHeight())
                    .isLessThan(anchorList.getLast().getRelativeHeight());
            assertThat(picture.getPositionH().getPosOffset()).isCloseTo(17 * 36000, within(1));
            assertThat(picture.getPositionV().getPosOffset()).isCloseTo(19 * 36000, within(1));
            assertThat(anchorList.getLast().getPositionH().getPosOffset()).isCloseTo(48 * 36000, within(1));
            assertThat(document.getParagraphs().getLast().getText()).isEqualTo("겹치는 제목");
        }
    }

    /** 잘못된 주소나 다른 프로토콜은 본문에만 남기고 유효한 웹 주소에만 링크를 연결한다. */
    @Test
    public void keepsInvalidLinksAndParagraphOrder() throws IOException {
        String text = "잘못된 https://bad% 호스트\nfile:///sample http://example.org/정상 끝";
        DocumentExportInputVo input = DocumentExportInputVo.of("링크", List.of(
                PageVo.of(null, List.of(TextVo.of(text, null), TextVo.of("다음 문단", null)))));
        Path output = this.render(input, "links.docx");
        try (InputStream stream = Files.newInputStream(output);
             XWPFDocument document = new XWPFDocument(stream)) {
            assertThat(document.getParagraphs()).extracting(XWPFParagraph::getText).containsExactly(text, "다음 문단");
            assertThat(document.getHyperlinks()).hasSize(1);
            assertThat(document.getHyperlinks()[0].getURL()).isEqualTo("http://example.org/%EC%A0%95%EC%83%81");
        }
    }

    /**
     * 워드 문단이 페이지 기준 좌표와 크기를 유지하는지 트윕 단위로 확인한다.
     * @param paragraph 저장 후 다시 읽은 문단
     * @param left 기대하는 왼쪽 위치
     * @param top 기대하는 위쪽 위치
     * @param width 기대하는 프레임 너비
     * @param height 기대하는 프레임 높이
     */
    private void assertFrame(XWPFParagraph paragraph, int left, int top, int width, int height) {
        CTFramePr frame = paragraph.getCTP().getPPr().getFramePr();
        assertThat(frame.getHAnchor()).isEqualTo(STHAnchor.PAGE);
        assertThat(frame.getVAnchor()).isEqualTo(STVAnchor.PAGE);
        assertThat(frame.getX()).isEqualTo(BigInteger.valueOf(left));
        assertThat(frame.getY()).isEqualTo(BigInteger.valueOf(top));
        assertThat(frame.getW()).isEqualTo(BigInteger.valueOf(width));
        assertThat(frame.getH()).isEqualTo(BigInteger.valueOf(height));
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

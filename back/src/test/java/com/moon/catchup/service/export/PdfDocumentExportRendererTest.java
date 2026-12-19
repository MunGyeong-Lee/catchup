package com.moon.catchup.service.export;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;

import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TableVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.export.DocumentOverflowVo;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/** 운영 렌더러가 작성한 PDF를 다시 열어 글, 표, 이미지와 페이지 경계를 검증한다. */
public class PdfDocumentExportRendererTest {
    private static final Path FIXTURE_DIRECTORY = Path.of("../specs/issues/contracts/fixtures/document-export");

    @TempDir
    private Path outputDirectory;

    @Test
    public void rendersTwoPageFixtureInReadingOrderWithEmbeddedFontAndOriginalImage() throws IOException {
        DocumentExportInputVo input = this.readFixture();
        Path path = this.render(input, "two-page-ko.pdf");
        try (PDDocument pdf = Loader.loadPDF(path.toFile())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(2);
            assertThat(pdf.getDocumentInformation().getTitle()).isEqualTo(input.getTitle());
            TableVo table = (TableVo) input.getPages().getFirst().getElements().get(2);
            assertThat(compact(pageText(pdf, 1))).containsSubsequence(
                    compact("첫째 페이지 작업 요약"),
                    compact("한글 본문과 줄바꿈을 확인합니다."),
                    compact("저장한 문장을 순서대로 읽습니다."),
                    compact(table.getHeader().getFirst()), compact(table.getHeader().getLast()),
                    compact(table.getRows().getFirst().getFirst()), compact(table.getRows().getFirst().getLast()),
                    compact(table.getRows().getLast().getFirst()), compact(table.getRows().getLast().getLast()),
                    compact("첫째 페이지 끝"));
            assertThat(pageText(pdf, 1)).containsPattern("확인합니다\\.\\R저장한 문장");
            assertThat(pageText(pdf, 2)).containsSubsequence("둘째 페이지 작업 이미지",
                    "파란 사각형에서 초록 사각형을 향하는 화살표", "그림 1 작업 진행 방향", "둘째 페이지 끝");
            for (int pageIndex = 0; pageIndex < 2; pageIndex++) {
                PDResources resources = pdf.getPage(pageIndex).getResources();
                assertThat(resources.getFontNames()).isNotEmpty();
                for (COSName fontName : resources.getFontNames()) {
                    assertThat(resources.getFont(fontName).isEmbedded()).isTrue();
                    assertThat(resources.getFont(fontName).getName()).contains("NanumGothic");
                }
                assertThat(pdf.getPage(pageIndex).getMediaBox().getWidth()).isCloseTo(595.28f, within(0.02f));
            }
            assertThat(pdf.getPage(0).getResources().getXObjectNames()).isEmpty();
            this.assertFixtureImage(pdf.getPage(1).getResources());
            this.rasterize(pdf, "fixture");
        }
    }

    @Test
    public void movesRowsWholeAndSplitsOnlyOversizedRowsWithRepeatingHeaders() throws IOException {
        List<String> longLineList = IntStream.rangeClosed(1, 97)
                .mapToObj(index -> "긴 셀 내용 %03d 끝".formatted(index)).toList();
        TableVo table = TableVo.of(List.of("왼쪽 머리글", "오른쪽 머리글"), List.of(
                List.of("첫 행 시작\n첫 행 끝", "첫 행 값"),
                List.of("긴 행 이름", String.join("\n", longLineList)),
                List.of("마지막 행", "마지막 값")), null);
        DocumentExportInputVo input = DocumentExportInputVo.of("표 분할", List.of(
                PageVo.of(null, List.of(TextVo.of("앞쪽 본문\n".repeat(41) + "앞쪽 끝", null), table,
                        TextVo.of("표 다음 본문", null))),
                PageVo.of(TemplatePageOrientation.LANDSCAPE, List.of(TextVo.of("다음 입력 페이지", null)))));

        try (PDDocument pdf = Loader.loadPDF(this.render(input, "table-overflow.pdf").toFile())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(5);
            assertThat(pageText(pdf, 1)).contains("앞쪽 끝").doesNotContain("왼쪽 머리글", "첫 행 시작");
            assertThat(pageText(pdf, 2)).containsSubsequence("왼쪽 머리글", "오른쪽 머리글", "첫 행 시작", "첫 행 끝");
            List<String> extractedLongLineList = new ArrayList<>();
            for (int pageNumber = 2; pageNumber <= 4; pageNumber++) {
                String text = pageText(pdf, pageNumber);
                assertThat(text).startsWith("왼쪽 머리글");
                assertThat(text).containsOnlyOnce("왼쪽 머리글").containsOnlyOnce("오른쪽 머리글");
                text.lines().filter(line -> line.contains("긴 셀 내용"))
                        .map(line -> line.substring(line.indexOf("긴 셀 내용")).strip())
                        .forEach(extractedLongLineList::add);
                assertThat(pdf.getPage(pageNumber - 1).getMediaBox().getHeight()).isCloseTo(841.89f, within(0.02f));
            }
            assertThat(extractedLongLineList).containsExactlyElementsOf(longLineList);
            assertThat(pageText(pdf, 4)).containsSubsequence("긴 셀 내용 097 끝", "마지막 행", "마지막 값", "표 다음 본문");
            assertThat(pageText(pdf, 5).strip()).isEqualTo("다음 입력 페이지");
            assertThat(pdf.getPage(4).getMediaBox().getWidth()).isCloseTo(841.89f, within(0.02f));
            assertThat(pdf.getPage(4).getMediaBox().getHeight()).isCloseTo(595.28f, within(0.02f));
            this.rasterize(pdf, "overflow");
        }
    }

    @Test
    public void printsOversizedHeaderOnlyOnceAndContinuesWithBody() throws IOException {
        List<String> headerLineList = IntStream.rangeClosed(1, 47)
                .mapToObj(index -> "긴 머리글 %02d".formatted(index)).toList();
        TableVo table = TableVo.of(List.of(String.join("\n", headerLineList)), List.of(List.of("표 본문")), null);
        DocumentExportInputVo input = DocumentExportInputVo.of("긴 머리글", List.of(PageVo.of(null, List.of(table))));
        try (PDDocument pdf = Loader.loadPDF(this.render(input, "header-overflow.pdf").toFile())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(2);
            List<String> expectedLineList = new ArrayList<>(headerLineList);
            expectedLineList.add("표 본문");
            assertThat(new PDFTextStripper().getText(pdf).lines().toList()).containsExactlyElementsOf(expectedLineList);
            this.rasterize(pdf, "header-overflow");
        }
    }

    @Test
    public void wrapsUnspacedTextAndPreservesAnExplicitBlankPage() throws IOException {
        String longText = "가나다라마바사아자차".repeat(310);
        DocumentExportInputVo input = DocumentExportInputVo.of("본문 넘김", List.of(
                PageVo.of(TemplatePageOrientation.LANDSCAPE, List.of(TextVo.of(longText + "\n마지막 줄", null))),
                PageVo.of(null, List.of())));
        try (PDDocument pdf = Loader.loadPDF(this.render(input, "text-overflow.pdf").toFile())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(3);
            assertThat(compact(pageText(pdf, 1) + pageText(pdf, 2))).isEqualTo(longText + "마지막줄");
            assertThat(pageText(pdf, 2)).endsWith("마지막 줄\n");
            assertThat(pageText(pdf, 3)).isBlank();
            assertThat(pdf.getPage(1).getMediaBox().getWidth()).isCloseTo(841.89f, within(0.02f));
            assertThat(pdf.getPage(2).getMediaBox().getWidth()).isCloseTo(595.28f, within(0.02f));
        }
    }

    @Test
    public void reportsUnreadableImageAsConversionFailure() {
        DocumentExportInputVo input = DocumentExportInputVo.of("손상된 그림", List.of(PageVo.of(null,
                List.of(TextVo.of("그림 앞 본문", null), ImageVo.of(new byte[] {1, 2, 3}, "그림", 10, 10, null)))));
        assertThatThrownBy(() -> this.render(input, "invalid-image.pdf")).isInstanceOf(IOException.class);
        assertThat(this.outputDirectory.resolve("invalid-image.pdf")).doesNotExist();
    }

    /**
     * 세로 A4에서 20mm 여백, 비어 있는 행, 6열 너비와 이미지의 중앙 정렬을 픽셀로 확인한다.
     * @throws IOException PDF 또는 표본 이미지를 읽고 쓸 수 없는 경우
     */
    @Test
    public void positionsGridTextAndImageAboveMergedTable() throws IOException {
        BufferedImage picture = new BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(picture, "PNG", png);
        PageVo page = PageVo.of(TemplatePageOrientation.PORTRAIT, List.of(
                TextVo.of("왼쪽", GridTemplateBlockPlacementVo.of(1, 1, 6, 4), 7),
                ImageVo.of(png.toByteArray(), "대체 설명", 20, 10,
                        GridTemplateBlockPlacementVo.of(1, 7, 6, 4), 8),
                TableVo.of(List.of("항목", "내용"), List.of(List.of("첫째", "실적")),
                        GridTemplateBlockPlacementVo.of(7, 1, 12, 3), 9)), 1, 16);
        DocumentExportInputVo input = DocumentExportInputVo.of("배치", List.of(page));
        assertThat(new PdfDocumentExportRenderer().inspect(input)).isEmpty();
        try (PDDocument pdf = Loader.loadPDF(this.render(input, "grid.pdf").toFile())) {
            assertThat(pdf.getNumberOfPages()).isOne();
            assertThat(pageText(pdf, 1)).contains("왼쪽", "실적").doesNotContain("대체 설명");
            BufferedImage raster = new PDFRenderer(pdf).renderImageWithDPI(0, 72);
            // 오른쪽 블록은 x=298~539, y=57~239이고 원본 비율 2:1에 맞춰 y=88~208을 채운다.
            assertThat(raster.getRGB(400, 65)).isEqualTo(-1);
            assertThat(raster.getRGB(400, 100)).isEqualTo(0xff000000);
            assertThat(raster.getRGB(400, 215)).isEqualTo(-1);
            assertThat(raster.getRGB(100, 100)).isEqualTo(-1);
            assertThat(raster.getRGB(298, 260)).isEqualTo(-1);
            assertThat(raster.getRGB(297, 340)).isNotEqualTo(-1);
        }
    }

    /**
     * 원본 페이지 번호와 블록 ID로 세로 초과량을 식별하고 미리보기에서 이웃 영역을 보호한다.
     * @throws IOException PDF를 변환하거나 측정할 수 없는 경우
     */
    @Test
    public void measuresAndClipsGridOverflowWithoutPushingTheNextBlock() throws IOException {
        PageVo page = PageVo.of(TemplatePageOrientation.LANDSCAPE, List.of(
                TextVo.of("한 줄\n두 줄\n세 줄", GridTemplateBlockPlacementVo.of(1, 1, 5, 1), 14),
                TableVo.of(List.of("제목"), List.of(List.of("본문")),
                        GridTemplateBlockPlacementVo.of(1, 8, 5, 1), 21),
                TextVo.of("다음", GridTemplateBlockPlacementVo.of(5, 1, 12, 1), 32)), 6, 20);
        DocumentExportInputVo input = DocumentExportInputVo.of("초과", List.of(page));
        List<DocumentOverflowVo> overflowList = new PdfDocumentExportRenderer().inspect(input);
        assertThat(overflowList).extracting(DocumentOverflowVo::getBlock).containsExactly(14, 21);
        for (DocumentOverflowVo overflow : overflowList) {
            assertThat(overflow.getPage()).isEqualTo(6);
            float contentHeight = overflow.getBlock() == 14 ? 48 : 44;
            assertThat(overflow.getExcess()).isCloseTo(contentHeight - 170 * 72f / 25.4f / 20, within(0.01f));
        }
        try (PDDocument pdf = Loader.loadPDF(this.render(input, "grid-overflow.pdf").toFile())) {
            assertThat(pdf.getNumberOfPages()).isOne();
            assertThat(pageText(pdf, 1)).contains("한 줄", "다음").doesNotContain("세 줄", "본문");
            BufferedImage raster = new PDFRenderer(pdf).renderImageWithDPI(0, 72);
            for (int y = 83; y < 150; y++) {
                for (int x = 0; x < raster.getWidth(); x++) {
                    assertThat(raster.getRGB(x, y)).isEqualTo(-1);
                }
            }
        }
    }

    /**
     * 한 글자보다 좁은 표 셀은 가로 초과로 안내하고 이미지 검사에서는 원본을 해석하지 않는다.
     * @throws IOException 글꼴을 측정하지 못한 경우
     */
    @Test
    public void detectsNarrowCellsAndSkipsImageDecodingDuringInspection() throws IOException {
        PageVo page = PageVo.of(TemplatePageOrientation.PORTRAIT, List.of(
                TableVo.of(List.of(), List.of(List.of("글", "자", "폭", "검", "사")),
                        GridTemplateBlockPlacementVo.of(1, 1, 1, 8), 1),
                ImageVo.of(new byte[]{1}, null, 10, 10, GridTemplateBlockPlacementVo.of(1, 3, 5, 2), 2)), 1, 16);
        assertThat(new PdfDocumentExportRenderer().inspect(DocumentExportInputVo.of("표", List.of(page))))
                .extracting(DocumentOverflowVo::getBlock).containsExactly(1);
    }

    /**
     * 줄바꿈한 URL 조각은 같은 전체 주소로 연결하고 웹 주소가 아닌 문자열은 그대로 둔다.
     * @throws IOException PDF를 변환하거나 주석을 읽지 못한 경우
     */
    @Test
    public void preservesTheWholeUrlAcrossWrappedLines() throws IOException {
        String url = "https://example.com/portfolio/abcdefghijk0123456789";
        TextVo text = TextVo.of("웹 " + url + " ftp://example.com", GridTemplateBlockPlacementVo.of(1, 1, 3, 6), 2);
        DocumentExportInputVo input = DocumentExportInputVo.of("웹 링크", List.of(PageVo.of(null, List.of(text))));
        try (PDDocument pdf = Loader.loadPDF(this.render(input, "links.pdf").toFile())) {
            assertThat(pdf.getPage(0).getAnnotations()).hasSizeGreaterThan(1).allSatisfy(annotation -> {
                PDAnnotationLink link = (PDAnnotationLink) annotation;
                assertThat(((PDActionURI) link.getAction()).getURI()).isEqualTo(url);
                assertThat(link.getRectangle().getWidth()).isPositive();
            });
        }
    }

    /**
     * 자유 배치에서 페이지 여백, 겹침 순서와 반투명 장식을 실제 PDF 픽셀로 대조한다.
     * @throws IOException PDF 렌더링 또는 좌표 확인 실패 시
     */
    @Test
    public void paintsFreeformLayersWithMarginsAndOpacity() throws IOException {
        Map<String, Object> rear = Map.of("x", 0, "y", 0, "width", 80, "height", 60, "zIndex", 0,
                "style", Map.of("background", Map.of("color", "#0000ff")));
        Map<String, Object> front = Map.of("x", 40, "y", 10, "width", 60, "height", 40, "zIndex", 1,
                "style", Map.of("background", Map.of("color", "#ff0000", "opacity", 0.5), "radius", 4,
                        "borders", Map.of("left", Map.of("style", "SOLID", "color", "#00ff00", "width", 5)),
                        "shadow", Map.of("color", "#000000", "opacity", 0.5, "x", 3, "y", 3, "blur", 1)));
        Map<String, Object> design = Map.of("background", Map.of("color", "#ffff00"),
                "margins", Map.of("left", 10, "top", 20), "blocks", Map.of("1", front, "2", rear));
        PageVo page = PageVo.of(TemplatePageOrientation.LANDSCAPE,
                List.of(TextVo.of("", null, 1), TextVo.of("뒤", null, 2)), 1, 16, design);
        DocumentExportInputVo input = DocumentExportInputVo.of("배치", List.of(page));
        assertThat(new PdfDocumentExportRenderer().inspect(input)).isEmpty();
        try (PDDocument pdf = Loader.loadPDF(this.render(input, "free.pdf").toFile())) {
            BufferedImage image = new PDFRenderer(pdf).renderImageWithDPI(0, 72);
            assertThat(image.getRGB(24, 120) & 0xffffff).isEqualTo(0xffff00);
            assertThat(image.getRGB(45, 120) & 0xffffff).isEqualTo(0x0000ff);
            assertThat(image.getRGB(144, 120) & 0xffffff).isEqualTo(0x00ff00);
            int overlap = image.getRGB(180, 120);
            assertThat((overlap >> 16) & 255).isBetween(126, 129);
            assertThat(overlap & 255).isBetween(126, 129);
            assertThat(image.getRGB(315, 120) & 0xffffff).isNotEqualTo(0xffff00);
        }
    }

    /**
     * 빈 페이지의 배경 이미지는 유지하고 블록의 개별 글자 크기와 내부 여백을 분량 검사에 적용한다.
     * @throws IOException 이미지 및 PDF 처리 실패 시
     */
    @Test
    public void measuresStyledTextAndKeepsEmptyPageBackground() throws IOException {
        String image = Base64.getEncoder().encodeToString(Files.readAllBytes(FIXTURE_DIRECTORY.resolve("workflow.png")));
        PageVo blank = PageVo.of(TemplatePageOrientation.PORTRAIT, List.of(), 1, 16,
                Map.of("background", Map.of("image", "data:image/png;base64," + image, "fit", "CONTAIN")));
        Map<String, Object> design = Map.of("commonStyle", Map.of("body", Map.of("fontSize", 8)), "blocks", Map.of(
                "1", Map.of("x", 1, "y", 2, "width", 70, "height", 10, "zIndex", 1),
                "2", Map.of("x", 1, "y", 20, "width", 70, "height", 10, "zIndex", 2,
                        "style", Map.of("body", Map.of("fontSize", 24, "bold", true)))));
        PageVo page = PageVo.of(TemplatePageOrientation.PORTRAIT,
                List.of(TextVo.of("첫 줄", null, 1), TextVo.of("둘째 줄", null, 2)), 3, 16, design);
        DocumentExportInputVo input = DocumentExportInputVo.of("배경", List.of(blank, page));
        assertThat(new PdfDocumentExportRenderer().inspect(input)).extracting(DocumentOverflowVo::getBlock)
                .containsExactly(2);
        try (PDDocument pdf = Loader.loadPDF(this.render(input, "free-image.pdf").toFile())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(2);
            assertThat(pdf.getPage(0).getResources().getXObjectNames()).isNotEmpty();
            assertThat(new PDFTextStripper().getText(pdf)).contains("첫 줄", "둘째 줄");
        }
    }

    /**
     * 색상과 사진을 합친 배경에는 투명도를 한 번만 적용한다.
     * @throws IOException 이미지 또는 PDF의 변환에 실패한 경우
     */
    @Test
    public void blendsBackgroundAndImageAsOneLayer() throws IOException {
        BufferedImage picture = new BufferedImage(3, 3, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(picture, "PNG", png);
        String image = "data:image/png;base64," + Base64.getEncoder().encodeToString(png.toByteArray());
        Map<String, Object> design = Map.of("background", Map.of("color", "#ff0000", "image", image,
                "fit", "STRETCH", "opacity", 0.5));
        PageVo page = PageVo.of(TemplatePageOrientation.PORTRAIT, List.of(), 1, 16, design);
        DocumentExportInputVo input = DocumentExportInputVo.of("합성", List.of(page));
        try (PDDocument pdf = Loader.loadPDF(this.render(input, "opacity.pdf").toFile())) {
            int pixel = new PDFRenderer(pdf).renderImageWithDPI(0, 72).getRGB(100, 100);
            assertThat((pixel >> 16) & 255).isBetween(126, 129);
            assertThat((pixel >> 8) & 255).isBetween(126, 129);
            assertThat(pixel & 255).isBetween(126, 129);
        }
    }

    private Path render(DocumentExportInputVo input, String filename) throws IOException {
        Path path = this.outputDirectory.resolve(filename);
        try (DocumentExportResult result = DocumentExportResult.render(input, DocumentExportFormat.PDF,
                new PdfDocumentExportRenderer());
                OutputStream outputStream = Files.newOutputStream(path)) {
            assertThat(result.getFileCount()).isEqualTo(1);
            assertThat(result.writeFileTo(0, outputStream)).isPositive();
        }
        return path;
    }

    private static String pageText(PDDocument pdf, int pageNumber) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setStartPage(pageNumber);
        stripper.setEndPage(pageNumber);
        return stripper.getText(pdf);
    }

    private static String compact(String text) {
        return text.replaceAll("\\s+", "");
    }

    private void assertFixtureImage(PDResources resources) throws IOException {
        assertThat(resources.getXObjectNames()).hasSize(1);
        PDXObject object = resources.getXObject(resources.getXObjectNames().iterator().next());
        assertThat(object).isInstanceOf(PDImageXObject.class);
        BufferedImage decoded = ((PDImageXObject) object).getImage();
        BufferedImage original = ImageIO.read(FIXTURE_DIRECTORY.resolve("workflow.png").toFile());
        assertThat(decoded.getWidth()).isEqualTo(original.getWidth());
        assertThat(decoded.getHeight()).isEqualTo(original.getHeight());
        assertThat(decoded.getRGB(0, 0, decoded.getWidth(), decoded.getHeight(), null, 0, decoded.getWidth()))
                .isEqualTo(original.getRGB(0, 0, original.getWidth(), original.getHeight(), null, 0, original.getWidth()));
    }

    private void rasterize(PDDocument pdf, String name) throws IOException {
        PDFRenderer renderer = new PDFRenderer(pdf);
        for (int pageIndex = 0; pageIndex < pdf.getNumberOfPages(); pageIndex++) {
            BufferedImage image = renderer.renderImageWithDPI(pageIndex, 72);
            assertThat(ImageIO.write(image, "PNG", this.outputDirectory.resolve(
                    name + "-" + (pageIndex + 1) + ".png").toFile())).isTrue();
            for (int offset = 0; offset < 54; offset++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    assertThat(image.getRGB(x, offset)).isEqualTo(-1);
                    assertThat(image.getRGB(x, image.getHeight() - 1 - offset)).isEqualTo(-1);
                }
                for (int y = 0; y < image.getHeight(); y++) {
                    assertThat(image.getRGB(offset, y)).isEqualTo(-1);
                    assertThat(image.getRGB(image.getWidth() - 1 - offset, y)).isEqualTo(-1);
                }
            }
        }
    }

    private DocumentExportInputVo readFixture() throws IOException {
        JsonNode fixture = JsonMapper.shared().readTree(FIXTURE_DIRECTORY.resolve("two-page-ko.json").toFile());
        List<PageVo> pageList = new ArrayList<>();
        for (JsonNode page : fixture.required("pages")) {
            List<ElementVo> elementList = new ArrayList<>();
            for (JsonNode element : page.required("elements")) {
                elementList.add(switch (element.required("kind").stringValue()) {
                    case "text" -> TextVo.of(element.required("text").stringValue(), null);
                    case "table" -> TableVo.of(readCells(element.required("header")),
                            element.required("rows").valueStream().map(PdfDocumentExportRendererTest::readCells).toList(),
                            null);
                    case "image" -> ImageVo.of(
                            Files.readAllBytes(FIXTURE_DIRECTORY.resolve(element.required("file").stringValue())),
                            element.required("alt").stringValue(), element.required("width").intValue(),
                            element.required("height").intValue(), null);
                    default -> throw new IllegalArgumentException("Unknown fixture element kind");
                });
            }
            pageList.add(PageVo.of(null, elementList));
        }
        return DocumentExportInputVo.of(fixture.required("title").stringValue(), pageList);
    }

    private static List<String> readCells(JsonNode row) {
        return row.valueStream().map(JsonNode::stringValue).toList();
    }
}

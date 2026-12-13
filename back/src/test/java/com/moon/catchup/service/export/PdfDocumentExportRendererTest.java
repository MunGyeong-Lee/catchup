package com.moon.catchup.service.export;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;

import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TableVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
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

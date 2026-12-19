package com.moon.catchup.service.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.export.DocumentOverflowVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.UnderlinePatterns;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBorder;

/** 동일한 자유 배치 원본을 PDF와 Word로 변환해 서식, 문단, 구성 순서를 확인한다. */
public class RichTextLayoutTest {
    private static final String ADDRESS = "https://example.org/portfolio";
    private static final String TEXT = "경험 링크\n요약\n항목\n성과\n이전 35\n이후 72";
    private static final List<Map<String, Object>> CONTENT = List.of(
            Map.of("type", "TEXT", "align", "CENTER", "text", "경험 링크\n요약",
                    "runs", List.of(Map.of("text", "경험 ", "fontSize", 22, "bold", true, "color", "#121212"),
                            Map.of("text", "링크", "italic", true, "underline", true, "strike", true,
                                    "highlight", "#ffee00", "href", ADDRESS, "letterSpacing", 2),
                            Map.of("text", "\n요약"))),
            Map.of("type", "DIVIDER", "width", 2, "color", "#00ffff", "style", "DASHED"),
            Map.of("type", "TEXT", "text", "항목", "list", "NUMBER"),
            Map.of("type", "METRIC_CARD", "direction", "ROW", "title", "성과", "items", List.of(
                    Map.of("label", "이전", "value", "35"),
                    Map.of("label", "이후", "value", "72", "valueStyle", Map.of("fontSize", 17, "color", "#334455")))));

    @TempDir
    private Path directory;

    /**
     * 줄바꿈과 웹 주소는 원본에 연결되고 내부 유형명은 출력하지 않는다.
     * @throws IOException PDF 기록·조회 실패 시
     */
    @Test
    public void drawsRunsWithHyperlinkAndOrderedFields() throws IOException {
        DocumentExportInputVo input = this.input(CONTENT, TEXT, 100);
        PdfDocumentExportRenderer renderer = new PdfDocumentExportRenderer();
        assertThat(renderer.inspect(input)).isEmpty();
        Path file = this.directory.resolve("styled.pdf");
        renderer.render(input, DocumentExportFormat.PDF, List.of(file));
        try (PDDocument document = Loader.loadPDF(file.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            // 명시한 2pt 자간을 추출기가 단어 사이의 공백으로 추론하지 않도록 한다.
            stripper.setSpacingTolerance(1);
            assertThat(stripper.getText(document)).containsSubsequence("경험", "링크", "요약",
                    "1.", "항목", "성과", "이전", "35", "이후", "72").doesNotContain("METRIC_CARD", "DIVIDER");
            assertThat(document.getPage(0).getAnnotations()).singleElement().satisfies(annotation ->
                    assertThat(((PDActionURI) ((PDAnnotationLink) annotation).getAction()).getURI()).isEqualTo(ADDRESS));
        }
    }

    /**
     * Word에서는 문단 내 명시적 줄바꿈, 부분 서식, 링크, 구분선과 가로로 나열한 카드 항목을 편집할 수 있다.
     * @throws IOException DOCX 기록·조회 실패 시
     */
    @Test
    public void keepsEditableWordFormattingAndCardColumns() throws IOException {
        Path file = this.directory.resolve("styled.docx");
        new DocxDocumentExportRenderer().render(this.input(CONTENT, TEXT, 100), DocumentExportFormat.DOCX, List.of(file));
        try (InputStream stream = Files.newInputStream(file); XWPFDocument document = new XWPFDocument(stream)) {
            List<XWPFParagraph> paragraphs = document.getParagraphs();
            XWPFParagraph heading = paragraphs.getFirst();
            assertThat(heading.getText()).contains("경험 링크\n요약");
            assertThat(heading.getAlignment()).isEqualTo(ParagraphAlignment.CENTER);
            assertThat(heading.getRuns().getFirst().getFontSizeAsDouble()).isEqualTo(22);
            assertThat(heading.getRuns().getFirst().isBold()).isTrue();
            XWPFRun link = heading.getRuns().get(1);
            assertThat(link.isItalic()).isTrue();
            assertThat(link.getUnderline()).isEqualTo(UnderlinePatterns.SINGLE);
            assertThat(link.isStrikeThrough()).isTrue();
            assertThat(link.getCharacterSpacing()).isEqualTo(40);
            assertThat(link.getCTR().getRPr().getShdArray(0).isSetFill()).isTrue();
            assertThat(document.getHyperlinkByID(heading.getCTP().getHyperlinkArray(0).getId()).getURL()).isEqualTo(ADDRESS);
            assertThat(paragraphs.get(1).getCTP().getPPr().getPBdr().getTop().getVal()).isEqualTo(STBorder.DASHED);
            assertThat(paragraphs.get(2).getText()).isEqualTo("1. 항목");
            assertThat(paragraphs.get(4).getCTP().getPPr().getFramePr().getY())
                    .isEqualTo(paragraphs.get(5).getCTP().getPPr().getFramePr().getY());
            assertThat(paragraphs.get(4).getCTP().getPPr().getFramePr().getX())
                    .isNotEqualTo(paragraphs.get(5).getCTP().getPPr().getFramePr().getX());
            XWPFRun metric = paragraphs.getLast().getRuns().getLast();
            assertThat(metric.getText(0)).isEqualTo("72");
            assertThat(metric.getFontSizeAsDouble()).isEqualTo(17);
            assertThat(metric.getColor()).isEqualTo("334455");
        }
    }

    /**
     * 측정은 실제 구간 크기와 행간, 앞뒤 여백, 구분선을 포함하고 변경된 일반 본문에는 적용하지 않는다.
     * @throws IOException PDF 측정 또는 기록 실패 시
     */
    @Test
    public void includesSpacingInOverflowAndDiscardsStaleDesign() throws IOException {
        List<Map<String, Object>> content = List.of(Map.of("type", "TEXT", "text", "원본", "spaceBefore", 3,
                "spaceAfter", 5, "lineHeight", 200, "runs", List.of(Map.of("text", "원본", "fontSize", 21))),
                Map.of("type", "DIVIDER", "width", 2));
        PdfDocumentExportRenderer renderer = new PdfDocumentExportRenderer();
        List<DocumentOverflowVo> overflowList = renderer.inspect(this.input(content, "원본", 16));
        assertThat(overflowList).singleElement().satisfies(value ->
                assertThat(value.getExcess()).isCloseTo(60 - 12 * 72f / 25.4f, within(0.01f)));
        DocumentExportInputVo edited = this.input(content, "교체", 16);
        assertThat(renderer.inspect(edited)).isEmpty();
        Path file = this.directory.resolve("edited.pdf");
        renderer.render(edited, DocumentExportFormat.PDF, List.of(file));
        try (PDDocument document = Loader.loadPDF(file.toFile())) {
            assertThat(new PDFTextStripper().getText(document).strip()).isEqualTo("교체");
        }
    }

    /**
     * 같은 문단과 카드를 가진 블록을 구성한다.
     * @param content 저장한 텍스트와 서식
     * @param text 현재 가이드 본문
     * @param height 블록 높이(mm)
     * @return 출력 입력
     */
    private DocumentExportInputVo input(List<Map<String, Object>> content, String text, int height) {
        Map<String, Object> block = Map.of("x", 5, "y", 7, "width", 150, "height", height, "content", content);
        return DocumentExportInputVo.of("부분 서식", List.of(PageVo.of(TemplatePageOrientation.PORTRAIT,
                List.of(TextVo.of(text, null, 1)), 1, 16, Map.of("blocks", Map.of("1", block)))));
    }
}

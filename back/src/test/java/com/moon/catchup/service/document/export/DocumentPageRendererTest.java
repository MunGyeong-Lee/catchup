package com.moon.catchup.service.document.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 편집기 mm 기준 위치와 한글 줄바꿈, PNG 순서를 검증한다. */
public class DocumentPageRendererTest {
    /** 글꼴마다 한글·영문·숫자의 폭을 측정하고 마지막 줄이 여백 경계 안에 있는지 확인한다. */
    @Test
    public void embedsRegularFontsAndMatchesPngAtPageBoundary() throws Exception {
        JsonNode pages = JsonMapper.shared().readTree("""
                [{"blocks":[
                  {"type":"TEXT","fontFamily":"serif","width":100,"height":15,"text":"한글 Wi12 韓글"},
                  {"type":"TABLE","fontFamily":"monospace","width":100,"height":15,"y":20,"cells":[["한글 Wi12"]]},
                  {"type":"TEXT","fontFamily":"sans-serif","width":100,"height":15,"y":40,"text":"한글 Wi12"},
                  {"type":"TEXT","fontFamily":"monospace","width":7.8,"height":11.65,"y":255.35,"text":"한A1글B2"}
                ]}]
                """);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        try (PDDocument pdf = new PDDocument()) {
            DocumentPageRenderer renderer = new DocumentPageRenderer(pdf);
            renderer.drawPages(pages, id -> null);
            renderer.writeImages(png);
        }
        try (PDDocument pdf = new PDDocument()) {
            new DocumentPageRenderer(pdf).drawPages(pages, id -> null);
            pdf.save(output);
        }
        try (PDDocument pdf = Loader.loadPDF(output.toByteArray())) {
            assertThat(pdf.getNumberOfPages()).isOne();
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition position) {
                    String name = position.getFont().getName();
                    assertThat(position.getFont().isEmbedded()).isTrue();
                    assertThat(name).doesNotContain("Bold");
                    if ("韓".equals(position.getUnicode())) {
                        assertThat(name).contains("NotoSansKR");
                    } else if (position.getYDirAdj() < 90) {
                        assertThat(name).contains("NanumMyeongjo");
                    } else if (position.getYDirAdj() < 140 || position.getYDirAdj() > 700) {
                        assertThat(name).contains("NanumGothicCoding");
                    } else {
                        assertThat(name).contains("NotoSansKR");
                    }
                    super.processTextPosition(position);
                }
            };
            assertThat(stripper.getText(pdf)).contains("한글 Wi12 韓글", "한A1\n글B2");
            BufferedImage actual = ImageIO.read(new ByteArrayInputStream(png.toByteArray()));
            BufferedImage expected = new PDFRenderer(pdf).renderImageWithDPI(0, 150);
            for (int y = 0; y < expected.getHeight(); y++) {
                assertThat(actual.getRGB(0, y, actual.getWidth(), 1, null, 0, actual.getWidth()))
                        .isEqualTo(expected.getRGB(0, y, expected.getWidth(), 1, null, 0, expected.getWidth()));
            }
        }
    }

    /** 기본 여백 15mm 안쪽에서 시작하며 한글 두 글자마다 자동 개행한다. */
    @Test
    public void measuresKoreanGlyphsAndMargins() throws Exception {
        JsonNode pages = JsonMapper.shared().readTree("""
                [{"blocks":[{"type":"TEXT","x":5,"y":3,"width":8,"height":20,"fontSize":11,"text":"한글문서"}]}]
                """);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (PDDocument pdf = new PDDocument()) {
            new DocumentPageRenderer(pdf).drawPages(pages, id -> null);
            pdf.save(output);
        }
        try (PDDocument pdf = Loader.loadPDF(output.toByteArray())) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition position) {
                    if ("한".equals(position.getUnicode())) {
                        assertThat(position.getXDirAdj()).isBetween(56.6f, 56.8f);
                        assertThat(position.getYDirAdj()).isBetween(63.3f, 63.6f);
                        assertThat(position.getFontSizeInPt()).isEqualTo(11);
                        assertThat(position.getFont().isEmbedded()).isTrue();
                    }
                    super.processTextPosition(position);
                }
            };
            assertThat(stripper.getText(pdf)).contains("한글\n문서");
        }
    }

    /** 여러 장은 저장 순서대로 PNG를 담고, 여백과 겹치는 도형의 순서를 유지한다. */
    @Test
    public void packsPagesInArrayOrder() throws Exception {
        JsonNode pages = JsonMapper.shared().readTree("""
                [{"margins":{"left":5,"top":5},"blocks":[
                  {"type":"LINE","width":10,"height":10,"color":"#000000"},
                  {"type":"SHAPE","width":10,"height":10,"color":"#ff0000","round":true}]},
                 {"orientation":"LANDSCAPE","blocks":[
                  {"type":"TABLE","width":30,"height":20,"cells":[["한","글"]]},
                  {"type":"IMAGE","x":40,"width":10,"height":10,"assetId":"00000000-0000-0000-0000-000000000001"}]}]
                """);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (PDDocument pdf = new PDDocument()) {
            DocumentPageRenderer renderer = new DocumentPageRenderer(pdf);
            BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
            image.setRGB(0, 0, Color.BLUE.getRGB());
            renderer.drawPages(pages, id -> {
                assertThat(id.toString()).isEqualTo("00000000-0000-0000-0000-000000000001");
                return image;
            });
            renderer.writeImages(output);
        }
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(output.toByteArray()))) {
            assertThat(zip.getNextEntry().getName()).isEqualTo("page-0001.png");
            BufferedImage first = ImageIO.read(zip);
            assertThat(first.getRGB(59, 59)).isEqualTo(Color.RED.getRGB());
            assertThat(first.getRGB(10, 10)).isEqualTo(Color.WHITE.getRGB());
            assertThat(zip.getNextEntry().getName()).isEqualTo("page-0002.png");
            BufferedImage second = ImageIO.read(zip);
            assertThat(second.getWidth()).isGreaterThan(first.getWidth());
            assertThat(second.getRGB(354, 118)).isEqualTo(Color.BLUE.getRGB());
            assertThat(zip.getNextEntry()).isNull();
        }
    }

    /** 긴 답변을 다음 페이지로 넘기고 자유배치 텍스트는 잘림을 거부한다. */
    @Test
    public void paginatesQuestionsAndRejectsClippedText() throws Exception {
        try (PDDocument pdf = new PDDocument()) {
            DocumentPageRenderer renderer = new DocumentPageRenderer(pdf);
            renderer.drawQuestions(JsonMapper.shared().readTree("[{\"question\":\"질문\",\"answer\":\""
                    + "답변\\n".repeat(60) + "\"}]"));
            assertThat(pdf.getNumberOfPages()).isEqualTo(2);
            JsonNode pages = JsonMapper.shared().readTree("""
                    [{"blocks":[{"type":"TEXT","width":10,"height":1,"text":"내용"}]}]
                    """);
            assertThatThrownBy(() -> renderer.drawPages(pages, id -> null))
                    .isInstanceOf(ApiException.class).hasMessage("DOCUMENT_EXPORT_OVERFLOW");
        }
    }
}

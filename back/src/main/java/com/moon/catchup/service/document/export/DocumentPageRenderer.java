package com.moon.catchup.service.document.export;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.rendering.PDFRenderer;
import tools.jackson.databind.JsonNode;

/**
 * 요청별 PDF에 편집기 순서대로 그린 후 같은 페이지를 150dpi PNG로 변환한다.
 * <p>좌표는 여백 안쪽 왼쪽 위 기준 mm, 글자 크기는 pt다. 한글 폭은 내장 글꼴로 측정한다.
 */
public final class DocumentPageRenderer {
    private static final float MM = 72f / 25.4f;
    private final PDDocument document;
    private final PDType0Font notoSans;
    private PDType0Font myeongjo;
    private PDType0Font gothicCoding;

    /**
     * @param document 호출자가 닫을 빈 PDF
     * @throws IOException 내장 글꼴을 읽지 못한 경우
     */
    public DocumentPageRenderer(PDDocument document) throws IOException {
        this.document = document;
        this.notoSans = this.loadFont("/fonts/noto-sans-kr/NotoSansKR-Regular.ttf");
    }

    private PDType0Font loadFont(String resource) throws IOException {
        try (InputStream stream = getClass().getResourceAsStream(resource)) {
            if (stream == null) throw new IOException("Missing bundled font " + resource);
            return PDType0Font.load(this.document, stream);
        }
    }

    /** 편집기의 보통 굵기(400) 정적 글꼴을 문서별로 한 번만 읽는다. */
    private PDType0Font getFont(JsonNode block) throws IOException {
        return switch (block.path("fontFamily").asString("")) {
            case "serif" -> {
                if (this.myeongjo == null) {
                    this.myeongjo = this.loadFont("/fonts/nanum-myeongjo/NanumMyeongjo-Regular.ttf");
                }
                yield this.myeongjo;
            }
            case "monospace" -> {
                if (this.gothicCoding == null) {
                    this.gothicCoding = this.loadFont("/fonts/nanum-gothic-coding/NanumGothicCoding-Regular.ttf");
                }
                yield this.gothicCoding;
            }
            default -> this.notoSans;
        };
    }

    private PDType0Font getGlyphFont(PDType0Font preferred, String glyph) throws IOException {
        if (preferred == this.notoSans) return preferred;
        try {
            preferred.encode(glyph);
            return preferred;
        } catch (IllegalArgumentException unsupported) {
            return this.notoSans;
        }
    }

    /**
     * 저장된 페이지와 블록 배열 순서를 유지한다.
     * @param pages 자유배치 페이지
     * @param images 이 문서의 이미지만 반환하는 조회 함수
     * @throws IOException PDF 기록 실패
     */
    public void drawPages(JsonNode pages, Function<UUID, BufferedImage> images) throws IOException {
        if (!pages.isArray()) throw new ApiException(ErrorCode.INVALID_REQUEST);
        if (pages.isEmpty()) this.document.addPage(new PDPage(PDRectangle.A4));
        for (JsonNode page : pages) {
            boolean landscape = "LANDSCAPE".equals(page.path("orientation").asString(""));
            PDPage sheet = new PDPage(landscape ? new PDRectangle(297 * MM, 210 * MM) : PDRectangle.A4);
            this.document.addPage(sheet);
            JsonNode margins = page.path("margins");
            try (PDPageContentStream canvas = new PDPageContentStream(this.document, sheet)) {
                for (JsonNode block : page.path("blocks")) {
                    float x = (number(margins, "left", 15) + number(block, "x", 0)) * MM;
                    float top = sheet.getMediaBox().getHeight()
                            - (number(margins, "top", 15) + number(block, "y", 0)) * MM;
                    float width = number(block, "width", 0) * MM;
                    float height = number(block, "height", 0) * MM;
                    float size = number(block, "fontSize", 11);
                    if (width <= 0 || height <= 0 || size <= 0) throw new ApiException(ErrorCode.INVALID_REQUEST);
                    Color color = Color.decode(block.path("color").asString("#252935"));
                    canvas.saveGraphicsState();
                    canvas.setNonStrokingColor(color);
                    canvas.setStrokingColor(color);
                    canvas.addRect(x, top - height, width, height);
                    canvas.clip();
                    switch (block.path("type").asString("")) {
                        case "TEXT" -> this.drawText(canvas, block.path("text").asString(""),
                                x, top, width, height, size, this.getFont(block));
                        case "TABLE" -> this.drawTable(canvas, block.path("cells"),
                                x, top, width, height, size, this.getFont(block));
                        case "IMAGE" -> {
                            if (block.hasNonNull("assetId")) {
                                BufferedImage image = images.apply(UUID.fromString(block.get("assetId").asString()));
                                float scaleX = width / image.getWidth();
                                float scaleY = height / image.getHeight();
                                String fit = block.path("fit").asString("contain");
                                float scale = "cover".equals(fit) ? Math.max(scaleX, scaleY) : Math.min(scaleX, scaleY);
                                float w = "fill".equals(fit) ? width : image.getWidth() * scale;
                                float h = "fill".equals(fit) ? height : image.getHeight() * scale;
                                canvas.drawImage(LosslessFactory.createFromImage(this.document, image),
                                        x + (width - w) / 2, top - (height + h) / 2, w, h);
                            }
                        }
                        case "LINE", "SHAPE" -> {
                            if (block.path("round").asBoolean(false)) {
                                drawEllipse(canvas, x, top, width, height);
                            } else {
                                canvas.addRect(x, top - height, width, height);
                            }
                            canvas.fill();
                        }
                        default -> throw new ApiException(ErrorCode.INVALID_REQUEST);
                    }
                    canvas.restoreGraphicsState();
                }
            }
        }
    }

    private static float number(JsonNode node, String key, float fallback) {
        float value = (float) node.path(key).asDouble(fallback);
        if (!Float.isFinite(value)) throw new ApiException(ErrorCode.INVALID_REQUEST);
        return value;
    }

    private static void drawEllipse(PDPageContentStream canvas, float x, float top, float w, float h) throws IOException {
        float cx = x + w / 2;
        float cy = top - h / 2;
        float dx = w * 0.27614237f;
        float dy = h * 0.27614237f;
        canvas.moveTo(cx, top);
        canvas.curveTo(cx + dx, top, x + w, cy + dy, x + w, cy);
        canvas.curveTo(x + w, cy - dy, cx + dx, top - h, cx, top - h);
        canvas.curveTo(cx - dx, top - h, x, cy - dy, x, cy);
        canvas.curveTo(x, cy + dy, cx - dx, top, cx, top);
    }

    private void drawTable(PDPageContentStream canvas, JsonNode rows, float x, float top, float width,
                           float height, float size, PDType0Font font) throws IOException {
        float h = height / Math.max(1, rows.size());
        for (JsonNode row : rows) {
            float w = width / Math.max(1, row.size());
            float left = x;
            for (JsonNode cell : row) {
                canvas.addRect(left, top - h, w, h);
                canvas.stroke();
                this.drawText(canvas, cell.asString(""), left + 1.5f, top - 1.5f, w - 3, h - 3, size, font);
                left += w;
            }
            top -= h;
        }
    }

    private List<String> wrap(String text, float width, float size, PDType0Font font) throws IOException {
        List<String> lineList = new ArrayList<>();
        for (String paragraph : text.replace("\t", "    ").split("\\R", -1)) {
            StringBuilder line = new StringBuilder();
            float used = 0;
            for (int index = 0; index < paragraph.length();) {
                int code = paragraph.codePointAt(index);
                index += Character.charCount(code);
                String glyph = Character.toString(code);
                float advance;
                try {
                    advance = this.getGlyphFont(font, glyph).getStringWidth(glyph) * size / 1000;
                } catch (IllegalArgumentException unsupported) {
                    glyph = "□";
                    advance = this.notoSans.getStringWidth(glyph) * size / 1000;
                }
                if (used + advance > width && !line.isEmpty()) {
                    lineList.add(line.toString());
                    line.setLength(0);
                    used = 0;
                }
                line.append(glyph);
                used += advance;
            }
            lineList.add(line.toString());
        }
        return lineList;
    }

    private void drawText(PDPageContentStream canvas, String text, float x, float top, float width,
                          float height, float size, PDType0Font font) throws IOException {
        List<String> lineList = this.wrap(text, width, size, font);
        if (lineList.size() * size * 1.5f > height + 0.01f && !text.isEmpty()) {
            throw new ApiException(ErrorCode.DOCUMENT_EXPORT_OVERFLOW);
        }
        for (String line : lineList) {
            this.drawLine(canvas, line, x, top, size, font);
            top -= size * 1.5f;
        }
    }

    private void drawLine(PDPageContentStream canvas, String line, float x, float top, float size,
                          PDType0Font font) throws IOException {
        canvas.beginText();
        // 1.5em 줄 상자 안의 기준선은 글꼴별 위·아래 길이에 맞춘다.
        canvas.newLineAtOffset(x, top - size * (font == this.notoSans ? 1.13f : 1.05f));
        PDType0Font active = font;
        int start = 0;
        for (int index = 0; index < line.length();) {
            int code = line.codePointAt(index);
            PDType0Font next = this.getGlyphFont(font, Character.toString(code));
            if (next != active) {
                if (start < index) {
                    canvas.setFont(active, size);
                    canvas.showText(line.substring(start, index));
                }
                start = index;
                active = next;
            }
            index += Character.charCount(code);
        }
        canvas.setFont(active, size);
        canvas.showText(line.substring(start));
        canvas.endText();
    }

    /**
     * 질문과 답변을 배열 순서로 배치하고 긴 답변은 다음 장에서 계속한다.
     * @param questions 저장된 문항 배열
     * @throws IOException PDF 기록 실패
     */
    public void drawQuestions(JsonNode questions) throws IOException {
        if (!questions.isArray()) throw new ApiException(ErrorCode.INVALID_REQUEST);
        List<String> lineList = new ArrayList<>();
        for (JsonNode item : questions) {
            lineList.addAll(this.wrap(item.path("question").asString(""), 180 * MM, 11, this.notoSans));
            lineList.addAll(this.wrap(item.path("answer").asString(""), 180 * MM, 11, this.notoSans));
            lineList.add("");
        }
        int perPage = (int) (267 * MM / 16.5f);
        while (!lineList.isEmpty() && lineList.getLast().isEmpty()) lineList.removeLast();
        for (int start = 0; start < Math.max(1, lineList.size()); start += perPage) {
            PDPage page = new PDPage(PDRectangle.A4);
            this.document.addPage(page);
            try (PDPageContentStream canvas = new PDPageContentStream(this.document, page)) {
                for (int index = start; index < Math.min(start + perPage, lineList.size()); index++) {
                    this.drawLine(canvas, lineList.get(index), 15 * MM, 282 * MM - (index - start) * 16.5f, 11, this.notoSans);
                }
            }
        }
    }

    /**
     * 한 장은 PNG, 여러 장은 번호순 ZIP으로 기록한다.
     * <p>글꼴 서브셋이 확정된 PDF를 다시 열어 내려받은 PDF와 동일한 글리프를 그린다.
     * 호출 후 원본 문서는 다시 저장하지 않는다.
     * @param output 결과 스트림. ZIP이면 함께 닫힌다.
     * @throws IOException 이미지 변환 또는 기록 실패
     */
    public void writeImages(OutputStream output) throws IOException {
        Path snapshot = Files.createTempFile("catchup-render-", ".pdf");
        try {
            this.document.save(snapshot.toFile());
            try (PDDocument saved = Loader.loadPDF(snapshot.toFile())) {
                writePages(output, saved);
            }
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }

    private static void writePages(OutputStream output, PDDocument saved) throws IOException {
        PDFRenderer renderer = new PDFRenderer(saved);
        if (saved.getNumberOfPages() == 1) {
            ImageIO.write(renderer.renderImageWithDPI(0, 150), "png", output);
            return;
        }
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            for (int index = 0; index < saved.getNumberOfPages(); index++) {
                zip.putNextEntry(new ZipEntry(String.format(Locale.ROOT, "page-%04d.png", index + 1)));
                ImageIO.write(renderer.renderImageWithDPI(index, 150), "png", zip);
                zip.closeEntry();
            }
        }
    }
}

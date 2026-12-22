package com.moon.catchup.service.guid;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.guid.PortfolioReferenceEntity;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.PDFRenderer;

/**
 * 원본을 확인하고 문서 공통 디자인 분석에만 사용할 축소본을 생성한다.
 *
 * <p>최대 50장을 전송할 때도 Base64 인코딩 후 이미지 합계가 10MiB를 넘지 않도록
 * 한 장당 JPEG 150KiB까지 줄인다. 투명 영역은 흰 배경으로 합성하고 메타데이터는 복사하지 않는다.
 */
public final class PortfolioReferenceImages {
    private static final int MAX_SIDE = 768;
    private static final int MAX_JPEG_BYTES = 150 * 1024;
    private static final long MAX_IMAGE_PIXELS = 40_000_000L;

    /** 정적 파일 검증과 변환만 제공한다. */
    private PortfolioReferenceImages() {
    }

    /**
     * 파일명과 원본을 검증하고 전체 페이지를 렌더링할 수 있는 경우에만 저장할 첨부를 만든다.
     * @param documentId 가이드 식별자
     * @param fileName 경로 없는 원본 파일명
     * @param bytes 원본 바이트
     * @return 등록 가능한 원본과 분석 이미지
     * @throws ApiException 지원하지 않는 확장자, 손상된 파일 또는 한도 초과인 경우
     */
    public static PortfolioReferenceEntity prepare(long documentId, String fileName, byte[] bytes) {
        if (fileName == null || fileName.isBlank() || fileName.length() > 255 || fileName.contains("/")
                || fileName.contains("\\") || fileName.codePoints().anyMatch(Character::isISOControl)
                || fileName.lastIndexOf('.') <= 0) {
            throw invalid("파일 이름과 확장자를 확인해 주세요.");
        }
        if (bytes.length == 0 || bytes.length > 20 * 1024 * 1024) {
            throw invalid("파일은 비어 있지 않은 20MB 이하 파일만 첨부할 수 있습니다.");
        }
        String format = switch (fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT)) {
            case "jpg", "jpeg" -> "jpeg";
            case "png" -> "png";
            case "webp" -> "webp";
            case "pdf" -> "pdf";
            default -> throw invalid("PDF, JPG, JPEG, PNG, WebP 파일만 첨부할 수 있습니다.");
        };
        String contentType = "pdf".equals(format) ? "application/pdf" : "image/" + format;
        return new PortfolioReferenceEntity(documentId, fileName, contentType, bytes, convert(contentType, bytes));
    }

    /**
     * 원본 저장 방식에 관계없이 검증된 형식에 맞는 분석용 JPEG 목록을 만든다.
     * @param contentType 등록 시 확인한 PDF 또는 이미지 유형
     * @param bytes 원본 파일
     * @return 문서 순서대로 축소한 데이터 URL
     * @throws ApiException 파일을 읽을 수 없거나 페이지·해상도 제한을 초과한 경우
     */
    public static List<String> convert(String contentType, byte[] bytes) {
        try {
            if ("application/pdf".equals(contentType)) return renderPdf(bytes);
            return List.of(readImage(bytes, contentType.substring("image/".length())));
        } catch (ApiException exception) {
            throw exception;
        } catch (IOException | RuntimeException failure) {
            throw invalid("파일 형식이나 손상 여부를 확인해 주세요. 암호화된 PDF는 지원하지 않습니다.");
        }
    }

    /**
     * PDF 페이지 전체를 순서대로 축소한다. 암호가 없더라도 암호화된 문서는 거절한다.
     * @param bytes PDF 원본
     * @return 페이지 순서의 분석 이미지
     * @throws IOException 문서를 읽거나 렌더링할 수 없을 때
     */
    private static List<String> renderPdf(byte[] bytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted() || document.getNumberOfPages() < 1 || document.getNumberOfPages() > 10) {
                throw invalid("암호화되지 않은 1~10페이지 PDF만 첨부할 수 있습니다.");
            }
            PDFRenderer renderer = new PDFRenderer(document);
            renderer.setSubsamplingAllowed(true);
            List<String> imageList = new ArrayList<>();
            for (PDPage page : document.getPages()) {
                if (imageList.size() >= 10) {
                    throw invalid("PDF는 최대 10페이지까지 첨부할 수 있습니다.");
                }
                PDRectangle box = page.getCropBox();
                float side = Math.max(box.getWidth(), box.getHeight());
                if (!Float.isFinite(side) || box.getWidth() <= 0 || box.getHeight() <= 0 || side < 1) {
                    throw invalid("PDF 페이지 크기를 확인해 주세요.");
                }
                imageList.add(encode(renderer.renderImage(imageList.size(), MAX_SIDE / side)));
            }
            return imageList;
        }
    }

    /**
     * 실제 디코더와 확장자의 일치 여부 및 해상도를 픽셀 디코딩 전에 확인한다.
     * @param bytes 이미지 원본
     * @param format 확장자에 대응하는 형식
     * @return 첫 프레임의 축소 이미지
     * @throws IOException 이미지를 읽을 수 없을 때
     */
    private static String readImage(byte[] bytes, String format) throws IOException {
        try (MemoryCacheImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw invalid("이미지 파일을 읽을 수 없습니다.");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (!format.equalsIgnoreCase(reader.getFormatName()) || width <= 0 || height <= 0
                        || (long) width * height > MAX_IMAGE_PIXELS) {
                    throw invalid("확장자와 실제 이미지 형식을 맞추고 4천만 화소 이하로 첨부해 주세요.");
                }
                int sample = Math.max(1, Math.max(width, height) / MAX_SIDE);
                ImageReadParam param = reader.getDefaultReadParam();
                param.setSourceSubsampling(sample, sample, 0, 0);
                return encode(reader.read(0, param));
            } finally {
                reader.dispose();
            }
        }
    }

    /**
     * 종횡비를 유지하며 JPEG 크기 제한에 맞게 긴 변을 단계적으로 줄인다.
     * @param source 디코딩한 페이지 또는 이미지
     * @return JPEG 데이터 URL
     * @throws IOException JPEG 인코딩 실패 시
     */
    private static String encode(BufferedImage source) throws IOException {
        int side = Math.min(MAX_SIDE, Math.max(source.getWidth(), source.getHeight()));
        while (side > 0) {
            double scale = (double) side / Math.max(source.getWidth(), source.getHeight());
            int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
            int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
            BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = result.createGraphics();
            try {
                graphics.setColor(Color.WHITE);
                graphics.fillRect(0, 0, width, height);
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                graphics.drawImage(source, 0, 0, width, height, null);
            } finally {
                graphics.dispose();
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ImageIO.write(result, "jpeg", output);
            if (output.size() <= MAX_JPEG_BYTES) {
                return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(output.toByteArray());
            }
            side = side * 3 / 4;
        }
        throw invalid("이미지를 분석 가능한 크기로 변환하지 못했습니다.");
    }

    /**
     * 업로드 파일 입력에 해당하는 검증 오류를 만든다.
     * @param message 사용자 안내
     * @return 첨부 검증 오류
     */
    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("file", message));
    }
}

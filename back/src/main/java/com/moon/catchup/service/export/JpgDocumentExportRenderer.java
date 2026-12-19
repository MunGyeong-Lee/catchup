package com.moon.catchup.service.export;

import java.awt.image.BufferedImage;
import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Component;

/**
 * PDF와 같은 배치로 실제 출력 페이지마다 JPEG 한 장을 기록한다.
 *
 * <p>150 또는 300 DPI의 RGB 이미지에 ImageIO 압축 품질 0.90을 적용한다. 여러 장은 페이지 순서대로
 * ZIP에 기록하고, 한 번에 한 페이지의 래스터 이미지를 처리한다.
 */
@Component
@RequiredArgsConstructor
public class JpgDocumentExportRenderer implements DocumentExportRenderer {
    private static final float JPEG_QUALITY = 0.90f;
    private static final String JPEG_METADATA_FORMAT = "javax_imageio_jpeg_image_1.0";

    private final PdfDocumentExportRenderer pdfDocumentExportRenderer;

    /**
     * 지정된 임시 파일 하나에 JPG 결과를 기록한다.
     *
     * @param input 서비스에서 검증한 문서
     * @param format JPG 출력 형식
     * @param outputFileList 요청에서 할당한 임시 파일 목록
     * @throws IOException PDF 변환, JPEG 인코딩 또는 ZIP 기록에 실패한 경우
     * @throws IllegalArgumentException 출력 형식이 JPG가 아닌 경우
     */
    @Override
    public void render(DocumentExportInputVo input, DocumentExportFormat format, List<Path> outputFileList)
            throws IOException {
        this.renderFile(input, format, outputFileList.getFirst());
    }

    /**
     * PDF를 거쳐 실제 한 페이지는 JPEG, 두 페이지 이상은 ZIP으로 기록한다.
     *
     * <p>ZIP 항목명은 1부터 시작하는 페이지 번호를 최소 네 자리로 맞춘
     * {@code page-0001.jpg} 형식이다. 번호의 자릿수가 네 자리를 넘으면 전체 항목의 자릿수를 맞춘다.
     * 성공과 실패 모두에서 중간 PDF를 삭제하고 열린 스트림을 닫는다.
     *
     * @param input 서비스에서 검증한 문서
     * @param format JPG 출력 형식
     * @param outputFile 요청에서 할당한 임시 파일
     * @return 실제 출력 페이지 수에 따른 파일 포장 방식
     * @throws IOException PDF 변환, JPEG 인코딩 또는 ZIP 기록에 실패한 경우
     * @throws IllegalArgumentException 출력 형식이 JPG가 아닌 경우
     */
    @Override
    public Packaging renderFile(DocumentExportInputVo input, DocumentExportFormat format, Path outputFile)
            throws IOException {
        if (format != DocumentExportFormat.JPG) {
            throw new IllegalArgumentException("JPG renderer requires JPG format");
        }
        Path pdfFile = Files.createTempFile("document-export-", DocumentExportFormat.PDF.getExtension());
        try (Closeable deletePdf = () -> Files.deleteIfExists(pdfFile)) {
            this.pdfDocumentExportRenderer.render(input, DocumentExportFormat.PDF, List.of(pdfFile));
            try (PDDocument document = Loader.loadPDF(pdfFile.toFile())) {
                int pageCount = document.getNumberOfPages();
                if (pageCount == 0) {
                    throw new IOException("PDF layout produced no pages");
                }
                PDFRenderer pdfRenderer = new PDFRenderer(document);
                if (pageCount == 1) {
                    try (OutputStream output = Files.newOutputStream(outputFile)) {
                        this.writeJpeg(pdfRenderer, 0, input.getDpi(), output);
                    }
                    return Packaging.SINGLE_FILE;
                }
                this.writeZip(pdfRenderer, pageCount, input.getDpi(), outputFile);
                return Packaging.ZIP;
            }
        }
    }

    /**
     * 페이지 순서대로 JPEG를 ZIP에 기록하고 압축 스트림을 닫는다.
     *
     * @param pdfRenderer 중간 PDF의 페이지 렌더러
     * @param pageCount ZIP에 기록할 페이지 수
     * @param dpi 이미지 해상도
     * @param outputFile ZIP을 기록할 임시 파일
     * @throws IOException JPEG 생성이나 ZIP 기록에 실패한 경우
     */
    private void writeZip(PDFRenderer pdfRenderer, int pageCount, int dpi, Path outputFile) throws IOException {
        String entryNameFormat = "page-%0" + Math.max(4, Integer.toString(pageCount).length()) + "d.jpg";
        try (OutputStream output = Files.newOutputStream(outputFile);
                ZipOutputStream zipOutput = new ZipOutputStream(output)) {
            for (int pageIndex = 0; pageIndex < pageCount; pageIndex++) {
                String entryName = String.format(Locale.ROOT, entryNameFormat, pageIndex + 1);
                zipOutput.putNextEntry(new ZipEntry(entryName));
                this.writeJpeg(pdfRenderer, pageIndex, dpi, zipOutput);
                zipOutput.closeEntry();
            }
        }
    }

    /**
     * 지정한 PDF 페이지를 JPEG로 기록하고 이미지 및 인코더 자원을 정리한다.
     *
     * @param pdfRenderer 중간 PDF의 페이지 렌더러
     * @param pageIndex 0부터 시작하는 PDF 페이지 인덱스
     * @param dpi 이미지 픽셀 수와 밀도 메타데이터에 함께 적용할 해상도
     * @param output 호출자가 닫는 파일 또는 ZIP 항목 스트림
     * @throws IOException JPEG 인코더가 없거나 페이지 생성 및 기록에 실패한 경우
     */
    private void writeJpeg(PDFRenderer pdfRenderer, int pageIndex, int dpi, OutputStream output) throws IOException {
        Iterator<ImageWriter> writerIterator = ImageIO.getImageWritersByFormatName("JPEG");
        if (!writerIterator.hasNext()) {
            throw new IOException("JPEG writer is unavailable");
        }
        ImageWriter writer = writerIterator.next();
        try {
            BufferedImage image = pdfRenderer.renderImageWithDPI(pageIndex, dpi, ImageType.RGB);
            try (MemoryCacheImageOutputStream imageOutput = new MemoryCacheImageOutputStream(output)) {
                writer.setOutput(imageOutput);
                ImageWriteParam writeParam = writer.getDefaultWriteParam();
                writeParam.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                writeParam.setCompressionQuality(JPEG_QUALITY);
                IIOMetadata metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image),
                        writeParam);
                IIOMetadataNode metadataTree = (IIOMetadataNode) metadata.getAsTree(JPEG_METADATA_FORMAT);
                IIOMetadataNode density = (IIOMetadataNode) metadataTree.getElementsByTagName("app0JFIF").item(0);
                density.setAttribute("resUnits", "1");
                density.setAttribute("Xdensity", Integer.toString(dpi));
                density.setAttribute("Ydensity", Integer.toString(dpi));
                metadata.setFromTree(JPEG_METADATA_FORMAT, metadataTree);
                writer.write(null, new IIOImage(image, null, metadata), writeParam);
            } finally {
                image.flush();
            }
        } finally {
            writer.dispose();
        }
    }
}

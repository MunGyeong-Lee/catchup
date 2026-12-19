package com.moon.catchup.service.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageInputStream;

import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TableVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** DB 없이 문서 변환의 입력, 출력 순서와 임시 파일 수명을 검증한다. */
public class DocumentExportModelTest {
    private static final Path FIXTURE_DIRECTORY =
            Path.of("../specs/issues/contracts/fixtures/document-export");

    @Test
    public void parsesSupportedFormatsAndPreservesIndividualFileMetadata() {
        assertThat(DocumentExportFormat.parse("PDF")).isEqualTo(DocumentExportFormat.PDF);
        assertThat(DocumentExportFormat.PDF.getContentType()).isEqualTo("application/pdf");
        assertThat(DocumentExportFormat.PDF.getExtension()).isEqualTo(".pdf");
        assertThat(DocumentExportFormat.parse("DOCX")).isEqualTo(DocumentExportFormat.DOCX);
        assertThat(DocumentExportFormat.DOCX.getContentType())
                .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(DocumentExportFormat.DOCX.getExtension()).isEqualTo(".docx");
        assertThat(DocumentExportFormat.parse("JPG")).isEqualTo(DocumentExportFormat.JPG);
        assertThat(DocumentExportFormat.JPG.getContentType()).isEqualTo("image/jpeg");
        assertThat(DocumentExportFormat.JPG.getExtension()).isEqualTo(".jpg");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "PDF ", "pdf", "PNG", "JPEG"})
    public void rejectsMissingOrUnsupportedFormat(String format) {
        assertThatThrownBy(() -> DocumentExportFormat.parse(format)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void keepsKoreanFixturePagesTextTableAndImageInReadingOrder() throws IOException {
        DocumentExportInputVo input = this.readFixture();
        assertThat(input.getTitle()).isEqualTo("문서 출력 검증 표본");
        assertThat(input.getPages()).hasSize(2);
        List<ElementVo> firstPageElements = input.getPages().getFirst().getElements();
        assertThat(firstPageElements).hasSize(4);
        assertThat(((TextVo) firstPageElements.get(0)).getText()).isEqualTo("첫째 페이지 작업 요약");
        assertThat(((TextVo) firstPageElements.get(1)).getText())
                .isEqualTo("한글 본문과 줄바꿈을 확인합니다.\n저장한 문장을 순서대로 읽습니다.");
        TableVo table = (TableVo) firstPageElements.get(2);
        assertThat(table.getHeader()).containsExactly("검증 항목", "기대 결과");
        assertThat(table.getRows()).containsExactly(
                List.of("한글 본문", "문장이 빠짐없이 표시됩니다."),
                List.of("표 셀", "긴 한글 문장이 셀의 너비를 넘으면 줄을 바꾸며 마지막 글자까지 표시됩니다."));
        assertThat(((TextVo) firstPageElements.get(3)).getText()).isEqualTo("첫째 페이지 끝");

        List<ElementVo> secondPageElements = input.getPages().get(1).getElements();
        assertThat(secondPageElements).hasSize(4);
        assertThat(((TextVo) secondPageElements.get(0)).getText()).isEqualTo("둘째 페이지 작업 이미지");
        ImageVo image = (ImageVo) secondPageElements.get(1);
        assertThat(image.getBytes()).isEqualTo(Files.readAllBytes(FIXTURE_DIRECTORY.resolve("workflow.png")));
        assertThat(image.getAlt()).isEqualTo("파란 사각형에서 초록 사각형을 향하는 화살표");
        assertThat(image.getWidth()).isEqualTo(240);
        assertThat(image.getHeight()).isEqualTo(120);
        assertThat(((TextVo) secondPageElements.get(2)).getText()).isEqualTo("그림 1 작업 진행 방향");
        assertThat(((TextVo) secondPageElements.get(3)).getText()).isEqualTo("둘째 페이지 끝");
    }

    @Test
    public void snapshotsListsCellsAndImageBytesWithoutChangingLayout() {
        GridTemplateBlockPlacementVo placement = GridTemplateBlockPlacementVo.of(2, 3, 4, 5);
        byte[] imageBytes = {1, 2};
        List<String> cellList = new ArrayList<>(List.of("본문"));
        List<List<String>> rowList = new ArrayList<>(List.of(cellList));
        ImageVo image = ImageVo.of(imageBytes, null, 1, 2, placement);
        TableVo table = TableVo.of(List.of("제목"), rowList, null);
        List<ElementVo> elementList = new ArrayList<>(List.of(image, table));
        PageVo page = PageVo.of(TemplatePageOrientation.LANDSCAPE, elementList);
        List<PageVo> pageList = new ArrayList<>(List.of(page));
        DocumentExportInputVo input = DocumentExportInputVo.of("표본", pageList);

        imageBytes[0] = 9;
        image.getBytes()[1] = 9;
        cellList.clear();
        rowList.clear();
        elementList.clear();
        pageList.clear();

        assertThat(input.getPages()).containsExactly(page);
        assertThat(page.getElements()).containsExactly(image, table);
        assertThat(page.getOrientation()).isEqualTo(TemplatePageOrientation.LANDSCAPE);
        assertThat(image.getPlacement()).isSameAs(placement);
        assertThat(image.getBytes()).containsExactly(1, 2);
        assertThat(table.getRows()).containsExactly(List.of("본문"));
    }

    @Test
    public void storesValuesWhoseValidityIsCheckedByTheCallingService() {
        DocumentExportInputVo input = DocumentExportInputVo.of(null, List.of());
        TextVo text = TextVo.of(null, null);
        ImageVo image = ImageVo.of(new byte[0], null, -1, 0, null);

        assertThat(input.getTitle()).isNull();
        assertThat(input.getPages()).isEmpty();
        assertThat(text.getText()).isNull();
        assertThat(image.getBytes()).isEmpty();
        assertThat(image.getWidth()).isEqualTo(-1);
        assertThat(image.getHeight()).isZero();
    }

    @ParameterizedTest
    @EnumSource(DocumentExportFormat.class)
    public void transfersFilesInInputOrderAndRemovesThemOnClose(DocumentExportFormat format) throws IOException {
        DocumentExportInputVo input = this.readFixture();
        List<Path> generatedFileList = new ArrayList<>();
        DocumentExportResult result = DocumentExportResult.render(input, format, (document, outputFormat, files) -> {
            assertThat(outputFormat).isEqualTo(format);
            generatedFileList.addAll(files);
            Files.writeString(files.getFirst(), this.getFirstText(document.getPages().getFirst())
                    + "\n" + this.getFirstText(document.getPages().getLast()));
        });
        try (result) {
            assertThat(result.getFormat()).isEqualTo(format);
            assertThat(result.getFileCount()).isEqualTo(1);
            assertThat(result.getContentType()).isEqualTo(format.getContentType());
            assertThat(result.getExtension()).isEqualTo(format.getExtension());
            assertThat(this.readOutput(result, 0)).isEqualTo("첫째 페이지 작업 요약\n둘째 페이지 작업 이미지");
            assertThat(generatedFileList).allMatch(Files::isRegularFile);
        }
        result.close();
        assertThat(generatedFileList).noneMatch(Files::exists);
        assertThatThrownBy(() -> this.readOutput(result, 0)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    public void removesTemporaryFileWhenRenderingFailsAfterPartialWrite() throws IOException {
        DocumentExportInputVo input = this.readFixture();
        List<Path> generatedFileList = new ArrayList<>();
        IOException renderFailure = new IOException("Rendering failed");
        assertThatThrownBy(() -> DocumentExportResult.render(input, DocumentExportFormat.JPG, (document, format, files) -> {
            generatedFileList.addAll(files);
            Files.writeString(files.getFirst(), "첫째 페이지");
            throw renderFailure;
        })).isSameAs(renderFailure);
        assertThat(generatedFileList).hasSize(1).noneMatch(Files::exists);
    }

    @Test
    public void rejectsUnwrittenOutputAndRemovesAllocatedFiles() throws IOException {
        DocumentExportInputVo input = this.readFixture();
        List<Path> generatedFileList = new ArrayList<>();
        assertThatThrownBy(() -> DocumentExportResult.render(input, DocumentExportFormat.JPG, (document, format, files) -> {
            generatedFileList.addAll(files);
        })).isInstanceOf(IOException.class);
        assertThat(generatedFileList).hasSize(1).noneMatch(Files::exists);
    }

    @Test
    public void removesTemporaryFileWhenTransferFails() {
        DocumentExportInputVo input = DocumentExportInputVo.of("표본", List.of(PageVo.of(null, List.of())));
        List<Path> generatedFileList = new ArrayList<>();
        IOException transferFailure = new IOException("Client disconnected");
        OutputStream disconnectedOutput = new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                throw transferFailure;
            }
        };
        assertThatThrownBy(() -> {
            try (DocumentExportResult result = DocumentExportResult.render(input, DocumentExportFormat.JPG,
                    (document, format, files) -> {
                        generatedFileList.addAll(files);
                        Files.writeString(files.getFirst(), "한 페이지");
                    })) {
                result.writeFileTo(0, disconnectedOutput);
            }
        }).isSameAs(transferFailure);
        assertThat(generatedFileList).hasSize(1).noneMatch(Files::exists);
    }

    @Test
    public void reopensSinglePageJpegWithExpectedResolution(@TempDir Path directory) throws IOException {
        DocumentExportInputVo fixture = this.readFixture();
        DocumentExportInputVo input = DocumentExportInputVo.of(fixture.getTitle(),
                List.of(fixture.getPages().getFirst()));
        List<Path> intermediateFileList = new ArrayList<>();
        JpgDocumentExportRenderer renderer = new JpgDocumentExportRenderer(this.trackPdfFiles(intermediateFileList));
        Path jpegFile = directory.resolve("single.jpg");
        try (DocumentExportResult result = DocumentExportResult.render(input, DocumentExportFormat.JPG, renderer);
                OutputStream output = Files.newOutputStream(jpegFile)) {
            assertThat(result.getFileCount()).isEqualTo(1);
            assertThat(result.getContentType()).isEqualTo("image/jpeg");
            assertThat(result.getExtension()).isEqualTo(".jpg");
            result.writeFileTo(0, output);
            assertThat(intermediateFileList).hasSize(1).noneMatch(Files::exists);
        }
        this.assertJpeg(Files.readAllBytes(jpegFile), 1240, 1753);
    }

    /**
     * 300 DPI 요청이 빈 페이지에서도 실제 픽셀 수와 JPEG 메타데이터 양쪽에 반영되는지 확인한다.
     * @param directory 결과를 열어 볼 임시 디렉터리
     * @throws IOException JPG를 기록하거나 읽을 수 없는 경우
     */
    @Test
    public void rendersHighResolutionBlankPage(@TempDir Path directory) throws IOException {
        DocumentExportInputVo input = DocumentExportInputVo.of("고해상도",
                List.of(PageVo.of(TemplatePageOrientation.LANDSCAPE, List.of())), 300);
        Path jpegFile = directory.resolve("high-resolution.jpg");
        JpgDocumentExportRenderer renderer = new JpgDocumentExportRenderer(new PdfDocumentExportRenderer());
        renderer.render(input, DocumentExportFormat.JPG, List.of(jpegFile));
        this.assertJpeg(Files.readAllBytes(jpegFile), 3507, 2480, 300);
    }

    @Test
    public void reopensZipWithPortraitThenLandscapeJpeg(@TempDir Path directory) throws IOException {
        DocumentExportInputVo fixture = this.readFixture();
        DocumentExportInputVo input = DocumentExportInputVo.of(fixture.getTitle(),
                List.of(fixture.getPages().getFirst(),
                        PageVo.of(TemplatePageOrientation.LANDSCAPE, fixture.getPages().getLast().getElements())));
        Path zipPath = this.writeJpegZip(input, directory);
        try (ZipFile zipFile = new ZipFile(zipPath.toFile())) {
            assertThat(zipFile.stream().map(ZipEntry::getName).toList()).containsExactly("page-0001.jpg", "page-0002.jpg");
            BufferedImage firstPage = this.assertJpeg(this.readZipEntry(zipFile, "page-0001.jpg"), 1240, 1753);
            BufferedImage lastPage = this.assertJpeg(this.readZipEntry(zipFile, "page-0002.jpg"), 1753, 1240);
            assertThat(this.countBluePixels(firstPage)).isZero();
            assertThat(this.countBluePixels(lastPage)).isGreaterThan(100);
        }
    }

    @Test
    public void keepsOverflowContentFromOneInputPageInZip(@TempDir Path directory) throws IOException {
        DocumentExportInputVo fixture = this.readFixture();
        ImageVo finalImage = (ImageVo) fixture.getPages().getLast().getElements().get(1);
        DocumentExportInputVo input = DocumentExportInputVo.of("장문", List.of(PageVo.of(null,
                List.of(TextVo.of("첫 페이지 본문\n".repeat(52), null), finalImage))));
        Path zipPath = this.writeJpegZip(input, directory);
        try (ZipFile zipFile = new ZipFile(zipPath.toFile())) {
            assertThat(zipFile.stream().map(ZipEntry::getName).toList()).containsExactly("page-0001.jpg", "page-0002.jpg");
            BufferedImage firstPage = this.assertJpeg(this.readZipEntry(zipFile, "page-0001.jpg"), 1240, 1753);
            BufferedImage lastPage = this.assertJpeg(this.readZipEntry(zipFile, "page-0002.jpg"), 1240, 1753);
            assertThat(this.countBluePixels(firstPage)).isZero();
            assertThat(this.countBluePixels(lastPage)).isGreaterThan(100);
        }
    }

    @Test
    public void removesIntermediateAndResultAfterPdfConversionFails() throws IOException {
        DocumentExportInputVo input = DocumentExportInputVo.of("손상된 그림",
                List.of(PageVo.of(null, List.of(ImageVo.of(new byte[] {1, 2, 3}, "그림", 1, 1, null)))));
        List<Path> intermediateFileList = new ArrayList<>();
        JpgDocumentExportRenderer renderer = spy(new JpgDocumentExportRenderer(this.trackPdfFiles(intermediateFileList)));

        assertThatThrownBy(() -> DocumentExportResult.render(input, DocumentExportFormat.JPG, renderer))
                .isInstanceOf(IOException.class);
        assertThat(intermediateFileList).hasSize(1).noneMatch(Files::exists);
        this.assertResultFileDeleted(input, renderer);
    }

    @Test
    public void removesIntermediateAndPartialZipAfterSecondJpegCompressionFails() throws IOException {
        DocumentExportInputVo input = this.readFixture();
        List<Path> intermediateFileList = new ArrayList<>();
        JpgDocumentExportRenderer renderer = spy(new JpgDocumentExportRenderer(this.trackPdfFiles(intermediateFileList)));
        Iterator<ImageWriter> firstWriter = ImageIO.getImageWritersByFormatName("JPEG");
        ImageWriter secondWriter = spy(ImageIO.getImageWritersByFormatName("JPEG").next());
        IOException compressionFailure = new IOException("JPEG compression failed");
        doThrow(compressionFailure).when(secondWriter).write(isNull(), any(), any());

        try (MockedStatic<ImageIO> imageIo = mockStatic(ImageIO.class, CALLS_REAL_METHODS)) {
            imageIo.when(() -> ImageIO.getImageWritersByFormatName("JPEG"))
                    .thenReturn(firstWriter, Collections.singleton(secondWriter).iterator());
            assertThatThrownBy(() -> DocumentExportResult.render(input, DocumentExportFormat.JPG, renderer))
                    .isSameAs(compressionFailure);
        }
        verify(secondWriter).dispose();
        assertThat(intermediateFileList).hasSize(1).noneMatch(Files::exists);
        this.assertResultFileDeleted(input, renderer);
    }

    @Test
    public void removesIntermediateAndResultWhenZipCannotOpen() throws IOException {
        DocumentExportInputVo input = this.readFixture();
        List<Path> intermediateFileList = new ArrayList<>();
        JpgDocumentExportRenderer renderer = spy(new JpgDocumentExportRenderer(this.trackPdfFiles(intermediateFileList)));
        doAnswer(invocation -> {
            Path outputFile = invocation.getArgument(2);
            Files.delete(outputFile);
            Files.createDirectory(outputFile);
            return invocation.callRealMethod();
        }).when(renderer).renderFile(eq(input), eq(DocumentExportFormat.JPG), any(Path.class));

        assertThatThrownBy(() -> DocumentExportResult.render(input, DocumentExportFormat.JPG, renderer))
                .isInstanceOf(IOException.class);
        assertThat(intermediateFileList).hasSize(1).noneMatch(Files::exists);
        this.assertResultFileDeleted(input, renderer);
    }

    private void assertResultFileDeleted(DocumentExportInputVo input, JpgDocumentExportRenderer renderer)
            throws IOException {
        ArgumentCaptor<Path> outputFile = ArgumentCaptor.forClass(Path.class);
        verify(renderer).renderFile(eq(input), eq(DocumentExportFormat.JPG), outputFile.capture());
        assertThat(outputFile.getValue()).doesNotExist();
    }

    private PdfDocumentExportRenderer trackPdfFiles(List<Path> intermediateFileList) {
        return new PdfDocumentExportRenderer() {
            @Override
            public void render(DocumentExportInputVo input, DocumentExportFormat format, List<Path> outputFileList)
                    throws IOException {
                intermediateFileList.addAll(outputFileList);
                super.render(input, format, outputFileList);
            }
        };
    }

    private Path writeJpegZip(DocumentExportInputVo input, Path directory) throws IOException {
        Path zipPath = directory.resolve("pages.zip");
        try (DocumentExportResult result = DocumentExportResult.render(input, DocumentExportFormat.JPG,
                new JpgDocumentExportRenderer(new PdfDocumentExportRenderer()));
                OutputStream output = Files.newOutputStream(zipPath)) {
            assertThat(result.getFormat()).isEqualTo(DocumentExportFormat.JPG);
            assertThat(result.getFileCount()).isEqualTo(1);
            assertThat(result.getContentType()).isEqualTo("application/zip");
            assertThat(result.getExtension()).isEqualTo(".zip");
            result.writeFileTo(0, output);
        }
        return zipPath;
    }

    private byte[] readZipEntry(ZipFile zipFile, String name) throws IOException {
        try (InputStream input = zipFile.getInputStream(zipFile.getEntry(name))) {
            return input.readAllBytes();
        }
    }

    private BufferedImage assertJpeg(byte[] bytes, int width, int height) throws IOException {
        return this.assertJpeg(bytes, width, height, 150);
    }

    /**
     * JPG를 다시 열어 요청한 해상도와 픽셀 크기를 검증한다.
     * @param bytes JPEG 원본
     * @param width 기대 너비
     * @param height 기대 높이
     * @param dpi 기대 해상도
     * @return 검증된 이미지
     * @throws IOException JPEG를 읽을 수 없는 경우
     */
    private BufferedImage assertJpeg(byte[] bytes, int width, int height, int dpi) throws IOException {
        try (ImageInputStream imageInput = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            ImageReader reader = ImageIO.getImageReaders(imageInput).next();
            try {
                reader.setInput(imageInput);
                assertThat(reader.getFormatName()).isEqualTo("JPEG");
                IIOMetadataNode tree = (IIOMetadataNode) reader.getImageMetadata(0)
                        .getAsTree("javax_imageio_jpeg_image_1.0");
                IIOMetadataNode density = (IIOMetadataNode) tree.getElementsByTagName("app0JFIF").item(0);
                assertThat(density.getAttribute("resUnits")).isEqualTo("1");
                assertThat(density.getAttribute("Xdensity")).isEqualTo(Integer.toString(dpi));
                assertThat(density.getAttribute("Ydensity")).isEqualTo(Integer.toString(dpi));
                BufferedImage image = reader.read(0);
                assertThat(image.getWidth()).isEqualTo(width);
                assertThat(image.getHeight()).isEqualTo(height);
                return image;
            } finally {
                reader.dispose();
            }
        }
    }

    private long countBluePixels(BufferedImage image) {
        long bluePixels = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = image.getRGB(x, y);
                int red = (rgb >> 16) & 0xff;
                int blue = rgb & 0xff;
                if (blue - red > 60) {
                    bluePixels++;
                }
            }
        }
        return bluePixels;
    }

    private String readOutput(DocumentExportResult result, int index) throws IOException {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        assertThat(result.writeFileTo(index, outputStream)).isEqualTo(outputStream.size());
        return outputStream.toString(StandardCharsets.UTF_8);
    }

    private String getFirstText(PageVo page) {
        return ((TextVo) page.getElements().getFirst()).getText();
    }

    private DocumentExportInputVo readFixture() throws IOException {
        JsonNode fixture = JsonMapper.builder().build().readTree(FIXTURE_DIRECTORY.resolve("two-page-ko.json").toFile());
        List<PageVo> pageList = new ArrayList<>();
        for (JsonNode page : fixture.required("pages")) {
            assertThat(page.required("number").intValue()).isEqualTo(pageList.size() + 1);
            List<ElementVo> elementList = new ArrayList<>();
            for (JsonNode element : page.required("elements")) {
                elementList.add(this.readElement(element));
            }
            pageList.add(PageVo.of(null, elementList));
        }
        return DocumentExportInputVo.of(fixture.required("title").stringValue(), pageList);
    }

    private ElementVo readElement(JsonNode element) throws IOException {
        return switch (element.required("kind").stringValue()) {
            case "text" -> TextVo.of(element.required("text").stringValue(), null);
            case "table" -> TableVo.of(this.readCells(element.required("header")),
                    element.required("rows").valueStream().map(this::readCells).toList(), null);
            case "image" -> ImageVo.of(Files.readAllBytes(FIXTURE_DIRECTORY.resolve(element.required("file").stringValue())),
                    element.required("alt").stringValue(), element.required("width").intValue(),
                    element.required("height").intValue(), null);
            default -> throw new IllegalArgumentException("Unknown fixture element kind");
        };
    }

    private List<String> readCells(JsonNode row) {
        return row.valueStream().map(JsonNode::stringValue).toList();
    }
}

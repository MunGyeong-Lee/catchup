package com.moon.catchup.service.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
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
            if (outputFormat == DocumentExportFormat.JPG) {
                for (int index = 0; index < files.size(); index++) {
                    Files.writeString(files.get(index), this.getFirstText(document.getPages().get(index)));
                }
            } else {
                Files.writeString(files.getFirst(), this.getFirstText(document.getPages().getFirst())
                        + "\n" + this.getFirstText(document.getPages().getLast()));
            }
        });
        try (result) {
            assertThat(result.getFormat()).isEqualTo(format);
            assertThat(result.getFileCount()).isEqualTo(format == DocumentExportFormat.JPG ? 2 : 1);
            if (format == DocumentExportFormat.JPG) {
                assertThat(this.readOutput(result, 0)).isEqualTo("첫째 페이지 작업 요약");
                assertThat(this.readOutput(result, 1)).isEqualTo("둘째 페이지 작업 이미지");
            } else {
                assertThat(this.readOutput(result, 0)).isEqualTo("첫째 페이지 작업 요약\n둘째 페이지 작업 이미지");
            }
            assertThat(generatedFileList).allMatch(Files::isRegularFile);
        }
        result.close();
        assertThat(generatedFileList).noneMatch(Files::exists);
        assertThatThrownBy(() -> this.readOutput(result, 0)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    public void removesAllTemporaryFilesWhenRenderingFailsAfterFirstPage() throws IOException {
        DocumentExportInputVo input = this.readFixture();
        List<Path> generatedFileList = new ArrayList<>();
        IOException renderFailure = new IOException("Rendering failed");
        assertThatThrownBy(() -> DocumentExportResult.render(input, DocumentExportFormat.JPG, (document, format, files) -> {
            generatedFileList.addAll(files);
            Files.writeString(files.getFirst(), "첫째 페이지");
            throw renderFailure;
        })).isSameAs(renderFailure);
        assertThat(generatedFileList).hasSize(2).noneMatch(Files::exists);
    }

    @Test
    public void rejectsUnwrittenOutputAndRemovesAllocatedFiles() throws IOException {
        DocumentExportInputVo input = this.readFixture();
        List<Path> generatedFileList = new ArrayList<>();
        assertThatThrownBy(() -> DocumentExportResult.render(input, DocumentExportFormat.JPG, (document, format, files) -> {
            generatedFileList.addAll(files);
            Files.writeString(files.getFirst(), "첫째 페이지");
        })).isInstanceOf(IOException.class);
        assertThat(generatedFileList).hasSize(2).noneMatch(Files::exists);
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

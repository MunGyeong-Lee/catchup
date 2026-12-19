package com.moon.catchup.service.export;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentOverflowVo;
import com.moon.catchup.service.export.DocumentExportRenderer.Packaging;
import lombok.Getter;

/**
 * 한 요청에서 사용하는 단일 변환 결과 파일의 수명을 관리한다.
 *
 * <p>호출자는 파일 전송과 종료를 순차적으로 수행한다.
 */
public final class DocumentExportResult implements AutoCloseable {
    @Getter
    private final DocumentExportFormat format;
    @Getter
    private final String title;
    @Getter
    private final List<DocumentOverflowVo> overflowList;
    private final Path outputFile;
    private final Packaging packaging;
    private boolean closed;
    private boolean filesDeleted;

    /**
     * 요청 형식, 결과 파일과 포장 방식을 초기화한다.
     *
     * @param format 요청 형식
     * @param title 저장된 문서 제목
     * @param outputFile 요청이 소유하는 결과 파일
     * @param packaging 결과 파일의 포장 방식
     * @param overflowList 미리보기에서 경계를 초과한 블록
     */
    private DocumentExportResult(DocumentExportFormat format, String title, Path outputFile, Packaging packaging,
                                 List<DocumentOverflowVo> overflowList) {
        this.overflowList = List.copyOf(overflowList);
        this.format = format;
        this.title = title;
        this.outputFile = outputFile;
        this.packaging = packaging;
    }

    /**
     * 요청용 임시 파일을 할당하고 변환을 완료한 뒤 결과를 반환한다.
     *
     * <p>파일 할당이나 변환에 실패하면 이미 할당한 파일을 삭제한다. 호출자는 반환된
     * 결과를 try-with-resources로 관리하여 전송 성공과 실패 모두에서 닫는다. JPG의 실제 파일 형식은
     * {@link #getContentType()}과 {@link #getExtension()}으로 확인한다.
     *
     * @param input 변환할 문서
     * @param format 출력 형식
     * @param renderer 지정된 파일을 채울 렌더러
     * @return 호출자가 소유하는 변환 결과
     * @throws IOException 파일 할당, 변환 또는 출력 확인에 실패한 경우
     * @throws NullPointerException 입력, 형식 또는 렌더러가 null인 경우
     */
    public static DocumentExportResult render(DocumentExportInputVo input, DocumentExportFormat format,
                                              DocumentExportRenderer renderer) throws IOException {
        return render(input, format, renderer, List.of());
    }

    /**
     * 배치 검사 결과와 변환한 파일을 함께 반환한다.
     * @param input 변환할 문서
     * @param format 출력 형식
     * @param renderer 파일 변환기
     * @param overflowList 미리보기의 영역 초과 위치
     * @return 요청이 소유하는 결과
     * @throws IOException 파일 생성 또는 변환 실패 시
     */
    public static DocumentExportResult render(DocumentExportInputVo input, DocumentExportFormat format,
                                              DocumentExportRenderer renderer, List<DocumentOverflowVo> overflowList)
            throws IOException {
        Objects.requireNonNull(input);
        Objects.requireNonNull(format);
        Objects.requireNonNull(renderer);
        Path outputFile = Files.createTempFile("document-export-",
                format == DocumentExportFormat.JPG ? ".tmp" : format.getExtension());
        try {
            Packaging packaging = Objects.requireNonNull(renderer.renderFile(input, format, outputFile));
            if (!Files.isRegularFile(outputFile) || Files.size(outputFile) == 0) {
                throw new IOException("Renderer did not produce a non-empty output file");
            }
            return new DocumentExportResult(format, input.getTitle(), outputFile, packaging, overflowList);
        } catch (IOException | RuntimeException | Error failure) {
            try {
                Files.deleteIfExists(outputFile);
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    /**
     * 전송 전에 완성된 파일의 크기를 확인한다.
     *
     * @return 파일 바이트 수
     * @throws IOException 임시 파일을 읽을 수 없는 경우
     */
    public long getContentLength() throws IOException {
        return Files.size(this.outputFile);
    }

    /**
     * 전송할 결과 파일 수를 반환한다.
     *
     * @return 결과 파일 한 개
     */
    public int getFileCount() {
        return 1;
    }

    /**
     * 실제 전송 파일의 콘텐츠 유형을 반환한다.
     *
     * @return ZIP의 application/zip 또는 요청 형식의 콘텐츠 유형
     */
    public String getContentType() {
        return this.packaging == Packaging.ZIP ? "application/zip" : this.format.getContentType();
    }

    /**
     * 실제 전송 파일의 확장자를 반환한다.
     *
     * @return ZIP의 .zip 또는 요청 형식의 확장자
     */
    public String getExtension() {
        return this.packaging == Packaging.ZIP ? ".zip" : this.format.getExtension();
    }

    /**
     * 지정한 파일을 출력 스트림으로 전송하고 파일 읽기 스트림을 닫는다.
     *
     * <p>전송 예외가 발생해도 파일 읽기 스트림을 닫는다. 출력 스트림과 결과의 종료는 호출자가 맡는다.
     *
     * @param fileIndex 결과 파일의 인덱스 0
     * @param outputStream 호출자가 관리하는 전송 스트림
     * @return 전송한 바이트 수
     * @throws IOException 파일 읽기 또는 전송에 실패한 경우
     * @throws IllegalStateException 결과를 닫은 경우
     * @throws IndexOutOfBoundsException 파일 인덱스가 범위를 벗어난 경우
     */
    public long writeFileTo(int fileIndex, OutputStream outputStream) throws IOException {
        if (this.closed) {
            throw new IllegalStateException("Document export result is closed");
        }
        Objects.checkIndex(fileIndex, this.getFileCount());
        return Files.copy(this.outputFile, outputStream);
    }

    /**
     * 결과를 닫고 임시 파일의 삭제를 시도한다.
     *
     * <p>이미 삭제된 파일은 건너뛴다. 삭제 오류를 반환한 경우 다시 호출할 수 있다.
     *
     * @throws IOException 파일 삭제에 실패한 경우
     */
    @Override
    public void close() throws IOException {
        if (this.filesDeleted) {
            return;
        }
        this.closed = true;
        Files.deleteIfExists(this.outputFile);
        this.filesDeleted = true;
    }
}

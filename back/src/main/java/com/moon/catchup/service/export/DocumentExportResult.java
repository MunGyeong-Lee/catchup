package com.moon.catchup.service.export;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import lombok.Getter;

/**
 * 한 요청에서 사용하는 순서 있는 변환 파일의 수명을 관리한다.
 *
 * <p>호출자는 파일 전송과 종료를 순차적으로 수행한다.
 */
public final class DocumentExportResult implements AutoCloseable {
    @Getter
    private final DocumentExportFormat format;
    private final List<Path> outputFileList;
    private boolean closed;
    private boolean filesDeleted;

    /**
     * 출력 형식과 변환 중 할당할 임시 파일 목록을 초기화한다.
     *
     * @param format 출력 형식
     * @param outputFileList 할당 순서대로 경로를 추가할 목록
     */
    private DocumentExportResult(DocumentExportFormat format, List<Path> outputFileList) {
        this.format = format;
        this.outputFileList = outputFileList;
    }

    /**
     * 요청용 임시 파일을 할당하고 변환을 완료한 뒤 결과를 반환한다.
     *
     * <p>파일 할당이나 변환에 실패하면 이미 할당한 파일을 삭제한다. 호출자는 반환된
     * 결과를 try-with-resources로 관리하여 전송 성공과 실패 모두에서 닫는다.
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
        Objects.requireNonNull(input);
        Objects.requireNonNull(format);
        Objects.requireNonNull(renderer);
        int fileCount = format == DocumentExportFormat.JPG ? input.getPages().size() : 1;
        List<Path> outputFileList = new ArrayList<>(fileCount);
        DocumentExportResult result = new DocumentExportResult(format, outputFileList);
        try {
            for (int index = 0; index < fileCount; index++) {
                outputFileList.add(Files.createTempFile("document-export-", format.getExtension()));
            }
            renderer.render(input, format, List.copyOf(outputFileList));
            for (Path outputFile : outputFileList) {
                if (!Files.isRegularFile(outputFile) || Files.size(outputFile) == 0) {
                    throw new IOException("Renderer did not produce a non-empty output file");
                }
            }
            return result;
        } catch (IOException | RuntimeException | Error failure) {
            try {
                result.close();
            } catch (IOException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    /**
     * 결과의 개별 파일 수를 반환한다.
     *
     * @return PDF와 DOCX는 1, JPG는 입력 페이지 수
     */
    public int getFileCount() {
        return this.outputFileList.size();
    }

    /**
     * 지정한 파일을 출력 스트림으로 전송하고 파일 읽기 스트림을 닫는다.
     *
     * <p>전송 예외가 발생해도 파일 읽기 스트림을 닫는다. 출력 스트림과 결과의 종료는 호출자가 맡는다.
     *
     * @param fileIndex 0부터 시작하는 파일 인덱스. JPG에서는 입력 페이지 인덱스와 같다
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
        return Files.copy(this.outputFileList.get(fileIndex), outputStream);
    }

    /**
     * 결과를 닫고 모든 임시 파일의 삭제를 시도한다.
     *
     * <p>이미 삭제된 파일은 건너뛴다. 삭제 오류를 반환한 경우 다시 호출할 수 있다.
     *
     * @throws IOException 파일 삭제에 실패한 경우. 이후 삭제 오류는 억제 예외로 첨부한다
     */
    @Override
    public void close() throws IOException {
        if (this.filesDeleted) {
            return;
        }
        this.closed = true;
        IOException cleanupFailure = null;
        for (Path outputFile : this.outputFileList) {
            try {
                Files.deleteIfExists(outputFile);
            } catch (IOException failure) {
                if (cleanupFailure == null) {
                    cleanupFailure = failure;
                } else {
                    cleanupFailure.addSuppressed(failure);
                }
            }
        }
        if (cleanupFailure != null) {
            throw cleanupFailure;
        }
        this.filesDeleted = true;
    }
}

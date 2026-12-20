package com.moon.catchup.service.export;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.export.DocumentExportOptionsVo;
import com.moon.catchup.domain.export.DocumentOverflowVo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.stereotype.Service;

/**
 * 요청자의 인증 컨텍스트를 가상 스레드에 전달해 소유한 문서만 조회하고 변환한다.
 *
 * <p>기본값은 인스턴스당 두 건이다. 한도까지 즉시 시작하고 대기 없이 초과 요청을 거절한다.
 * 전송 시간은 제한에서 제외하고, 중단을 무시한 변환도 실제 종료까지 동시 처리 수에 포함한다.
 */
@Slf4j
@Service
public class DocumentExportServiceImpl implements DocumentExportService {
    private final Semaphore slots;
    private final DocumentExportInputReader inputReader;
    private final PdfDocumentExportRenderer pdfRenderer;
    private final DocxDocumentExportRenderer docxRenderer;
    private final JpgDocumentExportRenderer jpgRenderer;
    private final Duration timeout;

    /**
     * 저장 자료 조회와 형식별 변환에 필요한 도구를 연결한다.
     *
     * @param inputReader 저장 버전 조회기
     * @param pdfRenderer PDF 변환기
     * @param docxRenderer DOCX 변환기
     * @param jpgRenderer JPG 변환기
     * @param timeout 조회부터 변환 완료까지의 제한 시간
     * @param maxConcurrent 인스턴스당 동시 변환 수
     * @throws IllegalArgumentException 제한 시간이 1ms 미만이거나 동시 변환 수가 양수가 아닌 경우
     */
    public DocumentExportServiceImpl(DocumentExportInputReader inputReader, PdfDocumentExportRenderer pdfRenderer,
                                     DocxDocumentExportRenderer docxRenderer, JpgDocumentExportRenderer jpgRenderer,
                                     @Value("${catchup.document-export.timeout}") Duration timeout,
                                     @Value("${catchup.document-export.max-concurrent}") int maxConcurrent) {
        if (timeout.toMillis() < 1 || maxConcurrent < 1) {
            throw new IllegalArgumentException("Document export limits must be positive");
        }
        this.slots = new Semaphore(maxConcurrent);
        this.inputReader = inputReader;
        this.pdfRenderer = pdfRenderer;
        this.docxRenderer = docxRenderer;
        this.jpgRenderer = jpgRenderer;
        this.timeout = timeout;
    }

    /** {@inheritDoc} */
    @Override
    public DocumentExportResult createDownload(long documentId, DocumentExportFormat format) {
        return this.convert(documentId, format, null);
    }

    /** {@inheritDoc} */
    @Override
    public DocumentExportResult createExport(long documentId, DocumentExportOptionsVo options) {
        return this.convert(documentId, options.getFormat(), options);
    }

    /**
     * 스냅샷 조회와 모든 형식의 PDF 기준 배치 검사를 변환 시간 및 동시 처리 제한 안에서 수행한다.
     * @param documentId 가이드 식별자
     * @param format 출력 형식
     * @param options 선택 설정. 저장본 전체 다운로드에서는 null
     * @return 완성한 파일과 미리보기 경고
     * @throws ApiException 변환 시간·동시 처리 한도 또는 블록 크기 초과 시
     */
    private DocumentExportResult convert(long documentId, DocumentExportFormat format, DocumentExportOptionsVo options) {
        CompletableFuture<DocumentExportResult> result = new CompletableFuture<>();
        Thread worker = Thread.ofVirtual().unstarted(new DelegatingSecurityContextRunnable(() -> {
            try {
                DocumentExportInputVo input = options == null ? this.inputReader.getInput(documentId)
                        : this.inputReader.getInput(documentId, options);
                if (result.isCancelled()) return;
                this.validate(input);
                List<DocumentOverflowVo> overflowList = this.pdfRenderer.inspect(input);
                if (!overflowList.isEmpty() && (options == null || !options.isPreview())) {
                    HttpHeaders headers = new HttpHeaders();
                    headers.set(DocumentOverflowVo.HEADER, DocumentOverflowVo.toHeader(overflowList));
                    headers.setCacheControl("no-store");
                    throw new ApiException(ErrorCode.DOCUMENT_EXPORT_OVERFLOW, Map.of(), headers, null);
                }
                DocumentExportRenderer renderer = switch (format) {
                    case PDF -> this.pdfRenderer;
                    case DOCX -> this.docxRenderer;
                    case JPG -> this.jpgRenderer;
                };
                DocumentExportResult rendered = DocumentExportResult.render(input, format, renderer, overflowList);
                if (!result.complete(rendered)) this.deleteLateResult(documentId, rendered);
            } catch (Throwable failure) {
                result.completeExceptionally(failure);
            } finally {
                this.slots.release();
            }
        }));
        if (!this.slots.tryAcquire()) throw new ApiException(ErrorCode.DOCUMENT_EXPORT_BUSY);
        try {
            worker.start();
        } catch (RuntimeException | Error failure) {
            this.slots.release();
            throw failure;
        }
        try {
            return result.get(this.timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof ApiException apiException) throw apiException;
            throw new ApiException(ErrorCode.INTERNAL_ERROR, failure.getCause());
        } catch (TimeoutException | InterruptedException failure) {
            // 대기 종료 전에 변환이 끝났으면 요청 스레드가, 이후라면 변환 스레드가 파일을 정리한다.
            if (result.cancel(false)) {
                worker.interrupt();
            } else {
                result.thenAccept(rendered -> this.deleteLateResult(documentId, rendered));
            }
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                throw new ApiException(ErrorCode.INTERNAL_ERROR, failure);
            }
            throw new ApiException(ErrorCode.DOCUMENT_EXPORT_TIMEOUT, failure);
        }
    }

    /**
     * 요청이 더 이상 받을 수 없는 결과를 닫고 삭제 실패를 기록한다.
     *
     * @param documentId 가이드 식별자
     * @param result 전송하지 않을 결과
     */
    private void deleteLateResult(long documentId, DocumentExportResult result) {
        try {
            result.close();
        } catch (IOException cleanupFailure) {
            log.error("Failed to delete late export documentId={}", documentId, cleanupFailure);
        }
    }

    /**
     * 빈 페이지와 빈 문자열은 유지하고, 필수값이 없는 저장 자료는 변환 전에 거절한다.
     * PNG 실제 크기와 메타데이터 일치 여부는 {@link DocumentExportInputReader}가 읽을 때 확인한다.
     *
     * @param input 한 버전의 저장 자료
     * @throws ApiException 제목, 페이지, 본문 또는 이미지가 유효하지 않은 경우
     */
    private void validate(DocumentExportInputVo input) {
        if (input.getTitle() == null || input.getTitle().isBlank() || input.getPages().isEmpty()) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
        for (PageVo page : input.getPages()) {
            for (ElementVo element : page.getElements()) {
                if (element instanceof TextVo text && text.getText() == null) {
                    throw new ApiException(ErrorCode.INTERNAL_ERROR);
                }
                if (element instanceof ImageVo image
                        && (image.getWidth() <= 0 || image.getHeight() <= 0 || !image.hasContent())) {
                    throw new ApiException(ErrorCode.INTERNAL_ERROR);
                }
            }
        }
    }
}

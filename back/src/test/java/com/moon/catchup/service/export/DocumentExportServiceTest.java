package com.moon.catchup.service.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.export.DocumentExportFormat;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import org.junit.jupiter.api.Test;

/** 변환을 시작하기 전에 검사하는 저장 자료와 조회 제한을 검증한다. */
public class DocumentExportServiceTest {
    private final DocumentExportInputReader inputReader = mock(DocumentExportInputReader.class);
    private final PdfDocumentExportRenderer pdfRenderer = mock(PdfDocumentExportRenderer.class);

    @Test
    public void rejectsIncompleteSnapshotsBeforeRendering() {
        DocumentExportService service = this.createService(Duration.ofSeconds(5));
        PageVo emptyPage = PageVo.of(null, List.of());
        PageVo missingBody = PageVo.of(null, List.of(TextVo.of(null, null)));
        PageVo missingImage = PageVo.of(null, List.of(ImageVo.of(new byte[0], null, 1, 1, null)));
        PageVo invalidSize = PageVo.of(null, List.of(ImageVo.of(new byte[]{1}, null, 0, 1, null)));
        for (DocumentExportInputVo input : List.of(DocumentExportInputVo.of(" ", List.of(emptyPage)),
                DocumentExportInputVo.of("문서", List.of()), DocumentExportInputVo.of("문서", List.of(missingBody)),
                DocumentExportInputVo.of("문서", List.of(missingImage)), DocumentExportInputVo.of("문서", List.of(invalidSize)))) {
            when(this.inputReader.getInput(1)).thenReturn(input);
            assertThatThrownBy(() -> service.createDownload(1, DocumentExportFormat.PDF))
                    .isInstanceOfSatisfying(ApiException.class,
                            failure -> assertThat(failure.getCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
        }
        verifyNoInteractions(this.pdfRenderer);
    }

    @Test
    public void includesSnapshotReadInTimeout() throws Exception {
        CountDownLatch interrupted = new CountDownLatch(1);
        when(this.inputReader.getInput(1)).thenAnswer(call -> {
            try {
                interrupted.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException failure) {
                interrupted.countDown();
            }
            return DocumentExportInputVo.of("문서", List.of(PageVo.of(null, List.of())));
        });
        DocumentExportService service = this.createService(Duration.ofMillis(300));
        assertThatThrownBy(() -> service.createDownload(1, DocumentExportFormat.PDF))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getCode()).isEqualTo(ErrorCode.DOCUMENT_EXPORT_TIMEOUT));
        assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
        verifyNoInteractions(this.pdfRenderer);
    }

    private DocumentExportService createService(Duration timeout) {
        return new DocumentExportServiceImpl(this.inputReader, this.pdfRenderer, new DocxDocumentExportRenderer(),
                new JpgDocumentExportRenderer(this.pdfRenderer), timeout, 2);
    }
}

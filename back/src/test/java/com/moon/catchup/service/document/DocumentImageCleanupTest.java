package com.moon.catchup.service.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.repository.document.DocumentAssetRepository;
import com.moon.catchup.storage.source.S3AttachmentSettings;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** S3 삭제 전 예약 선점과 삭제 실패 시 트랜잭션 결과를 DB 없이 검증한다. */
public class DocumentImageCleanupTest {
    private static final String KEY = "document-images/1/12345678-1234-1234-1234-123456789abc";
    private final SourceAttachmentStorage storage = mock(SourceAttachmentStorage.class);
    private final DocumentAssetRepository repository = mock(DocumentAssetRepository.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final S3AttachmentSettings settings = new S3AttachmentSettings("test", "attachments/");

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    public void rollsBackFailedDeletionAndRetriesWithNewCleaner(CapturedOutput output) {
        TransactionStatus failed = new SimpleTransactionStatus();
        TransactionStatus successful = new SimpleTransactionStatus();
        when(this.manager.getTransaction(any())).thenReturn(failed, successful);
        when(this.repository.findCleanupKeys("test", "attachments/")).thenReturn(List.of(KEY));
        when(this.repository.claimCleanup(KEY, "test", "attachments/")).thenReturn(1);
        doThrow(new IllegalStateException(KEY + " secret-body")).doNothing().when(this.storage).delete(KEY);

        this.cleaner().reconcile();
        verify(this.manager).rollback(failed);
        this.cleaner().reconcile();
        verify(this.manager).commit(successful);
        verify(this.storage, times(2)).delete(KEY);
        when(this.repository.findCleanupKeys("test", "attachments/"))
                .thenThrow(new IllegalStateException(KEY + " secret-body"));
        this.cleaner().reconcile();
        assertThat(output.getAll()).contains("stage=lookup errorType=IllegalStateException",
                "stage=delete errorType=IllegalStateException").doesNotContain(KEY, "secret-body");
    }

    @Test
    public void doesNotDeleteOrUploadWithoutExclusiveReservation() {
        when(this.manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(this.repository.findCleanupKeys("test", "attachments/")).thenReturn(List.of(KEY));
        when(this.repository.claimCleanup(KEY, "test", "attachments/")).thenReturn(0);
        DocumentImageCleanup cleanup = this.cleaner();
        cleanup.reconcile();
        assertThatThrownBy(() -> cleanup.reserveUpload(KEY)).isInstanceOf(ApiException.class);
        verify(this.repository).enqueueCleanup(KEY, "test", "attachments/");
        verifyNoInteractions(this.storage);
    }

    private DocumentImageCleanup cleaner() {
        return new DocumentImageCleanup(this.storage, this.repository, this.settings, this.manager);
    }
}

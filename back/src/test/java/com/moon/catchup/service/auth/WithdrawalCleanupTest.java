package com.moon.catchup.service.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.auth.WithdrawalRepository;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import org.junit.jupiter.api.Test;

/** S3 정리 재시도와 가이드 소유권 경계를 확인한다. */
public class WithdrawalCleanupTest {
    /** 실패한 항목만 유지하고 다른 계정이 참조하는 키는 삭제하지 않는다. */
    @Test
    public void retriesFailedDeletion() {
        WithdrawalRepository queue = mock(WithdrawalRepository.class);
        SourceAttachmentStorage storage = mock(SourceAttachmentStorage.class);
        WithdrawalCleanup cleanup = new WithdrawalCleanup(queue, mock(AiConnectionCredentialRepository.class), storage);
        UUID owner = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String image = "guid-images/1/" + UUID.randomUUID() + ".png";
        String shared = UUID.randomUUID().toString();
        when(queue.targets(owner)).thenReturn(List.of(key, image, shared)).thenReturn(List.of(key));
        when(queue.referenced(shared)).thenReturn(true);
        doThrow(new IllegalStateException()).doNothing().when(storage).delete(key);
        assertThat(cleanup.clean(owner)).isFalse();
        verify(queue, never()).finish(owner, key);
        verify(storage).delete(image);
        verify(storage, never()).delete(shared);
        assertThat(cleanup.clean(owner)).isTrue();
        verify(queue).finish(owner, key);
    }
}

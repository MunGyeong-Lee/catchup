package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;

import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidVersionEntity;
import com.moon.catchup.domain.guid.GuidVersionReason;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.guid.GuidVersionRepository;
import org.junit.jupiter.api.Test;

/** 편집에 실패하거나 결과가 같을 때 이력까지 변경되지 않도록 확인한다. */
public class GuidVersionRecorderTest {
    private final GuidRepository guidRepository = mock(GuidRepository.class);
    private final GuidVersionRepository guidVersionRepository = mock(GuidVersionRepository.class);
    private final GuidVersionRecorder recorder = new GuidVersionRecorder(this.guidRepository, this.guidVersionRepository);

    @Test
    public void detectsTitleAndContentIndependently() {
        GuidEntity guid = this.guide();
        GuidVersionEntity version = new GuidVersionEntity(guid, GuidVersionReason.INITIAL, null, guid.getUpdatedAt());
        when(guid.getTitle()).thenReturn("다른 제목");
        assertThat(version.matches(guid)).isFalse();
        when(guid.getTitle()).thenReturn("원본");
        when(guid.getContent()).thenReturn(Map.of("body", "수정한 본문"));
        assertThat(version.matches(guid)).isFalse();
        assertThat(version.getTitle()).isEqualTo("원본");
        assertThat(version.getContent()).containsEntry("body", "저장한 본문");
    }

    @Test
    public void skipsHistoryOnNoOpAndInvalidChange() {
        GuidEntity guid = this.guide();
        assertThat(this.recorder.edit(guid, () -> {})).isEqualTo(guid.getUpdatedAt());
        assertThatThrownBy(() -> this.recorder.edit(guid, () -> {
            throw new IllegalArgumentException("invalid");
        })).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(this.guidRepository, this.guidVersionRepository);
    }

    /**
     * 변경 전 가이드를 준비한다.
     * @return 저장 상태의 가이드
     */
    private GuidEntity guide() {
        GuidEntity guid = mock(GuidEntity.class);
        when(guid.getGuidId()).thenReturn(7L);
        when(guid.getTitle()).thenReturn("원본");
        when(guid.getContent()).thenReturn(Map.of("body", "저장한 본문"));
        when(guid.getUpdatedAt()).thenReturn(Instant.parse("2026-12-20T00:00:00Z"));
        return guid;
    }
}

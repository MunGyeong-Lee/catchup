package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;

import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.guid.GuidVersionRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.repository.template.TemplateRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 가이드 잠금 조회 결과에 따른 서비스 동작을 검증한다. */
@ExtendWith(MockitoExtension.class)
public class GuidDeleteTest {
    private static final long GUID_ID = 23L;

    @Mock private GuidRepository guidRepository;
    @Mock private GuidVersionRepository guidVersionRepository;
    @Mock private TemplateRepository templateRepository;
    @Mock private SourceRepository sourceRepository;
    @InjectMocks private GuidServiceImpl guidService;

    /** 잠근 가이드만 삭제한다. */
    @Test
    public void deletesOnlyRequestedGuide() {
        GuidEntity guid = new GuidEntity(GuidType.RESUME, "삭제", Map.of());
        when(this.guidRepository.findForUpdateByGuidId(GUID_ID)).thenReturn(Optional.of(guid));

        this.guidService.delete(GUID_ID);

        verify(this.guidRepository).findForUpdateByGuidId(GUID_ID);
        verify(this.guidRepository).hasActiveGeneration(GUID_ID);
        verify(this.guidRepository).preserveGenerationTitle(GUID_ID, "삭제");
        verify(this.guidVersionRepository).getImageIds(GUID_ID);
        verify(this.guidRepository).delete(guid);
        verifyNoMoreInteractions(this.guidRepository);
        verifyNoInteractions(this.templateRepository, this.sourceRepository);
    }

    /** 잠글 행이 없으면 상세 조회와 같은 오류를 반환한다. */
    @Test
    public void rejectsMissingGuide() {
        when(this.guidRepository.findForUpdateByGuidId(GUID_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> this.guidService.delete(GUID_ID))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.GUID_NOT_FOUND));
    }
}

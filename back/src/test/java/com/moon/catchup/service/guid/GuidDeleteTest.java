package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.repository.template.TemplateRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 가이드 삭제 건수에 따른 서비스 동작을 검증한다. */
@ExtendWith(MockitoExtension.class)
public class GuidDeleteTest {
    private static final long GUID_ID = 23L;

    @Mock private GuidRepository guidRepository;
    @Mock private TemplateRepository templateRepository;
    @Mock private SourceRepository sourceRepository;
    @InjectMocks private GuidServiceImpl guidService;

    /** 대상 가이드 삭제만 요청하고 한 행이 삭제되면 정상 완료한다. */
    @Test
    public void deletesOnlyRequestedGuide() {
        when(this.guidRepository.deleteGuide(GUID_ID)).thenReturn(1);

        this.guidService.delete(GUID_ID);

        verify(this.guidRepository).deleteGuide(GUID_ID);
        verifyNoMoreInteractions(this.guidRepository);
        verifyNoInteractions(this.templateRepository, this.sourceRepository);
    }

    /** 삭제된 행이 없으면 상세 조회와 같은 오류를 반환한다. */
    @Test
    public void rejectsMissingGuide() {
        when(this.guidRepository.deleteGuide(GUID_ID)).thenReturn(0);

        assertThatThrownBy(() -> this.guidService.delete(GUID_ID))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.GUID_NOT_FOUND));
    }
}

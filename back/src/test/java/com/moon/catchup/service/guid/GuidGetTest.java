package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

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
import org.springframework.http.HttpStatus;

/** 가이드 상세 조회의 실패 계약을 검증한다. */
@ExtendWith(MockitoExtension.class)
public class GuidGetTest {
    @Mock private GuidRepository guidRepository;
    @Mock private TemplateRepository templateRepository;
    @Mock private SourceRepository sourceRepository;
    @InjectMocks private GuidServiceImpl guidService;

    /** 저장된 가이드가 없으면 404에 매핑되는 업무 오류를 반환한다. */
    @Test
    public void rejectsMissingGuide() {
        when(this.guidRepository.findById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> this.guidService.get(7L))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo(ErrorCode.GUID_NOT_FOUND);
                    assertThat(exception.getCode().getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                });
        verifyNoInteractions(this.templateRepository, this.sourceRepository);
    }
}

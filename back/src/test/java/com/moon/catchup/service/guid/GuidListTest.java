package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidEntity.GuidStatus;
import com.moon.catchup.domain.guid.GuidSummaryVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.guid.GuidVersionRepository;
import com.moon.catchup.repository.guid.PortfolioReferenceRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.repository.template.TemplateRepository;
import com.moon.catchup.service.preference.WritingPreferenceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/** 가이드 요약 변환과 서비스 페이지 입력 검증을 확인한다. */
public class GuidListTest {
    private final GuidRepository guidRepository = mock(GuidRepository.class);
    private final GuidService guidService = new GuidServiceImpl(this.guidRepository,
            mock(PortfolioReferenceRepository.class), mock(TemplateRepository.class), mock(SourceRepository.class),
            event -> {}, mock(GuidVersionRecorder.class), mock(GuidVersionRepository.class), mock(WritingPreferenceService.class));

    /** 변환한 페이지에 페이지 정보와 가이드의 목록 표시 필드를 보존한다. */
    @Test
    public void mapsSavedGuideAndPreservesPageMetadata() {
        Instant updatedAt = Instant.parse("2026-11-21T10:00:00Z");
        GuidEntity entity = mock(GuidEntity.class);
        when(entity.getGuidId()).thenReturn(7L);
        when(entity.getGuidType()).thenReturn(GuidType.PORTFOLIO);
        when(entity.getTitle()).thenReturn("포트폴리오 가이드");
        when(entity.getStatus()).thenReturn(GuidStatus.DRAFT);
        when(entity.getUpdatedAt()).thenReturn(updatedAt);
        PageRequest pageRequest = PageRequest.of(1, 100, Sort.by(Sort.Direction.DESC, "createdAt", "guidId"));
        when(this.guidRepository.findAll(pageRequest)).thenReturn(new PageImpl<>(List.of(entity), pageRequest, 101));

        Page<GuidSummaryVo> page = this.guidService.list(2, 100);

        assertThat(page.getPageable()).isEqualTo(pageRequest);
        assertThat(page.getTotalElements()).isEqualTo(101);
        assertThat(page.getTotalPages()).isEqualTo(2);
        assertThat(page.getContent()).singleElement().satisfies(summary -> {
            assertThat(summary.getGuidId()).isEqualTo(7L);
            assertThat(summary.getGuidType()).isEqualTo(GuidType.PORTFOLIO);
            assertThat(summary.getTitle()).isEqualTo("포트폴리오 가이드");
            assertThat(summary.getStatus()).isEqualTo(GuidStatus.DRAFT);
            assertThat(summary.getUpdatedAt()).isEqualTo(updatedAt);
        });
    }

    /** 저장소에서 빈 페이지를 반환하면 항목과 전체 건수를 그대로 전달한다. */
    @Test
    public void preservesEmptyPage() {
        PageRequest pageRequest = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt", "guidId"));
        when(this.guidRepository.findAll(pageRequest)).thenReturn(Page.empty(pageRequest));

        Page<GuidSummaryVo> page = this.guidService.list(1, 20);

        assertThat(page.getContent()).isEmpty();
        assertThat(page.getTotalElements()).isZero();
        assertThat(page.getPageable()).isEqualTo(pageRequest);
    }

    /**
     * 잘못된 페이지 입력을 저장소 조회 전에 검증 오류로 처리한다.
     *
     * @param pageNumber 서비스에 전달할 페이지 번호
     * @param pageSize 서비스에 전달할 페이지 크기
     * @param field 검증 오류가 발생할 필드
     */
    @ParameterizedTest
    @CsvSource({"0, 20, page_number", "-1, 20, page_number", "1, 0, page_size", "1, 101, page_size"})
    public void rejectsOutOfRangePageParameters(int pageNumber, int pageSize, String field) {
        assertThatThrownBy(() -> this.guidService.list(pageNumber, pageSize))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(exception.getFieldErrors()).containsOnlyKeys(field);
                });
        verifyNoInteractions(this.guidRepository);
    }
}

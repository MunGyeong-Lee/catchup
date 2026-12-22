package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

/** 공고 분석 결과를 그대로 지원자의 경험으로 인정하지 않는지 확인한다. */
public class JobMatchingServiceTest {
    private final SourceRepository repository = mock(SourceRepository.class);
    private final AiParagraphGenerationProvider provider = mock(AiParagraphGenerationProvider.class);
    private final JobMatchingService service = new JobMatchingServiceImpl(this.repository, this.provider);

    /** 공고에 없는 구절 또는 구조 오류는 전체 응답을 거부한다. */
    @ParameterizedTest
    @ValueSource(strings = {"invalid", "{}", """
            {"required":["허위 경력"],"preferred":[],"roles":[],"skills":[]}
            """, """
            {"required":[],"preferred":[],"roles":[],"skills":null}
            """})
    public void rejectsInvalidAnalysis(String result) {
        this.prepareCompany(result);
        assertThatThrownBy(() -> this.service.analyze(1L, "경력")).isInstanceOf(ApiException.class);
    }

    /** 사실 근거가 없을 때 추천이 비어 있어야 한다. */
    @Test
    public void leavesMissingFactsEmpty() {
        this.prepareCompany("""
                {"required":["정산"],"preferred":[],"roles":[],"skills":[]}
                """);
        for (SourceType type : List.of(SourceType.CAREER_HISTORY, SourceType.EXPERIENCE, SourceType.CERTIFICATION)) {
            when(this.repository.findByType(type, Pageable.unpaged())).thenReturn(Page.empty());
        }
        assertThat(this.service.analyze(1L, "경력").getMatchList()).isEmpty();
    }

    /** 전체 후보를 조회한 뒤 블록에 명시한 공고 핵심어로 추천을 좁힌다. */
    @Test
    public void filtersByBlockFocus() {
        this.prepareCompany("""
                {"required":["정산"],"preferred":["AWS"],"roles":[],"skills":["AWS"]}
                """);
        SourceEntity career = mock(SourceEntity.class);
        when(career.getId()).thenReturn(2L);
        when(career.getType()).thenReturn(SourceType.CAREER_HISTORY);
        when(career.getDetails()).thenReturn(Map.of("description", "정산 시스템 운영"));
        SourceEntity certificate = mock(SourceEntity.class);
        when(certificate.getId()).thenReturn(3L);
        when(certificate.getType()).thenReturn(SourceType.CERTIFICATION);
        when(certificate.getDetails()).thenReturn(Map.of("name", "AWS"));
        when(this.repository.findByType(SourceType.CAREER_HISTORY, Pageable.unpaged()))
                .thenReturn(new PageImpl<>(List.of(career)));
        when(this.repository.findByType(SourceType.EXPERIENCE, Pageable.unpaged())).thenReturn(Page.empty());
        when(this.repository.findByType(SourceType.CERTIFICATION, Pageable.unpaged()))
                .thenReturn(new PageImpl<>(List.of(certificate)));
        assertThat(this.service.analyze(1L, "정산 경험").getMatchList()).singleElement()
                .satisfies(match -> assertThat(match.getSourceId()).isEqualTo(2L));
        assertThat(this.service.analyze(1L, "AWS 자격증").getMatchList()).singleElement()
                .satisfies(match -> assertThat(match.getSourceId()).isEqualTo(3L));
    }

    /** 제외한 추천은 생성에 사용할 선택 목록과 겹칠 수 없다. */
    @Test
    public void preservesManualChoicesAndExclusions() {
        GuidMaterialsVo materials = GuidMaterialsVo.of(List.of(2L, 3L), "수동", 1L, List.of(2L), List.of(4L));
        GuidMaterialsVo copy = GuidMaterialsVo.from(materials.toStoredFields());
        assertThat(copy.getSourceIdList()).containsExactly(2L, 3L);
        assertThat(copy.getExcludedIds()).containsExactly(4L);
        assertThat(copy.getRecommendedIds()).containsExactly(2L);
        assertThatThrownBy(() -> GuidMaterialsVo.of(List.of(2L), null, 1L, List.of(), List.of(2L)))
                .isInstanceOf(ApiException.class);
    }

    private void prepareCompany(String result) {
        SourceEntity company = mock(SourceEntity.class);
        when(company.getType()).thenReturn(SourceType.TARGET_COMPANY);
        when(company.getDetails()).thenReturn(Map.of("content", "정산 AWS"));
        when(this.repository.findById(1L)).thenReturn(Optional.of(company));
        when(this.provider.analyzePosting(anyString())).thenReturn(result);
    }
}

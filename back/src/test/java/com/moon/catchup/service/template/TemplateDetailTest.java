package com.moon.catchup.service.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.template.ParagraphTemplatePageVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.domain.template.TemplateEntity;
import com.moon.catchup.domain.template.TemplateVo;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.repository.template.TemplateRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** 템플릿 상세 조회의 엔티티 변환과 대상 없음 오류를 검증한다. */
public class TemplateDetailTest {
    private static final long TEMPLATE_ID = 42L;

    private final TemplateRepository templateRepository = mock(TemplateRepository.class);
    private final TemplateService templateService = new TemplateServiceImpl(this.templateRepository, mock(SourceRepository.class));

    /** 조회용 VO에 등록 메타데이터와 편집 구조의 저장값을 보존한다. */
    @Test
    public void returnsStoredTemplate() {
        Instant createdAt = Instant.parse("2026-11-20T01:00:00Z");
        Map<String, Object> storedStructure = Map.of("pages",
                List.of(Map.of("headingId", 7, "paragraphIds", List.of(1, 2))));
        TemplateEntity template = mock(TemplateEntity.class);
        when(template.getId()).thenReturn(TEMPLATE_ID);
        when(template.getTitle()).thenReturn("기본 자기소개서");
        when(template.getDocumentType()).thenReturn(TemplateDocumentType.COVER_LETTER);
        when(template.getCreatedAt()).thenReturn(createdAt);
        when(template.getStructure()).thenReturn(storedStructure);
        when(this.templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.of(template));

        TemplateVo result = this.templateService.getTemplate(TEMPLATE_ID);

        assertThat(result.getTemplateId()).isEqualTo(TEMPLATE_ID);
        assertThat(result.getTitle()).isEqualTo("기본 자기소개서");
        assertThat(result.getDocumentType()).isEqualTo(TemplateDocumentType.COVER_LETTER);
        assertThat(result.getCreatedAt()).isEqualTo(createdAt);
        assertThat(result.toStoredStructure()).isEqualTo(storedStructure);
        assertThat(result.getStructure()).isInstanceOfSatisfying(ParagraphTemplateStructureVo.class, structure -> {
            List<ParagraphTemplatePageVo> pageList = structure.getPages();
            assertThat(pageList).hasSize(1);
            ParagraphTemplatePageVo page = pageList.getFirst();
            assertThat(page.getHeadingId()).isEqualTo(7);
            assertThat(page.getParagraphIds()).containsExactly(1, 2);
        });
    }

    /** 조회 결과가 없으면 필드 오류 없이 404에 해당하는 템플릿 없음 오류를 반환한다. */
    @Test
    public void rejectsMissingTemplate() {
        when(this.templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> this.templateService.getTemplate(TEMPLATE_ID))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo(ErrorCode.TEMPLATE_NOT_FOUND);
                    assertThat(exception.getCode().getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(exception.getFieldErrors()).isEmpty();
                });
    }
}

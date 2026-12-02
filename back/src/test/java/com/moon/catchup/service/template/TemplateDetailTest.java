package com.moon.catchup.service.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.domain.template.TemplateEntity;
import com.moon.catchup.domain.template.TemplateVo;
import com.moon.catchup.repository.template.TemplateRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

/** 템플릿 상세 조회의 엔티티 변환과 대상 없음 오류를 검증한다. */
public class TemplateDetailTest {
    private static final long TEMPLATE_ID = 42L;

    private final TemplateRepository templateRepository = mock(TemplateRepository.class);
    private final TemplateService templateService = new TemplateServiceImpl(this.templateRepository, JsonMapper.shared());

    /** 조회용 VO에 등록 메타데이터와 편집 구조의 저장값을 보존한다. */
    @Test
    public void returnsStoredTemplate() {
        Instant createdAt = Instant.parse("2026-11-20T01:00:00Z");
        String structureJson = "{\"pages\":[{\"headingId\":7,\"paragraphIds\":[1,2]}]}";
        TemplateEntity template = mock(TemplateEntity.class);
        when(template.getId()).thenReturn(TEMPLATE_ID);
        when(template.getTitle()).thenReturn("기본 자기소개서");
        when(template.getDocumentType()).thenReturn(TemplateDocumentType.COVER_LETTER);
        when(template.getCreatedAt()).thenReturn(createdAt);
        when(template.getStructureJson()).thenReturn(structureJson);
        when(this.templateRepository.findById(TEMPLATE_ID)).thenReturn(Optional.of(template));

        TemplateVo result = this.templateService.getTemplate(TEMPLATE_ID);

        assertThat(result.getTemplateId()).isEqualTo(TEMPLATE_ID);
        assertThat(result.getTitle()).isEqualTo("기본 자기소개서");
        assertThat(result.getDocumentType()).isEqualTo(TemplateDocumentType.COVER_LETTER);
        assertThat(result.getCreatedAt()).isEqualTo(createdAt);
        assertThat(result.getStructureJson()).isEqualTo(structureJson);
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

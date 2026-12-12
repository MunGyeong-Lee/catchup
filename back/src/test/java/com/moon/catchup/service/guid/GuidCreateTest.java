package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.domain.template.TemplateEntity;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.repository.template.TemplateRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

/** 가이드 등록 시 DB 저장 전에 적용할 검증을 확인한다. */
@ExtendWith(MockitoExtension.class)
public class GuidCreateTest {
    @Mock private GuidRepository guidRepository;
    @Mock private TemplateRepository templateRepository;
    @Mock private SourceRepository sourceRepository;
    @Mock private TemplateEntity template;
    @Mock private SourceEntity source;
    @InjectMocks private GuidServiceImpl guidService;

    /** 존재하지 않는 템플릿을 요청하면 저장하지 않는다. */
    @Test
    public void rejectsMissingTemplate() {
        when(this.templateRepository.findById(7L)).thenReturn(Optional.empty());

        this.assertFailure("RESUME", "[]", ErrorCode.TEMPLATE_NOT_FOUND, null);
    }

    /** 템플릿이 존재해도 요청 유형과 다르면 저장하지 않는다. */
    @Test
    public void rejectsDifferentTemplateType() {
        when(this.templateRepository.findById(7L)).thenReturn(Optional.of(this.template));
        when(this.template.getDocumentType()).thenReturn(TemplateDocumentType.PORTFOLIO);

        this.assertFailure("RESUME", "[]", ErrorCode.VALIDATION_FAILED, "guidType");
    }

    /** 템플릿 페이지의 누락, 중복, 범위 초과를 검증한다. */
    @ParameterizedTest
    @ValueSource(strings = {"[]", "[{\"page_number\":1,\"blocks\":[]},{\"page_number\":1,\"blocks\":[]}]",
            "[{\"page_number\":2,\"blocks\":[]}]"})
    public void rejectsInvalidPageList(String pageListJson) {
        this.prepareGridTemplate();

        this.assertFailure("RESUME", pageListJson, ErrorCode.VALIDATION_FAILED, "pageList");
    }

    /** 페이지에 속하는 블록의 누락, 중복과 다른 식별자를 거부한다. */
    @ParameterizedTest
    @ValueSource(strings = {"[]", "[{\"block_id\":3},{\"block_id\":3}]", "[{\"block_id\":4}]"})
    public void rejectsInvalidBlockList(String blockListJson) {
        this.prepareGridTemplate();

        this.assertFailure("RESUME", """
                [{"page_number":1,"blocks":%s}]
                """.formatted(blockListJson), ErrorCode.VALIDATION_FAILED, "blockList");
    }

    /** 문단의 누락, 중복과 다른 식별자를 거부한다. */
    @ParameterizedTest
    @ValueSource(strings = {"[]",
            "[{\"paragraph_id\":1,\"guidelines\":\"\"},{\"paragraph_id\":1,\"guidelines\":\"\"}]",
            "[{\"paragraph_id\":2,\"guidelines\":\"\"}]"})
    public void rejectsInvalidParagraphList(String paragraphListJson) {
        when(this.templateRepository.findById(7L)).thenReturn(Optional.of(this.template));
        when(this.template.getDocumentType()).thenReturn(TemplateDocumentType.COVER_LETTER);
        when(this.template.getStructure()).thenReturn(Map.of("pages",
                List.of(Map.of("headingId", 1, "paragraphIds", List.of(1)))));

        this.assertFailure("COVER_LETTER", """
                [{"page_number":1,"paragraphs":%s}]
                """.formatted(paragraphListJson), ErrorCode.VALIDATION_FAILED, "paragraphList");
    }

    /** 선택한 소재나 문체의 소스가 없으면 저장하지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"\"materials\":{\"source_ids\":[20]}", "\"writing_style\":{\"source_id\":20}"})
    public void rejectsMissingSource(String settingJson) {
        this.prepareGridTemplate();
        when(this.sourceRepository.findById(20L)).thenReturn(Optional.empty());

        this.assertFailure("RESUME", """
                [{"page_number":1,"blocks":[{"block_id":3,%s}]}]
                """.formatted(settingJson), ErrorCode.SOURCE_NOT_FOUND, null);
    }

    /** 문체 선택에는 문체 및 어투 유형의 소스만 허용한다. */
    @Test
    public void rejectsNonWritingStyleSource() {
        this.prepareGridTemplate();
        when(this.sourceRepository.findById(20L)).thenReturn(Optional.of(this.source));
        when(this.source.getType()).thenReturn(SourceType.TARGET_COMPANY);

        this.assertFailure("RESUME", """
                [{"page_number":1,"blocks":[{"block_id":3,"writing_style":{"source_id":20}}]}]
                """, ErrorCode.VALIDATION_FAILED, "sourceId");
    }

    /** 그리드 페이지 하나와 블록 하나를 가진 템플릿을 준비한다. */
    private void prepareGridTemplate() {
        when(this.templateRepository.findById(7L)).thenReturn(Optional.of(this.template));
        when(this.template.getDocumentType()).thenReturn(TemplateDocumentType.RESUME);
        when(this.template.getStructure()).thenReturn(Map.of("pages", List.of(
                Map.of("orientation", "PORTRAIT", "blocks", List.of(Map.of("id", 3, "type", "TEXT",
                        "placement", Map.of("row", 1, "column", 1, "columnSpan", 12, "rowSpan", 1)))))));
    }

    /**
     * 요청한 유형에 맞는 DTO로 바인딩하고 오류 코드·필드를 검증한다.
     *
     * @param guidType 가이드 유형
     * @param pageListJson 작성 설정 페이지 목록 JSON
     * @param code 예상 오류 코드
     * @param field 예상 검증 오류 필드 또는 null
     */
    private void assertFailure(String guidType, String pageListJson, ErrorCode code, String field) {
        GuidCreateRequest req = JsonMapper.shared().readValue("""
                {"guid_type":"%s","template_id":7,"title":"가이드","pages":%s}
                """.formatted(guidType, pageListJson), GuidCreateRequest.class);
        assertThatThrownBy(() -> this.guidService.create(req))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo(code);
                    if (field != null) {
                        assertThat(exception.getFieldErrors()).containsOnlyKeys(field);
                    }
                });
        verifyNoInteractions(this.guidRepository);
    }
}

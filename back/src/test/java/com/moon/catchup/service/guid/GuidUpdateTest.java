package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.guid.dto.GuidUpdateRequest;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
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

/** 저장된 가이드의 작성 위치와 선택한 소스의 수정 검증을 확인한다. */
@ExtendWith(MockitoExtension.class)
public class GuidUpdateTest {
    private static final long GUID_ID = 23L;
    private static final Map<String, Object> GRID_STRUCTURE = Map.of("pages", List.of(
            Map.of("orientation", "PORTRAIT", "blocks", List.of(Map.of("id", 3, "type", "TEXT",
                    "placement", Map.of("row", 1, "column", 1, "columnSpan", 12, "rowSpan", 1))))));

    @Mock private GuidRepository guidRepository;
    @Mock private TemplateRepository templateRepository;
    @Mock private SourceRepository sourceRepository;
    @Mock private SourceEntity source;
    @Mock private GuidVersionRecorder guidVersionRecorder;
    @InjectMocks private GuidServiceImpl guidService;

    /** 없는 가이드에는 상세 조회와 같은 오류를 반환한다. */
    @Test
    public void rejectsMissingGuide() {
        when(this.guidRepository.findById(GUID_ID)).thenReturn(Optional.empty());

        this.assertFailure(GuidType.RESUME, "[]", ErrorCode.GUID_NOT_FOUND, null);
        verifyNoInteractions(this.templateRepository, this.sourceRepository);
    }

    /** 저장 유형과 다른 요청을 작성 설정 검증 전에 거부한다. */
    @Test
    public void rejectsDifferentGuideType() {
        this.prepareStoredGridGuide();

        this.assertFailure(GuidType.PORTFOLIO, "[]", ErrorCode.VALIDATION_FAILED, "guidType");
        verifyNoInteractions(this.templateRepository, this.sourceRepository);
    }

    /** 원본을 조회하지 않고 저장된 복사본의 블록에 작성 설정을 반영한다. */
    @Test
    public void updatesGuideWithoutLookingUpOriginalTemplate() {
        GuidEntity guid = this.prepareStoredGridGuide();
        GuidUpdateRequest req = JsonMapper.shared().readValue("""
                {"guid_type":"RESUME","title":"수정한 제목","pages":[
                  {"page_number":1,"blocks":[{"block_id":3,"example":"수정한 예시"}]}]}
                """, GuidUpdateRequest.class);

        when(this.guidVersionRecorder.edit(eq(guid), any(Runnable.class))).thenAnswer(call -> {
            call.getArgument(1, Runnable.class).run();
            return guid.getUpdatedAt();
        });
        this.guidService.update(GUID_ID, req);

        assertThat(guid.getTitle()).isEqualTo("수정한 제목");
        assertThat(guid.getContent()).containsEntry("templateStructure", GRID_STRUCTURE)
                .containsEntry("pages", List.of(Map.of("pageNumber", 1,
                        "blocks", List.of(Map.of("blockId", 3, "example", "수정한 예시")))));
        verifyNoInteractions(this.templateRepository, this.sourceRepository);
    }

    /** 복사본의 페이지 번호 누락, 중복과 범위 초과를 거부한다. */
    @ParameterizedTest
    @ValueSource(strings = {"[]", "[{\"page_number\":1,\"blocks\":[]},{\"page_number\":1,\"blocks\":[]}]",
            "[{\"page_number\":2,\"blocks\":[]}]"})
    public void rejectsInvalidPages(String pageListJson) {
        this.prepareStoredGridGuide();

        this.assertFailure(GuidType.RESUME, pageListJson, ErrorCode.VALIDATION_FAILED, "pageList");
    }

    /** 페이지에 속한 블록의 누락, 중복과 다른 식별자를 거부한다. */
    @ParameterizedTest
    @ValueSource(strings = {"[]", "[{\"block_id\":3},{\"block_id\":3}]", "[{\"block_id\":4}]"})
    public void rejectsInvalidBlocks(String blockListJson) {
        this.prepareStoredGridGuide();

        this.assertFailure(GuidType.RESUME, """
                [{"page_number":1,"blocks":%s}]
                """.formatted(blockListJson), ErrorCode.VALIDATION_FAILED, "blockList");
    }

    /** 문단의 누락, 중복과 다른 식별자를 거부한다. */
    @ParameterizedTest
    @ValueSource(strings = {"[]", "[{\"paragraph_id\":5,\"guidelines\":\"\"},{\"paragraph_id\":5,\"guidelines\":\"\"}]",
            "[{\"paragraph_id\":8,\"guidelines\":\"\"}]"})
    public void rejectsInvalidParagraphs(String paragraphListJson) {
        Map<String, Object> structure = Map.of("pages", List.of(Map.of("headingId", 1, "paragraphIds", List.of(5))));
        GuidEntity guid = new GuidEntity(GuidType.COVER_LETTER, "기존 제목", Map.of(
                "templateStructure", structure,
                "pages", List.of(Map.of("pageNumber", 1, "paragraphs",
                        List.of(Map.of("paragraphId", 5, "guidelines", ""))))));
        when(this.guidRepository.findById(GUID_ID)).thenReturn(Optional.of(guid));

        this.assertFailure(GuidType.COVER_LETTER, """
                [{"page_number":1,"paragraphs":%s}]
                """.formatted(paragraphListJson), ErrorCode.VALIDATION_FAILED, "paragraphList");
    }

    /** 소재나 문체로 선택한 소스가 없으면 수정을 거부한다. */
    @ParameterizedTest
    @ValueSource(strings = {"\"materials\":{\"source_ids\":[20]}", "\"writing_style\":{\"source_id\":20}"})
    public void rejectsMissingSources(String settingJson) {
        this.prepareStoredGridGuide();
        when(this.sourceRepository.findById(20L)).thenReturn(Optional.empty());

        this.assertFailure(GuidType.RESUME, """
                [{"page_number":1,"blocks":[{"block_id":3,%s}]}]
                """.formatted(settingJson), ErrorCode.SOURCE_NOT_FOUND, null);
    }

    /** 문체에는 문체 및 어투 유형의 소스만 허용한다. */
    @Test
    public void rejectsNonWritingStyleSource() {
        this.prepareStoredGridGuide();
        when(this.sourceRepository.findById(20L)).thenReturn(Optional.of(this.source));
        when(this.source.getType()).thenReturn(SourceType.TARGET_COMPANY);

        this.assertFailure(GuidType.RESUME, """
                [{"page_number":1,"blocks":[{"block_id":3,"writing_style":{"source_id":20}}]}]
                """, ErrorCode.VALIDATION_FAILED, "sourceId");
    }

    /**
     * 템플릿 복사본을 가진 그리드 가이드를 준비한다.
     *
     * @return 저장된 그리드 가이드
     */
    private GuidEntity prepareStoredGridGuide() {
        GuidEntity guid = new GuidEntity(GuidType.RESUME, "기존 제목", Map.of(
                "templateStructure", GRID_STRUCTURE,
                "pages", List.of(Map.of("pageNumber", 1, "blocks", List.of(Map.of("blockId", 3))))));
        when(this.guidRepository.findById(GUID_ID)).thenReturn(Optional.of(guid));
        return guid;
    }

    /**
     * 수정 요청을 바인딩하고 서비스의 오류 코드와 검증 필드를 확인한다.
     *
     * @param guidType 가이드 유형
     * @param pageListJson 요청 페이지 목록 JSON
     * @param code 예상 오류 코드
     * @param field 예상 검증 필드 또는 null
     */
    private void assertFailure(GuidType guidType, String pageListJson, ErrorCode code, String field) {
        GuidUpdateRequest req = JsonMapper.shared().readValue("""
                {"guid_type":"%s","title":"수정한 제목","pages":%s}
                """.formatted(guidType.name(), pageListJson), GuidUpdateRequest.class);
        assertThatThrownBy(() -> this.guidService.update(GUID_ID, req))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo(code);
                    if (field != null) {
                        assertThat(exception.getFieldErrors()).containsOnlyKeys(field);
                    }
                });
    }
}

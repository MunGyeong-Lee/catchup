package com.moon.catchup.controller.guid.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Set;

import com.moon.catchup.domain.guid.GuidType;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.exc.InvalidTypeIdException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;

/** 가이드 수정 요청의 유형 선택과 등록에서 재사용하는 작성 설정 제약을 검증한다. */
public class GuidUpdateRequestTest {
    private static final ValidatorFactory VALIDATOR_FACTORY = Validation.buildDefaultValidatorFactory();
    private final JsonMapper jsonMapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    /** 요청 검증에 사용한 팩터리를 닫는다. */
    @AfterAll
    public static void closeValidatorFactory() {
        VALIDATOR_FACTORY.close();
    }

    /** 그리드형 세 유형의 작성 설정을 바인딩하고 비어 있는 선택 입력을 허용한다. */
    @ParameterizedTest
    @ValueSource(strings = {"RESUME", "CAREER_DESCRIPTION", "PORTFOLIO"})
    public void bindsGridSettings(String guidType) {
        GuidUpdateRequest request = this.readRequest("""
                {
                    "guid_type":"%s", "title":"수정한 제목",
                    "pages":[{"page_number":1,"blocks":[
                        {"block_id":3,"materials":{"source_ids":[],"direct_input":""},
                         "writing_style":{},"example":""}
                    ]}]
                }
                """.formatted(guidType));

        assertThat(request).isInstanceOf(GridGuidUpdateRequest.class);
        assertThat(request.getGuidType()).isEqualTo(GuidType.valueOf(guidType));
        assertThat(request.getTitle()).isEqualTo("수정한 제목");
        assertThat(this.validate(request)).isEmpty();
        GridGuidPageRequest page = ((GridGuidUpdateRequest) request).getPageList().getFirst();
        assertThat(page.getPageNumber()).isEqualTo(1);
        GuidBlockRequest block = page.getBlockList().getFirst();
        assertThat(block.getBlockId()).isEqualTo(3);
        assertThat(block.getMaterials().getSourceIds()).isEmpty();
        assertThat(block.getMaterials().getDirectInput()).isEmpty();
        assertThat(block.getWritingStyle().getSourceId()).isNull();
        assertThat(block.getExample()).isEmpty();
    }

    /** 자기소개서의 문항별 설정과 빈 문단 지침을 바인딩한다. */
    @Test
    public void bindsCoverLetterSettings() {
        GuidUpdateRequest request = this.readRequest("""
                {
                    "guid_type":"COVER_LETTER", "title":"수정한 자기소개서",
                    "pages":[{"page_number":1,"question":"","guidelines":"",
                               "paragraphs":[{"paragraph_id":7,"guidelines":""}]}]
                }
                """);

        assertThat(request).isInstanceOf(CoverLetterGuidUpdateRequest.class);
        assertThat(request.getGuidType()).isEqualTo(GuidType.COVER_LETTER);
        assertThat(this.validate(request)).isEmpty();
        CoverLetterPageRequest page = ((CoverLetterGuidUpdateRequest) request).getPageList().getFirst();
        assertThat(page.getQuestion()).isEmpty();
        assertThat(page.getGuidelines()).isEmpty();
        assertThat(page.getMaterials()).isNull();
        assertThat(page.getParagraphList().getFirst().getParagraphId()).isEqualTo(7);
        assertThat(page.getParagraphList().getFirst().getGuidelines()).isEmpty();
    }

    /** 누락되거나 지원하지 않는 유형으로는 수정 요청을 바인딩할 수 없다. */
    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"guid_type\":\"UNKNOWN\"}", "{\"guid_type\":3}", "{\"guid_type\":null}"})
    public void rejectsInvalidGuideTypes(String payload) {
        assertThatThrownBy(() -> this.readRequest(payload)).isInstanceOf(InvalidTypeIdException.class);
    }

    /** 수정 범위 밖의 키와 다른 유형의 작성 설정은 바인딩에서 거절한다. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "\"template_id\":1 | template_id",
            "\"edit_version\":0 | edit_version",
            "\"structure_version\":1 | structure_version",
            "\"editVersion\":0 | editVersion",
            "\"structureVersion\":1 | structureVersion",
            "\"content\":{} | content",
            "\"pages\":[{\"page_number\":1,\"orientation\":\"PORTRAIT\",\"blocks\":[]}] | orientation",
            "\"pages\":[{\"page_number\":1,\"paragraphs\":[]}] | paragraphs",
            "\"pages\":[{\"page_number\":1,\"blocks\":[{\"block_id\":3,\"placement\":{}}]}] | placement",
            "\"pages\":[{\"page_number\":1,\"blocks\":[{\"block_id\":3,\"cells\":[]}]}] | cells",
            "\"pages\":[{\"page_number\":1,\"blocks\":[{\"block_id\":3,\"image_id\":1}]}] | image_id"
    })
    public void rejectsUnsupportedProperties(String settings, String property) {
        assertThatThrownBy(() -> this.readRequest("""
                {"guid_type":"RESUME","title":"제목",%s}
                """.formatted(settings)))
                .isInstanceOf(UnrecognizedPropertyException.class)
                .hasMessageContaining(property);
    }

    /** 두 레이아웃에서 제목과 페이지 입력은 필수이며 공백 제목은 허용하지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"RESUME", "COVER_LETTER"})
    public void requiresTitleAndPages(String guidType) {
        this.assertInvalidField("""
                {"guid_type":"%s","pages":[]}
                """.formatted(guidType), "title");
        this.assertInvalidField("""
                {"guid_type":"%s","title":"   ","pages":[]}
                """.formatted(guidType), "title");
        this.assertInvalidField("""
                {"guid_type":"%s","title":"제목"}
                """.formatted(guidType), "pageList");
        this.assertInvalidField("""
                {"guid_type":"%s","title":"제목","pages":[null]}
                """.formatted(guidType), "pageList[0].<list element>");
    }

    /** 페이지와 블록, 문단, 소재 및 문체 설정의 기존 제약을 재귀적으로 적용한다. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "RESUME | {\"blocks\":[]} | pageList[0].pageNumber",
            "RESUME | {\"page_number\":1} | pageList[0].blockList",
            "RESUME | {\"page_number\":1,\"blocks\":[{}]} | pageList[0].blockList[0].blockId",
            "RESUME | {\"page_number\":1,\"blocks\":[{\"block_id\":1,\"materials\":{\"source_ids\":[0]}}]} | pageList[0].blockList[0].materials.sourceIds[0].<list element>",
            "RESUME | {\"page_number\":1,\"blocks\":[{\"block_id\":1,\"writing_style\":{\"source_id\":0}}]} | pageList[0].blockList[0].writingStyle.sourceId",
            "COVER_LETTER | {\"page_number\":0,\"paragraphs\":[]} | pageList[0].pageNumber",
            "COVER_LETTER | {\"page_number\":1} | pageList[0].paragraphList",
            "COVER_LETTER | {\"page_number\":1,\"paragraphs\":[{\"guidelines\":\"\"}]} | pageList[0].paragraphList[0].paragraphId",
            "COVER_LETTER | {\"page_number\":1,\"paragraphs\":[{\"paragraph_id\":1}]} | pageList[0].paragraphList[0].guidelines",
            "COVER_LETTER | {\"page_number\":1,\"paragraphs\":[],\"materials\":{\"source_ids\":[null]}} | pageList[0].materials.sourceIds[0].<list element>"
    })
    public void validatesNestedSettings(String guidType, String page, String field) {
        this.assertInvalidField("""
                {"guid_type":"%s","title":"제목","pages":[%s]}
                """.formatted(guidType, page), field);
    }

    /** JSON 요청을 수정 DTO로 바인딩한다. */
    private GuidUpdateRequest readRequest(String payload) {
        return this.jsonMapper.readValue(payload, GuidUpdateRequest.class);
    }

    /** 수정 DTO의 필드 제약을 검증한다. */
    private Set<ConstraintViolation<GuidUpdateRequest>> validate(GuidUpdateRequest request) {
        return VALIDATOR_FACTORY.getValidator().validate(request);
    }

    /** 지정한 필드에서 제약 위반이 발생했는지 확인한다. */
    private void assertInvalidField(String payload, String field) {
        assertThat(this.validate(this.readRequest(payload)))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly(field);
    }

    /** 그리드와 자기소개서의 본문을 유형별 DTO로 읽고 시간 정밀도와 공백을 보존한다. */
    @ParameterizedTest
    @CsvSource({"RESUME,block_id", "CAREER_DESCRIPTION,block_id", "PORTFOLIO,block_id",
            "COVER_LETTER,paragraph_id"})
    public void bindsBatchBodies(String guidType, String targetKey) {
        GuidBodiesUpdateRequest request = this.readBatchRequest(guidType, """
                "expected_updated_at":"2026-11-22T10:00:00.123456Z",
                "bodies":[{"page_number":1,"%s":3,"content":"  "}]
                """.formatted(targetKey));
        assertThat(request.getGuidType()).isEqualTo(GuidType.valueOf(guidType));
        assertThat(request.getExpectedUpdatedAt()).isEqualTo(Instant.parse("2026-11-22T10:00:00.123456Z"));
        assertThat(VALIDATOR_FACTORY.getValidator().validate(request)).isEmpty();
        String content = switch (request) {
            case GridGuidBodiesUpdateRequest grid -> grid.getBodyList().getFirst().getContent();
            case CoverLetterGuidBodiesUpdateRequest cover -> cover.getBodyList().getFirst().getContent();
        };
        assertThat(content).isEqualTo("  ");
    }

    /** 두 레이아웃에서 시간, 본문 목록과 각 항목의 필수값을 검사한다. */
    @ParameterizedTest
    @ValueSource(strings = {"RESUME", "COVER_LETTER"})
    public void requiresBatchFields(String guidType) {
        GuidBodiesUpdateRequest emptyBatch = this.readBatchRequest(guidType, "\"bodies\":[]");
        assertThat(VALIDATOR_FACTORY.getValidator().validate(emptyBatch))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactlyInAnyOrder("expectedUpdatedAt", "bodyList");
        GuidBodiesUpdateRequest invalidItems = this.readBatchRequest(guidType, """
                "expected_updated_at":"2026-11-22T10:00:00Z","bodies":[null,{}]
                """);
        String targetField = guidType.equals("COVER_LETTER") ? "paragraphId" : "blockId";
        assertThat(VALIDATOR_FACTORY.getValidator().validate(invalidItems))
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactlyInAnyOrder("bodyList[0].<list element>", "bodyList[1].pageNumber",
                        "bodyList[1].content", "bodyList[1]." + targetField);
    }

    /** 숫자 타임스탬프와 문자열로 자동 변환될 수 있는 본문을 거절한다. */
    @ParameterizedTest
    @ValueSource(strings = {
            "\"expected_updated_at\":42",
            "\"expected_updated_at\":\"2026-11-22\"",
            "\"bodies\":[{\"page_number\":1,\"block_id\":3,\"content\":42}]"
    })
    public void rejectsInvalidBatchFieldTypes(String fields) {
        assertThatThrownBy(() -> this.readBatchRequest("RESUME", fields))
                .isInstanceOf(MismatchedInputException.class);
    }

    /** 그리드의 문단 키와 자기소개서의 블록 키를 거절한다. */
    @ParameterizedTest
    @CsvSource({"RESUME,paragraph_id", "COVER_LETTER,block_id"})
    public void rejectsOtherLayoutBatchTarget(String guidType, String targetKey) {
        assertThatThrownBy(() -> this.readBatchRequest(guidType, """
                "bodies":[{"page_number":1,"%s":3,"content":""}]
                """.formatted(targetKey)))
                .isInstanceOf(UnrecognizedPropertyException.class)
                .hasMessageContaining(targetKey);
    }

    /** 유형과 필드를 본문 일괄 저장 DTO로 바인딩한다. */
    private GuidBodiesUpdateRequest readBatchRequest(String guidType, String fields) {
        return this.jsonMapper.readValue("""
                {"guid_type":"%s",%s}
                """.formatted(guidType, fields), GuidBodiesUpdateRequest.class);
    }
}

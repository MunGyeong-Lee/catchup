package com.moon.catchup.controller.template;

import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.template.dto.BlockCapacityRequest;
import com.moon.catchup.controller.template.dto.BlockCapacityResponse;
import com.moon.catchup.controller.template.dto.ReferenceTemplateRequest;
import com.moon.catchup.controller.template.dto.ReferenceTemplateResponse;
import com.moon.catchup.controller.template.dto.TemplateCreateRequest;
import com.moon.catchup.controller.template.dto.TemplateCreateResponse;
import com.moon.catchup.controller.template.dto.TemplateListResponse;
import com.moon.catchup.controller.template.dto.TemplateResponse;
import com.moon.catchup.controller.template.dto.TemplateUpdateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Getter;

/** 템플릿 등록, 수정, 삭제와 목록·상세 조회 API의 요청과 응답을 문서화한다. */
@Tag(name = "Templates")
public interface TemplateDocs {
    /** 레퍼런스 기반 템플릿 제안
     * @param req 본인 자료와 유형, 지침
     * @return 추천 순서의 유형, 빈 편집 구조와 전체 작성 조건 */
    @Operation(summary = "레퍼런스 기반 템플릿 제안", description = "범위별 분석 편집본을 우선한다. "
            + "저장이나 자동 재시도 없이 1~10쪽, 쪽당 1~12개 빈 블록과 서식을 제안한다. "
            + "global을 writing_settings.global로 저장하면 자료명과 분석 사본 없이 연결한다.")
    @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = SuggestionEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "자료 접근 불가, 분석 미완료 또는 중복")
    @ApiResponse(responseCode = "404", description = "ChatGPT 미연결")
    @ApiResponse(responseCode = "429", description = "ChatGPT 사용 한도 도달")
    @ApiResponse(responseCode = "502", description = "허용되지 않은 구조 또는 서식")
    public ResponseVo suggest(ReferenceTemplateRequest req);

    /** 제안 응답의 OpenAPI 구조다. */
    @Getter
    public static final class SuggestionEnvelope {
        private ReferenceTemplateResponse response;
    }

    /**
     * 블록 작성 분량 확인
     * @param req 블록 치수와 현재 콘텐츠, 공통 서식
     * @return 실제 초과 여부와 작성 권장량
     */
    @Operation(summary = "블록 작성 분량 확인", description = "Noto Sans KR과 출력 서식으로 고정 콘텐츠를 제외하고 "
            + "권장량을 배분합니다. 권장량과 실제 경계 초과는 별개이며 이 요청은 데이터를 저장하지 않습니다.")
    @ApiResponse(responseCode = "200", description = "권장량과 초과 줄 수",
            content = @Content(schema = @Schema(implementation = CapacityEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "잘못된 치수, 서식 또는 작성 영역")
    public ResponseVo getBlockCapacity(BlockCapacityRequest req);

    /** 분량 조회에 사용하는 정상 응답의 OpenAPI 구조다. */
    @Getter
    public static final class CapacityEnvelope {
        @Schema(types = "null")
        private String error;
        @Schema(name = "error_message", types = "null")
        private String errorMessage;
        @Schema(description = "측정 결과")
        private BlockCapacityResponse response;
    }

    /**
     * 템플릿 목록 조회의 페이지 입력과 응답을 문서화한다.
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 페이지당 항목 수
     * @return 템플릿 목록 페이지를 담은 공통 응답
     */
    @Operation(summary = "템플릿 목록 조회",
            description = "최근 등록순으로 조회합니다. 등록 시각이 같으면 템플릿 ID 내림차순입니다. "
                    + "조회 결과가 없거나 마지막 페이지를 넘으면 빈 items 배열과 페이지 정보를 반환합니다.")
    @ApiResponse(responseCode = "200", description = "템플릿 목록 페이지",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = TemplatePageEnvelope.class)))
    @ApiResponse(responseCode = "400",
            description = "페이지 입력을 정수로 변환할 수 없으면 INVALID_REQUEST, "
                    + "허용 범위를 벗어나면 VALIDATION_FAILED와 field_errors를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo list(
            @Parameter(description = "1부터 시작하는 페이지 번호",
                    schema = @Schema(type = "integer", format = "int32", defaultValue = "1", minimum = "1"))
            int pageNumber,
            @Parameter(description = "페이지당 항목 수",
                    schema = @Schema(type = "integer", format = "int32", defaultValue = "20",
                            minimum = "1", maximum = "100"))
            int pageSize);

    /**
     * 템플릿 상세 조회의 입력과 응답을 문서화한다.
     *
     * @param templateId 조회할 템플릿 식별자
     * @return 문서 유형별 편집 구조를 담은 공통 응답
     */
    @Operation(summary = "템플릿 상세 조회",
            description = "저장된 편집 구조와 선택 설정 writing_settings를 반환합니다. "
                    + "defaults는 범위별 설정, copies는 최신 분석이며 삭제 또는 유형 변경으로 제외한 이름은 detached로 제공합니다.")
    @ApiResponse(responseCode = "200", description = "문서 유형별 템플릿 상세",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = TemplateDetailEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "식별자를 정수로 변환할 수 없으면 INVALID_REQUEST를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "템플릿이 없으면 TEMPLATE_NOT_FOUND를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo getTemplate(@Parameter(description = "템플릿 식별자") long templateId);

    /**
     * 문서 유형에 맞는 템플릿을 등록하는 요청을 문서화한다.
     *
     * @param req 문서 유형, 제목과 편집 구조
     * @return 등록 식별자를 담은 공통 응답
     */
    @Operation(summary = "템플릿 등록",
            description = "이력서, 포트폴리오, 경력기술서는 그리드형이고 자기소개서는 문단형입니다. "
                    + "writing_settings의 global과 b{블록 ID}, p{소제목 ID}_{문단 번호}에 rules, tone, length, ai, "
                    + "references를 선택해 보냅니다. 레퍼런스는 소유한 REFERENCE ID만 중복 없이 허용합니다. "
                    + "그리드형은 12열이며 행과 열은 1부터 시작합니다. 방향을 생략하면 세로이며 row_span을 생략하면 한 행을 차지합니다. "
                    + "그리드 페이지는 선택적으로 design을 보내 여백, 배경, 블록 ID별 좌표와 서식을 저장합니다. "
                    + "블록 좌표는 여백 안쪽 기준 mm이며 겹칠 수 있습니다. 배경은 장당 최대 5 MiB, 2천만 픽셀의 PNG·JPEG data URL입니다. "
                    + "편집 구조는 Jackson 기본 타입 변환을 적용합니다. 예를 들어 정수 필드의 소수 부분을 제거하고, "
                    + "숫자로 보낸 블록 제목은 문자열로 저장합니다. 방향과 블록 유형은 문자열 코드를 사용합니다. "
                    + "문단형은 한 페이지에 한 문항을 두고 문단 번호를 각 문항에서 1부터 연속으로 보냅니다.",
            requestBody = @RequestBody(required = true, content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = TemplateCreateRequest.class),
                    examples = {
                            @ExampleObject(name = "GRID", value = """
                                    {
                                      "document_type": "RESUME",
                                      "title": "기본 이력서",
                                      "structure": {"pages": [
                                        {"orientation": "PORTRAIT", "blocks": [
                                          {"id": 1, "type": "TEXT", "title": "경력",
                                           "placement": {"row": 1, "column": 1, "column_span": 12, "row_span": 2}}
                                        ]}
                                      ]}
                                    }
                                    """),
                            @ExampleObject(name = "PARAGRAPH", value = """
                                    {
                                      "document_type": "COVER_LETTER",
                                      "title": "기본 자기소개서",
                                      "structure": {"pages": [
                                        {"heading_id": 1, "paragraph_ids": [1, 2]},
                                        {"heading_id": 2, "paragraph_ids": [1]}
                                      ]}
                                    }
                                    """)
                    })))
    @ApiResponse(responseCode = "201", description = "등록한 템플릿 식별자",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = TemplateCreateEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "정의되지 않은 JSON 키가 있거나 요청 값 또는 구조를 해석할 수 없으면 INVALID_REQUEST, "
            + "필수값 및 구조 검증에 실패하면 VALIDATION_FAILED와 field_errors를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo create(TemplateCreateRequest req);

    /**
     * 저장된 템플릿의 제목과 전체 편집 구조를 교체하는 요청을 문서화한다.
     *
     * @param templateId 수정할 템플릿 식별자
     * @param req 문서 유형과 교체할 제목 및 전체 편집 구조
     * @return 응답 데이터가 없는 공통 성공 응답
     */
    @Operation(summary = "템플릿 수정",
            description = "기존 제목과 전체 편집 구조를 요청에 담은 내용으로 교체합니다. "
                    + "writing_settings는 생략하면 유지하고 빈 객체를 보내면 초기화합니다. 기존 문서 사본에는 영향이 없습니다. "
                    + "document_type은 저장된 문서 유형과 일치해야 합니다. "
                    + "이력서, 포트폴리오, 경력기술서는 그리드형, 자기소개서는 문단형 구조를 사용합니다. "
                    + "전체 교체이므로 기존 자유 배치를 유지하려면 각 페이지의 design도 함께 보냅니다. "
                    + "수정 결과는 상세 조회에서 확인할 수 있습니다.",
            requestBody = @RequestBody(required = true, content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = TemplateUpdateRequest.class))))
    @ApiResponse(responseCode = "200", description = "템플릿 수정 완료. 응답 데이터는 null입니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class),
                    examples = @ExampleObject(name = "SUCCESS",
                            value = "{\"error\":null,\"error_message\":null,\"response\":null}")))
    @ApiResponse(responseCode = "400",
            description = "식별자 또는 JSON 형식이 유효하지 않거나 정의되지 않은 JSON 키가 있으면 INVALID_REQUEST, "
                    + "필수값, 문서 유형 또는 편집 구조 규칙에 어긋나면 VALIDATION_FAILED와 field_errors를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "템플릿이 없으면 TEMPLATE_NOT_FOUND를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo updateTemplate(@Parameter(description = "템플릿 식별자") long templateId,
                                     TemplateUpdateRequest req);

    /**
     * 저장된 템플릿을 삭제하는 요청을 문서화한다.
     *
     * @param templateId 삭제할 템플릿 식별자
     * @return 응답 데이터가 없는 공통 성공 응답
     */
    @Operation(summary = "템플릿 삭제", description = "식별자에 해당하는 템플릿을 삭제합니다.")
    @ApiResponse(responseCode = "200", description = "템플릿 삭제 완료. 응답 데이터는 null입니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class),
                    examples = @ExampleObject(name = "SUCCESS",
                            value = "{\"error\":null,\"error_message\":null,\"response\":null}")))
    @ApiResponse(responseCode = "400", description = "식별자를 정수로 변환할 수 없으면 INVALID_REQUEST를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "템플릿이 없거나 이미 삭제했으면 TEMPLATE_NOT_FOUND를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo deleteTemplate(@Parameter(description = "템플릿 식별자") long templateId);

    /** OpenAPI에 표시할 정상 목록 조회 응답의 구조다. */
    @Getter
    public static final class TemplatePageEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private PageResponse<TemplateListResponse> response;
    }

    /** OpenAPI에 표시할 정상 상세 조회 응답의 구조다. */
    @Getter
    public static final class TemplateDetailEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private TemplateResponse response;
    }

    /** OpenAPI에 표시할 정상 등록 응답의 구조다. */
    @Getter
    public static final class TemplateCreateEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private TemplateCreateResponse response;
    }
}

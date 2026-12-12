package com.moon.catchup.controller.guid;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.controller.guid.dto.GuidCreateResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Getter;

/** 가이드 등록 API의 요청과 응답을 문서화한다. */
@Tag(name = "Guides")
public interface GuidDocs {
    /**
     * 유형별 가이드 등록 요청과 성공·실패 응답을 문서화한다.
     *
     * @param req 가이드 유형, 선택한 템플릿과 페이지별 작성 설정
     * @return 등록한 가이드 식별자를 담은 공통 응답
     */
    @Operation(summary = "가이드 등록",
            description = "선택한 템플릿의 구조와 작성 설정을 작성 중 가이드로 저장합니다. "
                    + "모든 페이지와 각 페이지의 블록 또는 문단을 한 번씩 보내야 하며, "
                    + "작성 순서는 템플릿 순서를 따릅니다. 자기소개서의 문단별 guidelines는 빈 문자열을 허용합니다. "
                    + "기존 소재와 문체는 소스 식별자로 연결하며 문체에는 문체 및 어투 유형만 선택할 수 있습니다.",
            requestBody = @RequestBody(required = true, content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = GuidCreateRequest.class),
                    examples = {
                            @ExampleObject(name = "GRID", value = """
                                    {
                                      "guid_type": "RESUME",
                                      "template_id": 42,
                                      "title": "이력서 가이드",
                                      "pages": [{"page_number": 1, "blocks": [
                                        {"block_id": 1, "materials": {"direct_input": "정산 배치 개선 경험"},
                                         "writing_style": {"direct_input": "결과를 먼저 제시"},
                                         "example": "정산 배치 처리 시간을 40% 단축했습니다."}
                                      ]}]
                                    }
                                    """),
                            @ExampleObject(name = "COVER_LETTER", value = """
                                    {
                                      "guid_type": "COVER_LETTER",
                                      "template_id": 57,
                                      "title": "자기소개서 가이드",
                                      "pages": [{"page_number": 1, "question": "지원 동기는 무엇인가요?",
                                        "materials": {"direct_input": "결제 시스템을 개선한 경험"},
                                        "guidelines": "700자 이내",
                                        "paragraphs": [{"paragraph_id": 1, "guidelines": ""},
                                                       {"paragraph_id": 2, "guidelines": "기여한 점을 구체적으로 설명"}]}]
                                    }
                                    """)
                    })))
    @ApiResponse(responseCode = "201", description = "등록한 가이드 식별자",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = GuidCreateEnvelope.class)))
    @ApiResponse(responseCode = "400",
            description = "요청 JSON, 가이드 유형 또는 필드 구조를 해석할 수 없으면 INVALID_REQUEST, "
                    + "필수값 또는 템플릿·작성 설정 규칙을 위반하면 VALIDATION_FAILED와 field_errors를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404",
            description = "템플릿이 없으면 TEMPLATE_NOT_FOUND, 선택한 소스가 없으면 SOURCE_NOT_FOUND를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo create(GuidCreateRequest req);

    /** OpenAPI에 표시할 정상 등록 응답의 구조다. */
    @Getter
    public static final class GuidCreateEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private GuidCreateResponse response;
    }
}

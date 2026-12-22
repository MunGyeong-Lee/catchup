package com.moon.catchup.controller.guid;

import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.GuidBodiesUpdateRequest;
import com.moon.catchup.controller.guid.dto.GuidBodiesUpdateResponse;
import com.moon.catchup.controller.guid.dto.GuidBodyUpdateRequest;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.controller.guid.dto.GuidCreateResponse;
import com.moon.catchup.controller.guid.dto.GuidDesignRequest;
import com.moon.catchup.controller.guid.dto.GuidDetailsResponse;
import com.moon.catchup.controller.guid.dto.GuidListResponse;
import com.moon.catchup.controller.guid.dto.GuidUpdateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Getter;

/** 가이드 등록, 목록·상세 조회, 수정과 삭제 API의 요청과 응답을 문서화한다. */
@Tag(name = "Guides")
public interface GuidDocs {
    /**
     * 가이드 디자인과 본문 일괄 저장
     * @param documentId 가이드 식별자
     * @param req 수정 기준 시각과 페이지별 디자인 및 본문
     * @return 저장 후 수정 시각
     */
    @Operation(summary = "가이드 디자인과 본문 일괄 저장", description = "기존 블록 식별자와 템플릿 원본을 유지하고 "
            + "이 가이드의 페이지 배치 및 서식과 지정한 본문만 한 트랜잭션에서 변경합니다.")
    @ApiResponse(responseCode = "200", description = "저장된 수정 시각",
            content = @Content(schema = @Schema(implementation = GuidBodiesUpdateEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "잘못된 디자인이나 대상")
    @ApiResponse(responseCode = "404", description = "가이드 없음")
    @ApiResponse(responseCode = "409", description = "GUID_BODY_CONFLICT 수정 시각 불일치")
    public ResponseVo updateDesign(long documentId, GuidDesignRequest req);

    /**
     * 단일 대상 본문 저장의 요청과 성공·실패 응답을 문서화한다.
     *
     * @param documentId 저장된 가이드 식별자
     * @param req 페이지 번호, 대상 식별자와 본문
     * @return 응답 데이터가 없는 공통 성공 응답
     */
    @Operation(summary = "가이드 본문 저장",
            description = "page_number와 함께 그리드형의 block_id 또는 자기소개서의 paragraph_id 중 "
                    + "가이드 유형에 맞는 키 하나를 지정합니다. content는 필수 문자열이며 빈 문자열과 공백을 "
                    + "그대로 저장합니다. 다른 대상의 본문과 작성 설정을 보존합니다. "
                    + "수정 버전 없이 순서대로 저장에 성공하면 마지막 값을 적용합니다.",
            requestBody = @RequestBody(required = true, content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = GuidBodyUpdateRequest.class),
                    examples = {
                            @ExampleObject(name = "GRID", value = """
                                    {"page_number":1,"block_id":2,"content":"  편집한 본문  "}
                                    """),
                            @ExampleObject(name = "COVER_LETTER", value = """
                                    {"page_number":1,"paragraph_id":2,"content":""}
                                    """)
                    })))
    @ApiResponse(responseCode = "200", description = "본문 저장 성공",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class),
                    examples = @ExampleObject(value = """
                            {"error":null,"error_message":null,"response":null}
                            """)))
    @ApiResponse(responseCode = "400",
            description = "요청 형식이 잘못되면 INVALID_REQUEST, 필수값, 대상 키의 개수·유형 또는 "
                    + "저장된 템플릿 복사본의 본문 위치가 유효하지 않으면 VALIDATION_FAILED를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "가이드가 없거나 삭제가 먼저 확정되면 GUID_NOT_FOUND를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "409", description = "동시 저장의 낙관적 잠금 충돌은 GUID_BODY_CONFLICT를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo updateBody(@Parameter(description = "등록 응답의 guid_id", required = true,
            schema = @Schema(type = "integer", format = "int64")) long documentId, GuidBodyUpdateRequest req);

    /**
     * 본문 일괄 저장의 요청과 성공·실패 응답을 문서화한다.
     *
     * @param documentId 저장된 가이드 식별자
     * @param req 가이드 유형, 예상 수정 시각과 저장할 본문 목록
     * @return 저장된 수정 시각을 담은 공통 성공 응답
     */
    @Operation(summary = "가이드 본문 일괄 저장",
            description = "상세 조회의 updated_at을 정밀도 그대로 expected_updated_at에 전달합니다. "
                    + "모든 대상이 유효할 때 하나의 트랜잭션에서 지정한 본문만 저장합니다. "
                    + "같은 페이지와 대상의 조합은 한 번만 지정할 수 있습니다. "
                    + "빈 문자열과 공백을 그대로 저장하며, 값이 같으면 수정 시각을 유지합니다.",
            requestBody = @RequestBody(required = true, content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = GuidBodiesUpdateRequest.class),
                    examples = {
                            @ExampleObject(name = "GRID", value = """
                                    {"guid_type":"RESUME","expected_updated_at":"2026-11-22T10:00:00.123456Z",
                                     "bodies":[{"page_number":1,"block_id":2,"content":"  편집한 본문  "}]}
                                    """),
                            @ExampleObject(name = "COVER_LETTER", value = """
                                    {"guid_type":"COVER_LETTER","expected_updated_at":"2026-11-22T10:00:00.123456Z",
                                     "bodies":[{"page_number":2,"paragraph_id":1,"content":""}]}
                                    """)
                    })))
    @ApiResponse(responseCode = "200", description = "본문 저장 성공과 저장 버전의 updated_at",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = GuidBodiesUpdateEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "잘못된 JSON이나 항목 형식은 INVALID_REQUEST, "
            + "필수값 누락, 유형 불일치, 유효하지 않거나 중복된 대상은 VALIDATION_FAILED를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "가이드가 없거나 삭제가 먼저 확정되면 GUID_NOT_FOUND를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "409", description = "수정 시각 불일치나 동시 저장 충돌은 GUID_BODY_CONFLICT를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo updateBodies(@Parameter(description = "등록 응답의 guid_id", required = true,
            schema = @Schema(type = "integer", format = "int64")) long documentId, GuidBodiesUpdateRequest req);

    /**
     * 가이드 상세 조회의 경로 식별자와 유형별 응답을 문서화한다.
     *
     * @param documentId 저장된 가이드 식별자
     * @return 같은 저장 상태의 템플릿 복사본, 작성 설정과 본문을 담은 공통 응답
     */
    @Operation(summary = "가이드 상세 조회",
            description = "등록 응답의 guid_id로 가이드를 조회합니다. "
                    + "writing_settings의 changed는 사본과 다른 레퍼런스 ID, detached는 삭제·유형 변경으로 해제된 이름입니다. "
                    + "가이드의 같은 저장 상태에서 템플릿 복사본, 작성 설정과 본문을 반환합니다. "
                    + "그리드에는 tables와 빈 자리를 제외한 images를 제공합니다. 본문은 저장 순서의 bodies 배열에 있으며, 저장한 본문이 없으면 빈 배열입니다. "
                    + "그리드형은 block_id, 자기소개서는 paragraph_id를 page_number와 함께 반환합니다. "
                    + "빈 문자열과 공백을 그대로 반환하며, 원본 템플릿을 삭제한 뒤에도 조회할 수 있습니다.")
    @ApiResponse(responseCode = "200", description = "유형별 가이드 상세",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = GuidDetailsEnvelope.class),
                    examples = {
                            @ExampleObject(name = "GRID", value = """
                                    {"error":null,"error_message":null,"response":{
                                      "guid_id":42,"guid_type":"RESUME","title":"이력서 가이드",
                                      "status":"DRAFT","created_at":"2026-11-22T10:00:00Z",
                                      "updated_at":"2026-11-22T10:00:00Z",
                                      "tables":[],"images":[],
                                      "bodies":[{"page_number":1,"block_id":2,"content":"  정산 배치를 개선했습니다.  "},
                                                {"page_number":1,"block_id":1,"content":""}],
                                      "template_structure":{"pages":[{"orientation":"PORTRAIT","blocks":[
                                        {"id":2,"type":"TEXT","title":"경력",
                                         "placement":{"row":1,"column":1,"column_span":12,"row_span":1}},
                                        {"id":1,"type":"TEXT","title":null,
                                         "placement":{"row":2,"column":1,"column_span":12,"row_span":1}}]}]},
                                      "pages":[{"page_number":1,"blocks":[
                                        {"block_id":2,"materials":{"source_ids":[],"direct_input":"정산 배치 개선 경험"},
                                         "writing_style":{"source_id":null,"direct_input":"결과를 먼저 제시"},
                                         "example":"정산 배치 처리 시간을 40% 단축했습니다."},
                                        {"block_id":1,"materials":null,"writing_style":null,"example":null}]}]}}
                                    """),
                            @ExampleObject(name = "COVER_LETTER", value = """
                                    {"error":null,"error_message":null,"response":{
                                      "guid_id":43,"guid_type":"COVER_LETTER","title":"자기소개서 가이드",
                                      "status":"DRAFT","created_at":"2026-11-22T10:00:00Z",
                                      "updated_at":"2026-11-22T10:00:00Z",
                                      "bodies":[{"page_number":1,"paragraph_id":1,"content":"  지원 동기  "},
                                                {"page_number":2,"paragraph_id":1,"content":""}],
                                      "template_structure":{"pages":[{"heading_id":1,"paragraph_ids":[2,1]},
                                                                     {"heading_id":2,"paragraph_ids":[1]}]},
                                      "pages":[{"page_number":1,"question":"지원 동기는 무엇인가요?",
                                        "materials":null,"guidelines":"700자 이내","paragraphs":[
                                          {"paragraph_id":2,"guidelines":""},
                                          {"paragraph_id":1,"guidelines":"기여한 점을 구체적으로 설명"}]},
                                        {"page_number":2,"question":"협업 경험은 무엇인가요?",
                                         "materials":null,"guidelines":null,
                                         "paragraphs":[{"paragraph_id":1,"guidelines":"역할을 설명"}]}]}}
                                    """)
                    }))
    @ApiResponse(responseCode = "400",
            description = "경로 식별자를 64비트 정수로 변환할 수 없으면 INVALID_REQUEST를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class),
                    examples = @ExampleObject(name = "INVALID_REQUEST", value = """
                            {"error":"INVALID_REQUEST","error_message":"요청 형식을 확인해 주세요.","response":null}
                            """)))
    @ApiResponse(responseCode = "404",
            description = "해당 가이드가 없으면 GUID_NOT_FOUND를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class),
                    examples = @ExampleObject(name = "GUID_NOT_FOUND", value = """
                            {"error":"GUID_NOT_FOUND","error_message":"가이드를 찾을 수 없어요.","response":null}
                            """)))
    public ResponseVo get(@Parameter(description = "등록 응답의 guid_id", required = true,
            schema = @Schema(type = "integer", format = "int64")) long documentId);

    /**
     * 가이드 삭제의 경로 식별자와 성공·실패 응답을 문서화한다.
     *
     * @param documentId 삭제할 가이드 식별자
     * @return 응답 데이터가 없는 공통 성공 응답
     */
    @Operation(summary = "가이드 삭제",
            description = "활성 생성 작업이 없는 가이드를 삭제합니다. 종료된 작업의 마지막 가이드명, 이력과 초안은 유지하고 "
                    + "가이드 FK만 비웁니다. 원본 템플릿, 참조 소스와 첨부파일 및 다른 가이드는 보존합니다.")
    @ApiResponse(responseCode = "409", description = "GUID_GENERATION_ACTIVE 대기·실행 중인 작업 종료 후 다시 삭제합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "200", description = "가이드 삭제 완료",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = GuidUpdateEnvelope.class),
                    examples = @ExampleObject(name = "DELETED", value = """
                            {"error":null,"error_message":null,"response":null}
                            """)))
    @ApiResponse(responseCode = "400",
            description = "경로 식별자를 64비트 정수로 변환할 수 없으면 INVALID_REQUEST를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class),
                    examples = @ExampleObject(name = "INVALID_REQUEST", value = """
                            {"error":"INVALID_REQUEST","error_message":"요청 형식을 확인해 주세요.","response":null}
                            """)))
    @ApiResponse(responseCode = "404",
            description = "해당 가이드가 없거나 이미 삭제됐으면 GUID_NOT_FOUND를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class),
                    examples = @ExampleObject(name = "GUID_NOT_FOUND", value = """
                            {"error":"GUID_NOT_FOUND","error_message":"가이드를 찾을 수 없어요.","response":null}
                            """)))
    public ResponseVo delete(@Parameter(description = "등록 응답의 guid_id", required = true,
            schema = @Schema(type = "integer", format = "int64")) long documentId);

    /**
     * 유형별 가이드 수정 요청과 성공·실패 응답을 문서화한다.
     *
     * @param documentId 수정할 가이드 식별자
     * @param req 가이드 유형, 제목과 페이지별 작성 설정
     * @return 응답 데이터가 없는 공통 성공 응답
     */
    @Operation(summary = "가이드 수정",
            description = "제목과 기존 작성 설정을 수정합니다. refresh_references에 선택한 ID의 분석만 최신 값으로 교체합니다. "
                    + "writing_settings 생략 시 문서 설정을 보존하며 빈 객체를 보내면 템플릿 사본을 상속합니다. guid_type은 저장된 유형과 일치해야 합니다. "
                    + "저장된 JSONB 템플릿 복사본의 모든 페이지와 각 페이지의 블록 또는 문단을 한 번씩 보내야 하며, "
                    + "작성 위치는 복사본을 기준으로 검증하고 작성 설정은 복사본 순서로 저장합니다. "
                    + "원본 템플릿이 변경되거나 삭제된 뒤에도 저장된 복사본을 기준으로 수정할 수 있습니다. "
                    + "자기소개서 문단별 guidelines는 빈 문자열을 허용합니다. "
                    + "저장 실패 시 기존 가이드가 남아 있다면 직전에 저장한 값을 유지합니다. "
                    + "제목과 작성 설정이 같으면 수정 시각을 유지합니다.",
            requestBody = @RequestBody(required = true, content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = GuidUpdateRequest.class),
                    examples = {
                            @ExampleObject(name = "GRID", value = """
                                    {"guid_type":"RESUME","title":"수정한 이력서 가이드","pages":[
                                      {"page_number":1,"blocks":[{"block_id":1,
                                        "materials":{"direct_input":"정산 배치 개선 경험"},
                                        "writing_style":{"direct_input":"결과를 먼저 제시"},
                                        "example":"정산 배치 처리 시간을 40% 단축했습니다."}]}]}
                                    """),
                            @ExampleObject(name = "COVER_LETTER", value = """
                                    {"guid_type":"COVER_LETTER","title":"수정한 자기소개서 가이드","pages":[
                                      {"page_number":1,"question":"지원 동기는 무엇인가요?",
                                       "guidelines":"700자 이내",
                                       "paragraphs":[{"paragraph_id":1,"guidelines":""},
                                                     {"paragraph_id":2,"guidelines":"기여한 점을 구체적으로 설명"}]}]}
                                    """)
                    })))
    @ApiResponse(responseCode = "200", description = "가이드 수정 완료",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = GuidUpdateEnvelope.class),
                    examples = @ExampleObject(value = """
                            {"error":null,"error_message":null,"response":null}
                            """)))
    @ApiResponse(responseCode = "400",
            description = "경로 식별자 또는 요청 본문을 해석할 수 없으면 INVALID_REQUEST, "
                    + "필수값이나 유형·작성 위치·소스 규칙을 위반하면 VALIDATION_FAILED와 field_errors를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class),
                    examples = {
                            @ExampleObject(name = "INVALID_REQUEST", value = """
                                    {"error":"INVALID_REQUEST","error_message":"요청 형식을 확인해 주세요.","response":null}
                                    """),
                            @ExampleObject(name = "VALIDATION_FAILED", value = """
                                    {"error":"VALIDATION_FAILED","error_message":"입력한 내용을 확인해 주세요.",
                                     "response":null,"field_errors":{"guidType":"저장된 가이드와 요청한 가이드 유형이 일치해야 합니다."}}
                                    """)
                    }))
    @ApiResponse(responseCode = "404",
            description = "가이드가 없거나 저장 중 가이드 삭제가 확인되면 GUID_NOT_FOUND, "
                    + "선택한 소스가 없으면 SOURCE_NOT_FOUND를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class),
                    examples = {
                            @ExampleObject(name = "GUID_NOT_FOUND", value = """
                                    {"error":"GUID_NOT_FOUND","error_message":"가이드를 찾을 수 없어요.","response":null}
                                    """),
                            @ExampleObject(name = "SOURCE_NOT_FOUND", value = """
                                    {"error":"SOURCE_NOT_FOUND","error_message":"소스를 찾을 수 없어요.","response":null}
                                    """)
                    }))
    @ApiResponse(responseCode = "500", description = "예상하지 못한 저장 오류는 INTERNAL_ERROR를 반환합니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo update(@Parameter(description = "등록 응답의 guid_id", required = true,
            schema = @Schema(type = "integer", format = "int64")) long documentId, GuidUpdateRequest req);

    /**
     * 가이드 목록 조회의 페이지 입력과 응답을 문서화한다.
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 페이지당 항목 수
     * @return 가이드 목록 페이지를 담은 공통 응답
     */
    @Operation(summary = "가이드 목록 조회",
            description = "등록 시각 내림차순으로 조회합니다. 등록 시각이 같으면 가이드 ID 내림차순입니다. "
                    + "조회 결과가 없거나 마지막 페이지를 넘으면 빈 items 배열과 페이지 정보를 반환합니다.")
    @ApiResponse(responseCode = "200", description = "가이드 목록 페이지",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = GuidPageEnvelope.class),
                    examples = {
                            @ExampleObject(name = "LIST", value = """
                                    {"error":null,"error_message":null,"response":{
                                      "items":[{"guid_id":42,"guid_type":"RESUME","title":"이력서 가이드",
                                                "status":"DRAFT","updated_at":"2026-11-22T10:00:00Z"}],
                                      "pageNumber":1,"pageSize":20,"totalPages":1,"totalElements":1}}
                                    """),
                            @ExampleObject(name = "EMPTY", value = """
                                    {"error":null,"error_message":null,"response":{
                                      "items":[],"pageNumber":1,"pageSize":20,"totalPages":0,"totalElements":0}}
                                    """)
                    }))
    @ApiResponse(responseCode = "400",
            description = "페이지 입력을 정수로 변환할 수 없으면 INVALID_REQUEST, "
                    + "허용 범위를 벗어나면 VALIDATION_FAILED와 field_errors를 반환합니다.",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ResponseVo.class),
                    examples = {
                            @ExampleObject(name = "INVALID_REQUEST", value = """
                                    {"error":"INVALID_REQUEST","error_message":"요청 형식을 확인해 주세요.","response":null}
                                    """),
                            @ExampleObject(name = "VALIDATION_FAILED", value = """
                                    {"error":"VALIDATION_FAILED","error_message":"입력한 내용을 확인해 주세요.",
                                     "response":null,"field_errors":{"page_size":"페이지 크기는 1~100이어야 합니다."}}
                                    """)
                    }))
    public ResponseVo list(
            @Parameter(description = "1부터 시작하는 페이지 번호",
                    schema = @Schema(type = "integer", format = "int32", defaultValue = "1", minimum = "1"))
            int pageNumber,
            @Parameter(description = "페이지당 항목 수",
                    schema = @Schema(type = "integer", format = "int32", defaultValue = "20",
                            minimum = "1", maximum = "100"))
            int pageSize);

    /**
     * 유형별 가이드 등록 요청과 성공·실패 응답을 문서화한다.
     *
     * @param req 가이드 유형, 선택한 템플릿과 페이지별 작성 설정
     * @return 등록한 가이드 식별자를 담은 공통 응답
     */
    @Operation(summary = "가이드 등록",
            description = "선택한 템플릿의 구조와 작성 설정, 레퍼런스 분석을 독립 사본으로 저장합니다. "
                    + "auto_materials=true이면 소재를 생략한 문항과 텍스트 블록에 유형별 최근 본인 사실 후보를 최대 3개 연결합니다. "
                    + "writing_settings는 문서 위치, 문서 전체, 템플릿 위치, 템플릿 전체, 개인 기본값, AI 순으로 적용합니다. "
                    + "ai=false는 생성 제외, references=[]는 선택 해제이며 레퍼런스는 사실 근거로 사용하지 않습니다. "
                    + "모든 페이지와 각 페이지의 블록 또는 문단을 한 번씩 보내야 하며, "
                    + "작성 순서는 템플릿 순서를 따릅니다. 자기소개서의 문단별 guidelines는 빈 문자열을 허용합니다. "
                    + "기존 소재와 문체는 소스 식별자로 연결하며 문체에는 WRITING_STYLE 범위를 지정한 REFERENCE만 선택할 수 있습니다.",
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
    @ApiResponse(responseCode = "409", description = "개인 설정 변경 후 다시 조회 필요")
    public ResponseVo create(GuidCreateRequest req);

    /** OpenAPI에 표시할 정상 상세 응답의 구조다. */
    @Getter
    public static final class GuidDetailsEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private GuidDetailsResponse response;
    }

    /** OpenAPI에 표시할 정상 목록 응답의 구조다. */
    @Getter
    public static final class GuidPageEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private PageResponse<GuidListResponse> response;
    }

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

    /** OpenAPI에 표시할 본문 일괄 저장과 표·이미지 변경의 정상 응답 구조다. */
    @Getter
    public static final class GuidBodiesUpdateEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private GuidBodiesUpdateResponse response;
    }

    /** OpenAPI에 표시할 수정과 삭제의 공통 성공 응답 구조다. */
    @Getter
    public static final class GuidUpdateEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private Object response;
    }
}

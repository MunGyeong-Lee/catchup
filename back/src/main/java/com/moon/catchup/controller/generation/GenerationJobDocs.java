package com.moon.catchup.controller.generation;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.generation.dto.GenerationJobRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

/** 가이드 생성 요청과 접수 결과를 문서화한다. */
@ApiResponse(responseCode = "401", description = "Catchup 로그인 세션 누락, 만료 또는 로그아웃")
public interface GenerationJobDocs {
    /**
     * 가이드 생성 작업을 접수한다.
     * @param documentId 저장된 가이드 ID
     * @param req 전체 또는 선택 생성 요청
     * @return 접수된 작업 UUID를 담은 응답
     * @throws ApiException 권한, 대상 또는 중복 조건을 위반한 경우
     */
    @Operation(summary = "가이드 생성 작업 접수", description = """
            쿼리 없이 허용된 루프백 Host와 같은 Origin에서 요청합니다. 로그인 사용자와 현재 연결은 서버가 결정합니다.
            대상에 연결한 로그인 사용자 소유의 이력·경험·자격증만 사실로 사용합니다.
            서술형 문장은 근거와 수치·기술·핵심어를 대조하며 자격증명과 날짜는 한 소스에서 함께 가져옵니다.
            공고·레퍼런스·분석·직접 입력·문체·예시는 표현만 참고합니다. 근거가 없으면 기존 본문을 유지합니다.
            새 그리드형 AI 초안은 빈 자유 배치 영역과 기본 디자인 요청으로 시작합니다. 작성 계획을 저장한 뒤
            제목·부제·본문 서식, 목록, 구분선과 카드, 다단·표·태그·타임라인을 편집 가능한 요소로 생성합니다.
            다단·표·태그·타임라인은 METRIC_CARD의 variant와 items로 저장합니다. 등록 사진과 고정 요소를 유지합니다.
            SELECTED에 expected_updated_at을 지정하면 저장 기준 시각이 달라진 경우 GUID_BODY_CONFLICT로 거절합니다.
            사본의 기존 본문은 생성 문맥에 포함하지 않으며 BODY에서는 변경 문구의 서식 구간도 보존합니다.
            SELECTED 위치 한 곳에는 clarification으로 이전 성공 작업의 job_id, sourceId, answers를 보낼 수 있습니다.
            answers는 질문에 있는 field와 value, 선택 save(기본 false)로 구성합니다. 명시한 true만 접수와 함께 저장하며
            나머지는 새 작업 입력에서만 사용합니다. 반영한 본문은 BODY, 생략한 위치는 최초 생성으로 요청합니다.
            기존 문서·소스 변경, 중복 필드, 잘못된 기간, 추가 지침 및 배치 변경은 허용하지 않습니다.
            전체는 {"scope":"ALL"}이며 targets 키를 허용하지 않습니다.
            선택은 {"scope":"SELECTED","targets":[{"page_number":1,"block_id":2}]}처럼 지정합니다.
            자유 배치 포트폴리오는 AI 작성 블록만 대상으로 하며 문서 디자인 요청 또는 참조 파일이 필요합니다.
            자유 배치 이력서와 경력기술서도 디자인 요청, 첨부 또는 기존 분석이 있으면 AI 작성 블록만 생성합니다.
            같은 블록의 영역은 한 번에 {"page_number":1,"block_id":2,"area_ids":["a","b"]}처럼 선택합니다.
            영역을 생략하면 해당 블록의 전체 작성 영역을 생성하고 고정 콘텐츠를 유지합니다.
            regeneration_mode를 생략하면 최초 생성입니다. 재생성의 instructions는 선택 사항이며 2,000자까지 허용합니다.
            BODY는 SELECTED의 본문, DESIGN은 SELECTED의 디자인, BLOCKS는 SELECTED의 본문과 디자인을 바꿉니다.
            DESIGN과 BLOCKS는 area_ids를 허용하지 않습니다. ALL은 scope=ALL에서만 공통 설계와 전체 대상을 바꿉니다.
            재생성은 디자인 분석으로 생성한 AI 블록에만 적용하며 그 외 문서는 BODY만 지원합니다.
            검증 후 요청 대상 중 문제가 있는 위치만 작업 전체에서 최대 두 번 추가 요청합니다.
            중복 제거와 간결화 후에도 넘치면 서식 변경이 가능한 본문만 조정합니다.
            자유 배치 최초·선택 생성과 BLOCKS·DESIGN·ALL 재생성에서 allow_layout_adjustment가 true이면
            그래도 잘리는 블록만 빈 공간에 맞춥니다. allow_page_addition도 true이면 같은 페이지에서 해결할 수 없는
            블록을 새 페이지로 옮깁니다. 둘 다 기본 false이며 새 페이지 단독 허용이나 BODY에서의 허용은 거부합니다.
            그룹, 고정 문구 또는 선택하지 않은 영역이 포함된 블록은 이동하지 않습니다.
            연결 오류나 한도 소진은 자동 재시도하지 않으며 위치별 검사 결과는 작업 상태의 quality에서 확인합니다.
            자기소개서는 block_id 대신 paragraph_id를 사용합니다. 작업 완료 전에 접수 결과를 반환합니다.
            """, requestBody = @RequestBody(required = true, content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = GenerationJobRequest.class), examples = {
                    @ExampleObject(name = "ALL", value = """
                            {"scope":"ALL"}
                            """),
                    @ExampleObject(name = "BODY", value = """
                            {"scope":"SELECTED","targets":[{"page_number":1,"block_id":2,"area_ids":["body"]}],
                             "regeneration_mode":"BODY","instructions":"성과를 먼저 설명해 주세요."}
                            """),
                    @ExampleObject(name = "SELECTED", value = """
                            {"scope":"SELECTED","targets":[{"page_number":1,"paragraph_id":2}]}
                            """)
            })), parameters = {
            @Parameter(in = ParameterIn.HEADER, name = "Origin", required = true, description = "요청 Host와 동일한 출처"),
            @Parameter(in = ParameterIn.HEADER, name = "X-Catchup-Request", required = true,
                    description = "교차 출처 단순 요청 방지", schema = @Schema(type = "string", allowableValues = "1"))})
    @ApiResponse(responseCode = "202", description = "생성 작업 접수",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class),
                    examples = @ExampleObject(name = "ACCEPTED", value = """
                            {"error":null,"error_message":null,"response":{"job_id":"f924e450-e579-48b6-95c9-0cae4b0d48e3"}}
                            """)))
    @ApiResponse(responseCode = "400", description = "INVALID_REQUEST 또는 VALIDATION_FAILED · 잘못된 JSON, 쿼리, scope 누락·오류, 빈 목록, 중복 또는 생성 불가 위치",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "403", description = "AI_CONNECTION_FORBIDDEN · 로컬 출처 위반, AI_GENERATION_PLAN_ACCESS_REQUIRED · 미연결, 소유자 불일치 또는 권한 부족",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "GENERATION_JOB_NOT_FOUND, GUID_NOT_FOUND 또는 SOURCE_NOT_FOUND · 가이드 또는 선택 소스 없음",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "409", description = "COPY_SOURCE_CHANGED · 사본 사실 소스 검토 필요, SOURCE_CLARIFICATION_CONFLICT 또는 GUID_BODY_CONFLICT · 원본 변경, GENERATION_JOB_DUPLICATE · 같은 사용자, 가이드, 대상 집합의 대기 또는 실행 작업 존재",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "503", description = "AI_CONNECTION_UNAVAILABLE · 연결 저장소 읽기 실패",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo create(long documentId, GenerationJobRequest req);
}

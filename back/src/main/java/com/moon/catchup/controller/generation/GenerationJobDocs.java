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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** 가이드 생성 요청과 접수 결과를 문서화한다. */
public interface GenerationJobDocs {
    /**
     * 가이드 생성 작업을 접수한다.
     * @param documentId 저장된 가이드 ID
     * @param req 전체 또는 선택 생성 요청
     * @param request 루프백과 출처를 검사할 요청
     * @param response 캐시 금지 응답
     * @return 접수된 작업 UUID를 담은 응답
     * @throws ApiException 접근, 대상 또는 중복 조건을 위반한 경우
     */
    @Operation(summary = "가이드 생성 작업 접수", description = """
            쿼리 없이 허용된 루프백 Host와 같은 Origin에서 요청합니다. 설치 사용자와 현재 연결은 서버가 결정합니다.
            전체는 {"scope":"ALL"}이며 targets 키를 허용하지 않습니다.
            선택은 {"scope":"SELECTED","targets":[{"page_number":1,"block_id":2}]}처럼 지정합니다.
            자기소개서는 block_id 대신 paragraph_id를 사용합니다. 작업 완료 전에 접수 결과를 반환합니다.
            """, requestBody = @RequestBody(required = true, content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = GenerationJobRequest.class), examples = {
                    @ExampleObject(name = "ALL", value = """
                            {"scope":"ALL"}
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
    @ApiResponse(responseCode = "404", description = "GUID_NOT_FOUND 또는 SOURCE_NOT_FOUND · 가이드 또는 선택 소스 없음",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "409", description = "GENERATION_JOB_DUPLICATE · 같은 사용자, 가이드, 대상 집합의 대기 또는 실행 작업 존재",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "503", description = "AI_CONNECTION_UNAVAILABLE · 연결 저장소 읽기 실패",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo create(long documentId, GenerationJobRequest req, HttpServletRequest request,
                             HttpServletResponse response);
}

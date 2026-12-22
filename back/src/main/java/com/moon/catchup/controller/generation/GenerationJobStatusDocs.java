package com.moon.catchup.controller.generation;

import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.generation.dto.GenerationJobStatusResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.SchemaProperty;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

/** 생성 작업 조회의 권한과 상태별 응답을 문서화한다. */
@ApiResponse(responseCode = "401", description = "Catchup 로그인 세션 누락, 만료 또는 로그아웃")
public interface GenerationJobStatusDocs {
    /**
     * 로그인 사용자 소유의 작업 상태를 조회한다.
     * @param jobId 생성 접수 응답의 작업 UUID
     * @return 접수 시점의 대상과 실행 상태별 결과
     * @throws ApiException 작업이 없거나 다른 요청자의 작업인 경우
     */
    @Operation(summary = "생성 작업 상태 조회", description = """
            현재 ChatGPT 연결과 무관하게 로그인 사용자의 작업만 조회합니다.
            GET과 HEAD 모두 루프백 접속과 허용된 로컬 Host가 필요합니다. Origin이 있으면 같은 출처,
            Sec-Fetch-Site가 있으면 same-origin 또는 none만 허용합니다. X-Catchup-Request는 필요하지 않습니다.
            성공과 오류 모두 Cache-Control: no-store를 적용합니다.
            QUEUED와 RUNNING은 공통 작업 필드만, FAILED는 failure를, SUCCEEDED는 result를 추가합니다.
            문제가 발견되면 quality에 위치, 근거 불일치·문맥 단절·누락·중복·잘림·디자인 불일치 원인,
            보정 후 남은 문제와 추가 호출 수를 제공합니다. 작업당 최대 2회이며 연결·한도 오류는 재시도하지 않습니다.
            검증에 실패한 본문은 적용하지 않습니다. 실패한 작업에도 위치별 진단이 있을 수 있습니다.
            targets는 접수 위치입니다. 새 페이지로 이동한 작업의 drafts와 quality는 반영된 위치를 표시합니다.
            성공한 새 작업의 drafts.questions는 위치별 사실 소스의 sourceId, name과 누락된 fields를 제공합니다.
            질문을 건너뛰면 추가 생성이나 원본 저장이 발생하지 않습니다.
            새 작업의 drafts에는 실제 출처 ID, 소스별 근거 원문과 근거 부족 생략 여부가 포함됩니다.
            생략한 대상은 빈 본문을 반환하고 기존 편집을 유지합니다. 디자인만 변경한 경우 출처는 비어 있습니다.
            APPLIED는 본문 반영, EDIT_CONFLICT는 편집 충돌, OMITTED는 근거 부족으로 전부 미반영한 경우입니다.
            """)
    @ApiResponse(responseCode = "200", description = "생성 실패를 포함한 작업 상태 조회 성공",
            content = @Content(mediaType = "application/json", schema = @Schema(allOf = ResponseVo.class),
                    schemaProperties = @SchemaProperty(name = "response",
                            schema = @Schema(implementation = GenerationJobStatusResponse.class))))
    @ApiResponse(responseCode = "400", description = "INVALID_REQUEST · 잘못된 UUID, 쿼리 또는 요청 본문",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "403", description = "AI_CONNECTION_FORBIDDEN · 로컬 출처 위반",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "404", description = "GENERATION_JOB_NOT_FOUND · 작업 없음, 다른 요청자 소유",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR · 예상하지 못한 조회 장애",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResponseVo.class)))
    public ResponseVo getStatus(UUID jobId);
}

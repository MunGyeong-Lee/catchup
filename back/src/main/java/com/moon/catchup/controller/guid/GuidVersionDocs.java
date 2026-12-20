package com.moon.catchup.controller.guid;

import com.moon.catchup.common.http.PageResponse;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.GuidVersionResponse;
import com.moon.catchup.controller.guid.dto.GuidVersionRestoreRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Getter;

/** 가이드 변경 이력과 복원 시 동시 편집 처리 규칙을 설명한다. */
@Tag(name = "Guides")
@ApiResponse(responseCode = "404", description = "가이드 또는 지정한 가이드의 버전이 없음")
public interface GuidVersionDocs {
    /**
     * 가이드 버전 목록 조회
     * @param documentId 가이드 식별자
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 페이지 크기 1~100
     * @return 최신 버전부터 정렬한 목록
     */
    @Operation(summary = "가이드 버전 목록 조회", description = "등록, 직접 저장, 생성, 재생성, 복원으로 실제 변경된 시점만 기록합니다. "
            + "이력 기능 도입 전 가이드는 처음 변경한 시점부터 직전 상태도 포함합니다. 가이드 삭제 시 이력도 함께 삭제됩니다.")
    @ApiResponse(responseCode = "200", description = "버전 내림차순 목록",
            content = @Content(schema = @Schema(implementation = GuidVersionPageEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "페이지 번호 또는 크기 오류")
    public ResponseVo list(long documentId, int pageNumber, int pageSize);

    /**
     * 가이드 이전 버전 상세 조회
     * @param documentId 가이드 식별자
     * @param versionId 버전 식별자
     * @return 저장 당시의 가이드
     */
    @Operation(summary = "가이드 이전 버전 상세 조회", description = "updated_at은 저장 당시의 가이드 수정 시각입니다.")
    @ApiResponse(responseCode = "200", description = "버전에 저장된 상세",
            content = @Content(schema = @Schema(implementation = GuidDocs.GuidDetailsEnvelope.class)))
    public ResponseVo get(long documentId, long versionId);

    /**
     * 가이드 이전 버전 복원
     * @param documentId 가이드 식별자
     * @param versionId 버전 식별자
     * @param req 현재 가이드의 기준 수정 시각
     * @return 복원 후 가이드 상세
     */
    @Operation(summary = "가이드 이전 버전 복원", description = "제목, 작성 설정, 구조, 본문, 이미지와 디자인 분석 결과를 복원합니다. "
            + "이후 버전은 유지합니다. 가이드 공용 레퍼런스 첨부와 원본 템플릿은 변경하지 않습니다.")
    @ApiResponse(responseCode = "200", description = "복원 후 현재 가이드 상세",
            content = @Content(schema = @Schema(implementation = GuidDocs.GuidDetailsEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "현재 수정 시각 누락 또는 형식 오류")
    @ApiResponse(responseCode = "409", description = "GUID_BODY_CONFLICT 현재 가이드의 수정 시각 불일치")
    @ApiResponse(responseCode = "500", description = "버전의 PNG를 복원할 수 없음. 현재 문서와 이력 유지")
    public ResponseVo restore(long documentId, long versionId, GuidVersionRestoreRequest req);

    /** OpenAPI에 표시할 버전 목록의 정상 응답 구조다. */
    @Getter
    public static final class GuidVersionPageEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private PageResponse<GuidVersionResponse> response;
    }
}

package com.moon.catchup.controller.guid;

import java.time.Instant;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.CompanyChangeRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

/** 문서 복제와 회사 교체 계약을 정의한다. */
public interface DocumentCopyDocs {
    /**
     * 현재 버전을 새 문서로 복제한다.
     * @param documentId 원본 문서
     * @param updatedAt 목록의 수정 시각
     * @return 새 문서 식별자
     */
    @Operation(summary = "내 문서 복제", description = "목록의 updated_at으로 현재 문서와 파일만 복사한다. 작업과 이력은 승계하지 않는다.")
    @ApiResponse(responseCode = "201", description = "새 문서 guid_id",
            content = @Content(schema = @Schema(implementation = GuidDocs.GuidCreateEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "수정 시각 누락 또는 형식 오류")
    @ApiResponse(responseCode = "404", description = "원본 없음 또는 다른 계정")
    @ApiResponse(responseCode = "409", description = "원본 변경 또는 생성 중")
    @ApiResponse(responseCode = "500", description = "파일 복제 실패로 등록 취소")
    public ResponseVo create(long documentId, Instant updatedAt);

    /**
     * 사본에서 선택한 한 소스만 검토 시각으로 승인한다.
     * @param documentId 사본
     * @param sourceId 사실 소스
     * @param updatedAt 사본 기준 시각
     * @param sourceUpdatedAt 검토한 소스 기준 시각
     * @return 저장 후 기준 시각
     */
    @Operation(summary = "사본 사실 소스 변경 반영", description = "이 사본이 사용하는 소스 하나만 승인한다. 본문은 재생성하지 않는다.")
    @ApiResponse(responseCode = "200", description = "변경 후 updated_at",
            content = @Content(schema = @Schema(implementation = GuidDocs.GuidBodiesUpdateEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "사본이 아니거나 시각 형식 오류")
    @ApiResponse(responseCode = "404", description = "문서 또는 소스 없음")
    @ApiResponse(responseCode = "409", description = "문서·소스 변경, 연결 해제 또는 생성 중")
    public ResponseVo approveFact(long documentId, long sourceId, Instant updatedAt, Instant sourceUpdatedAt);

    /**
     * 명시적으로 검토한 위치의 회사와 계획 근거를 교체한다.
     * @param documentId 사본
     * @param req 변경 위치와 회사
     * @return 저장 후 기준 시각
     */
    @Operation(summary = "사본 지원회사 변경", description = "기존 전체 흐름을 비우고 변경 위치의 계획에는 수락한 추천만 연결한다. "
            + "문항 소재는 공유하며 본문은 별도 SELECTED 요청에서만 변경된다.")
    @ApiResponse(responseCode = "200", description = "변경 후 updated_at",
            content = @Content(schema = @Schema(implementation = GuidDocs.GuidBodiesUpdateEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "사본, 소재, 기존 회사 또는 선택 위치 불일치")
    @ApiResponse(responseCode = "404", description = "문서 또는 소스 없음")
    @ApiResponse(responseCode = "409", description = "사본 변경, 수락한 사실 소스 검토 필요 또는 생성 중")
    public ResponseVo updateCompany(long documentId, CompanyChangeRequest req);
}

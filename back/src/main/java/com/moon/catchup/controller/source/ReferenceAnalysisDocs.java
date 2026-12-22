package com.moon.catchup.controller.source;

import java.util.UUID;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.source.dto.ReferenceAnalysisRequest;
import com.moon.catchup.controller.source.dto.ReferenceAnalysisResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.Getter;

/** 레퍼런스 분석 API의 성공 및 실패 계약을 선언한다. */
public interface ReferenceAnalysisDocs {

    /**
     * 레퍼런스 분석 조회
     * <p>같은 규격에서는 조회로 재시도하지 않는다. 이전 규격은 새 분석을 예약한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @return 현재 분석 상태 및 결과
     */
    @Operation(summary = "레퍼런스 분석 조회", description = "같은 규격에서는 조회로 재시도하지 않는다. 이전 규격은 새 분석을 예약한다.")
    @ApiResponse(responseCode = "200", description = "response 필드에 분석 상태 반환",
            content = @Content(schema = @Schema(implementation = AnalysisEnvelope.class)))
    @ApiResponse(responseCode = "404", description = "본인 레퍼런스를 찾을 수 없음")
    public ResponseVo get(long sourceId);

    /**
     * 레퍼런스 분석 편집
     * <p>진행 중이거나 실패해도 수동 편집본을 저장한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @param req 다섯 항목의 전체 편집본
     * @return 현재 분석 상태 및 결과
     */
    @Operation(summary = "레퍼런스 분석 편집", description = "진행 중이거나 실패해도 수동 편집본을 저장한다.")
    @ApiResponse(responseCode = "200", description = "response 필드에 분석 상태 반환",
            content = @Content(schema = @Schema(implementation = AnalysisEnvelope.class)))
    @ApiResponse(responseCode = "404", description = "본인 레퍼런스를 찾을 수 없음")
    @ApiResponse(responseCode = "400", description = "잘못된 편집본 또는 적용할 결과 없음")
    public ResponseVo update(long sourceId, ReferenceAnalysisRequest req);

    /**
     * 레퍼런스 재분석
     * <p>진행 중이면 중복 호출하지 않는다. 성공한 편집본은 유지한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @return 현재 분석 상태 및 결과
     */
    @Operation(summary = "레퍼런스 재분석", description = "진행 중이면 중복 호출하지 않는다. 성공한 편집본은 유지한다.")
    @ApiResponse(responseCode = "200", description = "response 필드에 분석 상태 반환",
            content = @Content(schema = @Schema(implementation = AnalysisEnvelope.class)))
    @ApiResponse(responseCode = "404", description = "본인 레퍼런스를 찾을 수 없음")
    public ResponseVo retry(long sourceId);

    /**
     * 레퍼런스 분석 결과 적용
     * <p>조회한 작업의 성공 결과로 편집본을 교체한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @param job 적용할 분석 작업 식별자
     * @return 현재 분석 상태 및 결과
     */
    @Operation(summary = "레퍼런스 분석 결과 적용", description = "조회한 작업의 성공 결과로 편집본을 교체한다.")
    @ApiResponse(responseCode = "200", description = "response 필드에 분석 상태 반환",
            content = @Content(schema = @Schema(implementation = AnalysisEnvelope.class)))
    @ApiResponse(responseCode = "404", description = "본인 레퍼런스를 찾을 수 없음")
    @ApiResponse(responseCode = "400", description = "잘못된 편집본 또는 적용할 결과 없음")
    public ResponseVo apply(long sourceId, UUID job);

    /** 정상 JSON 응답의 공통 필드와 분석 데이터를 설명한다. */
    @Getter
    public static final class AnalysisEnvelope {
        @Schema(types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String error;
        @Schema(name = "error_message", types = "null", requiredMode = Schema.RequiredMode.REQUIRED)
        private String errorMessage;
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        private ReferenceAnalysisResponse response;
    }
}

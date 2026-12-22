package com.moon.catchup.controller.guid;

import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.controller.guid.dto.JobAnalysisResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import lombok.Getter;

/** 공고 분석 요청의 응답과 오류를 설명한다. */
public interface JobMatchingDocs {
    /**
     * 공고를 분석하고 현재 사용자의 사실 자료를 추천한다.
     * @param companyId 지원회사 식별자
     * @param blockTitle 블록 제목 또는 문항
     * @return 분류별 조건과 출처, 일치율 및 공통 핵심어
     */
    @Operation(summary = "블록별 공고 소재 추천", description = """
            선택한 공고만 ChatGPT에서 분석한다. response는 JobAnalysisResponse이며 matchList가 비면
            근거가 없다. 선택은 materials.source_ids, 제외는 excluded_source_ids로 별도 저장한다.
            """)
    @ApiResponse(responseCode = "200", description = "분석 결과",
            content = @Content(schema = @Schema(implementation = JobAnalysisEnvelope.class)))
    @ApiResponse(responseCode = "400", description = "지원회사가 아니거나 공고 내용 없음")
    @ApiResponse(responseCode = "404", description = "소스 또는 연결 없음")
    @ApiResponse(responseCode = "429", description = "ChatGPT 사용량 초과")
    @ApiResponse(responseCode = "502", description = "잘못된 분석 응답")
    public ResponseVo analyze(long companyId, String blockTitle);

    /** 공고 분석 성공 응답 구조다. */
    @Getter
    public static final class JobAnalysisEnvelope {
        @Schema(types = "null")
        private String error;
        @Schema(name = "error_message", types = "null")
        private String errorMessage;
        private JobAnalysisResponse response;
    }
}

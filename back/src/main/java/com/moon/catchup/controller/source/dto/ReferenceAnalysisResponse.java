package com.moon.catchup.controller.source.dto;

import java.util.Map;
import java.util.UUID;

import com.moon.catchup.domain.source.ReferenceAnalysisVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 분석 상태와 현재 적용본, 선택할 수 있는 AI 결과를 전송한다. */
@Getter
@Schema(description = "레퍼런스 분석 상태")
public final class ReferenceAnalysisResponse {
    @Schema(description = "작업 식별자. 적용 시 조회한 식별자를 전달")
    private final UUID job;
    @Schema(description = "IDLE 미분석, RUNNING 진행, READY 성공, DISCONNECTED 미연결, LIMIT 한도, FAILED 실패")
    private final String status;
    @Schema(description = "현재 값. layout, style, sequence, size, color 문자열")
    private final Map<String, String> current;
    @Schema(description = "편집본 대신 적용 가능한 AI 결과. 현재 값과 동일한 구조")
    private final Map<String, String> candidate;
    @Schema(description = "수동 편집본 사용 여부")
    private final boolean edited;

    private ReferenceAnalysisResponse(ReferenceAnalysisVo analysis) {
        this.job = analysis.getJob();
        this.status = analysis.getStatus();
        this.current = analysis.getCurrent();
        this.candidate = analysis.getCandidate();
        this.edited = analysis.isEdited();
    }

    /**
     * 분석 결과를 응답으로 변환한다.
     * @param analysis 소유자에게 공개 가능한 결과
     * @return 분석 응답
     */
    public static ReferenceAnalysisResponse from(ReferenceAnalysisVo analysis) {
        return new ReferenceAnalysisResponse(analysis);
    }
}

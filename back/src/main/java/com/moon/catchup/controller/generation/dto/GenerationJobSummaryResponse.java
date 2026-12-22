package com.moon.catchup.controller.generation.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.generation.GenerationJobApplicationStatus;
import com.moon.catchup.domain.generation.GenerationJobFailureReason;
import com.moon.catchup.domain.generation.GenerationJobStatus;
import com.moon.catchup.domain.generation.GenerationJobSummaryVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 생성 작업 목록과 SSE 알림에서 공유하는 작업 한 건의 공개 정보다. */
@Getter
@Schema(description = "입력과 생성 초안을 제외한 작업 상태")
public final class GenerationJobSummaryResponse {
    /** 생성 요청 식별자 */
    @JsonProperty("job_id")
    @Schema(description = "생성 작업 UUID")
    private final UUID jobId;

    /** 가이드 식별자 */
    @JsonProperty("guid_id")
    @Schema(description = "가이드 식별자. 삭제된 경우 null", nullable = true)
    private final Long guidId;

    /** 가이드 제목 */
    @JsonProperty("guid_title")
    @Schema(description = "현재 제목 또는 삭제 직전 제목. 제목을 알 수 없는 과거 이력은 삭제된 가이드")
    private final String guidTitle;

    /** 요청 시각 */
    @JsonProperty("created_at")
    @Schema(description = "생성 요청 접수 시각(UTC)")
    private final Instant createdAt;

    /** 작업 실행 상태 */
    @Schema(description = "생성 작업 상태")
    private final GenerationJobStatus status;

    /** 실패 분류 */
    @JsonProperty("failure_reason")
    @Schema(description = "실패한 작업의 사유 코드. 그 외에는 null", nullable = true)
    private final GenerationJobFailureReason failureReason;

    /** 초안 반영 결과 */
    @JsonProperty("application_status")
    @Schema(description = "성공한 작업의 반영 결과. 근거 부족으로 전부 생략하면 OMITTED, 성공 전에는 null", nullable = true)
    private final GenerationJobApplicationStatus applicationStatus;

    /** 작업 상태 변경 순번 */
    @JsonProperty("event_id")
    @Schema(description = "마지막 상태 변경 순번. 이전 이력은 0", minimum = "0")
    private final long eventId;

    /**
     * 요청자 검증을 거친 요약에서 표시할 정보만 복사한다.
     * @param vo 조회한 작업
     */
    private GenerationJobSummaryResponse(GenerationJobSummaryVo vo) {
        this.jobId = vo.getJobId();
        this.guidId = vo.getGuidId();
        this.guidTitle = vo.getGuidTitle();
        this.createdAt = vo.getCreatedAt();
        this.status = vo.getStatus();
        this.failureReason = vo.getFailureReason();
        this.applicationStatus = vo.getApplicationStatus();
        this.eventId = vo.getEventId();
    }

    /**
     * 목록과 알림용 작업 응답을 만든다.
     * @param vo 조회한 작업
     * @return 공개할 요약
     */
    public static GenerationJobSummaryResponse from(GenerationJobSummaryVo vo) {
        return new GenerationJobSummaryResponse(vo);
    }
}

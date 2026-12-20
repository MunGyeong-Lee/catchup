package com.moon.catchup.domain.generation;

import java.time.Instant;
import java.util.UUID;

import lombok.Getter;

/** 생성 이력과 상태 알림에 필요한 정보만 담는 조회 전용 모델이다. */
@Getter
public final class GenerationJobSummaryVo {
    private final UUID jobId;
    private final Long guidId;
    private final String guidTitle;
    private final Instant createdAt;
    private final GenerationJobStatus status;
    private final GenerationJobFailureReason failureReason;
    private final GenerationJobApplicationStatus applicationStatus;
    private final long eventId;

    /**
     * 입력 스냅샷과 생성 초안을 읽지 않고 작업과 가이드의 조인 결과를 초기화한다.
     * @param jobId 작업 식별자
     * @param guidId 가이드 식별자. 삭제 후 null
     * @param guidTitle 현재 또는 삭제 직전 가이드 제목
     * @param createdAt 작업 접수 시각
     * @param status 작업 실행 상태
     * @param failureReason 실패 분류
     * @param applicationStatus 생성 결과의 반영 상태
     * @param eventId 마지막 상태 변경의 순번
     */
    private GenerationJobSummaryVo(UUID jobId, Long guidId, String guidTitle, Instant createdAt,
                                   GenerationJobStatus status, GenerationJobFailureReason failureReason,
                                   GenerationJobApplicationStatus applicationStatus, long eventId) {
        this.jobId = jobId;
        this.guidId = guidId;
        this.guidTitle = guidTitle == null || guidTitle.isBlank() ? "삭제된 가이드" : guidTitle;
        this.createdAt = createdAt;
        this.status = status;
        this.failureReason = failureReason;
        this.applicationStatus = applicationStatus;
        this.eventId = eventId;
    }
}

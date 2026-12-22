package com.moon.catchup.domain.generation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import lombok.Getter;

/**
 * 요청자에게 공개할 작업 상태와 접수 당시 대상 위치를 보관한다.
 * <p>성공한 경우에만 반영 상태와 대상 순서의 초안을, 실패한 경우에만 실패 분류를 제공한다.
 */
@Getter
public final class GenerationJobStatusVo {
    private final UUID jobId;
    private final long documentId;
    private final Instant requestedDocumentUpdatedAt;
    private final List<GenerationTargetVo> targetList;
    private final GenerationJobStatus status;
    private final GenerationJobApplicationStatus applicationStatus;
    private final List<String> draftContentList;
    private final List<GenerationEvidenceVo> evidenceList;
    private final GenerationJobFailureReason failureReason;

    /**
     * 입력 복사본에서 대상 위치만 추출하고 실행 상태에 해당하는 결과를 읽는다.
     * @param job 소유 확인을 마친 생성 작업
     */
    private GenerationJobStatusVo(GenerationJobEntity job) {
        this.jobId = job.getJobId();
        this.documentId = job.getDocumentId();
        this.requestedDocumentUpdatedAt = job.getRequestedDocumentUpdatedAt();
        this.targetList = job.getInput().getTargetList().stream()
                .map(target -> target.getCurrent().getPosition()).toList();
        this.status = job.getStatus();
        boolean succeeded = this.status == GenerationJobStatus.SUCCEEDED;
        this.applicationStatus = succeeded ? job.getApplicationStatus() : null;
        this.draftContentList = succeeded ? job.getDraftContentList() : List.of();
        this.evidenceList = succeeded ? job.getEvidenceList() : null;
        this.failureReason = this.status == GenerationJobStatus.FAILED ? job.getFailureReason() : null;
    }

    /**
     * 저장한 작업을 요청자용 조회 결과로 변환한다.
     * @param job 소유 확인을 마친 생성 작업
     * @return 입력 본문과 요청자·연결 식별자를 제외한 작업 상태
     */
    public static GenerationJobStatusVo from(GenerationJobEntity job) {
        return new GenerationJobStatusVo(job);
    }
}

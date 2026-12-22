package com.moon.catchup.service.generation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.generation.dto.SourceClarificationRequest;
import com.moon.catchup.domain.generation.GenerationEvidenceVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobApplicationStatus;
import com.moon.catchup.domain.generation.GenerationJobChanged;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobFailureReason;
import com.moon.catchup.domain.generation.GenerationJobStatus;
import com.moon.catchup.domain.generation.GenerationQualityVo;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidDesignVo;
import com.moon.catchup.repository.generation.GenerationEventRepository;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.service.guid.GuidService;
import com.moon.catchup.service.guid.PortfolioReferenceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 가이드 생성 작업의 접수, 선점과 생성 결과를 기록한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class GenerationJobStorageService {
    private final GenerationJobRepository generationJobRepository;
    private final SourceClarificationService sourceClarificationService;
    private final GenerationEventRepository generationEventRepository;
    private final GuidRepository guidRepository;
    private final GuidService guidService;
    private final PortfolioReferenceService portfolioReferenceService;
    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 접수 트랜잭션에서 대기 작업을 저장하고 작업 UUID를 반환한다.
     *
     * <p>요청자, 가이드, 정규화한 대상 집합이 같은 대기 또는 실행 작업과는 중복된다.
     * 연결이나 가이드 기준 시각이 달라도 동일하게 판정한다. 대상 집합이 다르거나 기존 작업이
     * 종료 상태로 커밋된 뒤에는 다시 저장할 수 있다. 접수 이벤트는 커밋 이후 워커를 깨운다.
     *
     * @param requesterId 신뢰된 내부 호출자가 결정한 요청자 UUID
     * @param connectionId 접수 시 고정한 연결 UUID
     * @param input 검증한 가이드 기준 시각과 대상별 입력 복사본
     * @return 새 대기 작업의 UUID
     * @throws ApiException 삭제가 먼저 완료되어 가이드가 사라진 경우
     * @throws DataIntegrityViolationException 활성 중복 요청 등 DB 제약을 위반한 경우
     * @throws IllegalArgumentException 입력 가이드 식별자 또는 대상 목록이 올바르지 않은 경우
     * @throws NullPointerException 필수 식별자, 입력 또는 기준 수정 시각이 없는 경우
     */
    @Transactional
    public UUID create(UUID requesterId, UUID connectionId, GenerationInputVo input) {
        if (CurrentUser.id() != null && !requesterId.equals(CurrentUser.id())) {
            throw new ApiException(ErrorCode.GUID_NOT_FOUND);
        }
        this.guidRepository.findForShareByGuidId(input.getDocumentId())
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));
        GenerationJobEntity job = this.generationJobRepository.saveAndFlush(
                new GenerationJobEntity(requesterId, connectionId, input));
        this.publishChange(job);
        UUID jobId = job.getJobId();
        this.applicationEventPublisher.publishEvent(new JobQueued(jobId));
        return jobId;
    }

    /**
     * 대기 작업 한 건을 선점하고 실행 상태를 독립 트랜잭션에서 커밋한다.
     *
     * @return 선점한 작업 또는 잠글 수 있는 대기 작업이 없으면 빈 값
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<GenerationJobEntity> claimNextQueued() {
        Optional<GenerationJobEntity> queuedJob = this.generationJobRepository.findNextQueuedForUpdate();
        queuedJob.ifPresent(job -> {
            job.markRunning();
            this.publishChange(job);
        });
        return queuedJob;
    }

    /**
     * 실행 중인 작업의 전체 결과를 검증하고 선택 본문과 완료 상태를 한 번에 커밋한다.
     *
     * <p>구조 오류는 작업만 실패 처리한다. 사실 키를 접수한 소스와 대조해 근거가 없는 항목은 생략한다.
     * 비어 있는 결과는 기존 본문을 변경하지 않는다. 잠근 가이드의 DB 수정 시각이 접수 시각과
     * 다르거나 가이드가 삭제되면 초안만 보존한다. 중복 완료 시 작업의 버전 충돌로
     * 뒤늦은 트랜잭션의 본문 변경도 함께 롤백한다.
     *
     * @param event 선점한 작업과 생성된 문단 목록
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void applyDraft(GenerationJobExecutor.DraftGenerated event) {
        GenerationJobEntity job = this.findOwnedJob(event.jobId()).orElse(null);
        if (job == null || job.getStatus() != GenerationJobStatus.RUNNING) {
            return;
        }
        GenerationInputVo input = job.getInput();
        List<GenerationTargetInputVo> targetList = input.getTargetList();
        if (!event.matchesTargets(targetList.size())) {
            log.warn("Invalid generation result jobId={} stage=validate", event.jobId());
            job.markFailed(GenerationJobFailureReason.GENERATION_FAILED);
            this.publishChange(job);
            return;
        }

        List<String> draftList = new ArrayList<>();
        List<GenerationEvidenceVo> evidenceList = new ArrayList<>();
        List<GuidBodyVo> bodyList = new ArrayList<>();
        for (int index = 0; index < targetList.size(); index++) {
            GenerationTargetVo position = targetList.get(index).getCurrent().getPosition();
            int targetId = position.getBlockId() == null ? position.getParagraphId() : position.getBlockId();
            GenerationEvidence evidence = new GenerationEvidence(targetList.get(index));
            String text = evidence.resolve(event.paragraphList().get(index).getParagraph());
            if (text.codePointCount(0, text.length()) > GenerationJobExecutor.DraftGenerated.MAX_CODE_POINTS) {
                throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
            }
            GenerationQualityVo quality = event.reports().get(position);
            if (quality != null && !quality.getRemaining().isEmpty()) text = "";
            draftList.add(text);
            evidenceList.add(evidence.result().withQuality(quality));
            if (!text.isBlank()) bodyList.add(GuidBodyVo.of(position.getPageNumber(), targetId, text));
        }
        boolean applied = !bodyList.isEmpty() && job.getGuidId() != null && (input.getRegenerationMode() == null
                ? this.guidService.updateGeneratedBodies(job.getDocumentId(), input.getGuidType(),
                        job.getRequestedDocumentUpdatedAt(), bodyList)
                : this.guidService.updateGeneratedBodies(job.getDocumentId(), input.getGuidType(),
                        job.getRequestedDocumentUpdatedAt(), bodyList, true));
        this.recordResult(job, evidenceList, applied);
        job.markSucceeded(applicationStatus(bodyList, applied), draftList);
        this.publishChange(job);
    }

    /**
     * 모든 블록의 생성이 끝난 포트폴리오만 본문·디자인·작업 상태를 한 번에 저장한다.
     * @param jobId 실행 작업
     * @param design 검증을 거친 페이지 변경 사항
     * @param bodyList 입력 순서로 정렬한 블록별 본문
     * @param evidenceList 블록별 출처와 생략 여부
     * @throws IllegalArgumentException 결과와 접수 대상이 일치하지 않는 경우
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void applyPortfolio(UUID jobId, GuidDesignVo design, List<GuidBodyVo> bodyList,
                               List<GenerationEvidenceVo> evidenceList) {
        GenerationJobEntity job = this.findOwnedJob(jobId).orElse(null);
        if (job == null || job.getStatus() != GenerationJobStatus.RUNNING) return;
        GenerationInputVo input = job.getInput();
        if (input.getPortfolio() == null || input.getTargetList().size() != bodyList.size()) {
            throw new IllegalArgumentException("Unexpected portfolio draft size");
        }
        for (int index = 0; index < bodyList.size(); index++) {
            GenerationTargetVo position = input.getTargetList().get(index).getCurrent().getPosition();
            GuidBodyVo body = bodyList.get(index);
            if (body.getPageNumber() != position.getPageNumber() || body.getTargetId() != position.getBlockId()) {
                throw new IllegalArgumentException("Unexpected portfolio target");
            }
        }
        List<GuidBodyVo> changedBodyList = bodyList.stream().filter(body -> !body.getText().isBlank()).toList();
        List<UUID> referenceIdList = input.getPortfolio().getReferenceIdList();
        boolean applied = !changedBodyList.isEmpty() && job.getGuidId() != null && (input.getRegenerationMode() == null
                ? this.guidService.updateGeneratedPortfolio(job.getDocumentId(), job.getRequestedDocumentUpdatedAt(),
                        referenceIdList, design, changedBodyList)
                : this.guidService.updateGeneratedPortfolio(job.getDocumentId(), job.getRequestedDocumentUpdatedAt(),
                        referenceIdList, design, changedBodyList, true));
        this.recordResult(job, applied ? evidenceList : evidenceList.stream()
                .map(evidence -> GenerationEvidenceVo.of(evidence.getSourceFacts(), evidence.isOmitted())
                        .withQuality(evidence.getQuality())).toList(), applied);
        job.markSucceeded(applicationStatus(changedBodyList, applied), bodyList.stream().map(GuidBodyVo::getText).toList());
        this.publishChange(job);
    }

    /**
     * 근거 부족으로 쓰기를 시도하지 않은 경우와 편집 충돌을 구분한다.
     * @param bodyList 검증을 통과한 본문
     * @param applied 가이드 반영 여부
     * @return 반영 결과
     */
    private static GenerationJobApplicationStatus applicationStatus(List<GuidBodyVo> bodyList, boolean applied) {
        if (bodyList.isEmpty()) return GenerationJobApplicationStatus.OMITTED;
        return applied ? GenerationJobApplicationStatus.APPLIED : GenerationJobApplicationStatus.EDIT_CONFLICT;
    }

    /**
     * 실행 실패를 독립 트랜잭션에 기록한다.
     *
     * @param jobId 선점한 작업 UUID
     * @param failureReason 공개 가능한 실패 분류
     * @throws java.util.NoSuchElementException 작업이 존재하지 않는 경우
     * @throws IllegalStateException 실행 중인 작업이 아닌 경우
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(UUID jobId, GenerationJobFailureReason failureReason) {
        GenerationJobEntity job = this.findOwnedJob(jobId).orElseThrow();
        job.markFailed(failureReason);
        this.publishChange(job);
    }

    /**
     * 보정 호출 직전 소유권과 작업 상태 및 접수 당시 버전을 다시 확인한다.
     * @param job 선점한 작업
     * @return 같은 요청자의 실행 중인 작업이고 원본이 그대로인지 여부
     */
    @Transactional(readOnly = true)
    public boolean canCorrect(GenerationJobEntity job) {
        return this.findOwnedJob(job.getJobId())
                .filter(current -> current.getStatus() == GenerationJobStatus.RUNNING && current.getGuidId() != null)
                .filter(current -> current.getInput().getPortfolio() == null
                        || this.portfolioReferenceService.getReferenceIds(current.getGuidId())
                                .equals(current.getInput().getPortfolio().getReferenceIdList()))
                .map(current -> this.guidService.get(current.getGuidId()).getUpdatedAt()
                        .equals(current.getRequestedDocumentUpdatedAt())).orElse(false);
    }

    /**
     * 보정 중 연결이 끊기거나 응답이 잘못된 경우 생성 원문 없이 진단만 저장한다.
     * @param jobId 작업 식별자
     * @param reason 공개 실패 사유
     * @param reports 위치별 진단
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failWithQuality(UUID jobId, GenerationJobFailureReason reason,
                                Map<GenerationTargetVo, GenerationQualityVo> reports) {
        GenerationJobEntity job = this.findOwnedJob(jobId).orElseThrow();
        job.recordEvidence(job.getInput().getTargetList().stream().map(target ->
                GenerationEvidenceVo.of(Map.of(), false).withQuality(reports.get(target.getCurrent().getPosition()))).toList());
        job.markFailed(reason);
        this.publishChange(job);
    }

    /**
     * 실행·완료 시 현재 요청자의 작업만 처리하며 시스템에서 처리하는 기존 작업은 ID로 읽는다.
     * @param jobId 작업 식별자
     * @return 해당 요청자의 작업
     */
    private Optional<GenerationJobEntity> findOwnedJob(UUID jobId) {
        UUID requesterId = CurrentUser.id();
        return requesterId == null ? this.generationJobRepository.findById(jobId)
                : this.generationJobRepository.findByJobIdAndRequesterId(jobId, requesterId);
    }

    /**
     * 작업 상태와 재접속 기준 번호를 같은 트랜잭션에 저장하고 커밋 후 알림을 예약한다.
     * @param job 새 상태를 반영한 영속 작업
     */
    private void publishChange(GenerationJobEntity job) {
        job.assignEventId(this.generationEventRepository.nextEventId(job.getRequesterId()));
        this.applicationEventPublisher.publishEvent(new GenerationJobChanged(job.getRequesterId()));
    }

    /**
     * 접수 커밋 후 실행기에 알릴 내부 이벤트를 나타낸다.
     *
     * @param jobId 접수된 작업 UUID
     */
    public record JobQueued(UUID jobId) {
    }

    /**
     * 완료한 작업의 질문을 검증하고 원본 동의분과 새 생성 입력을 함께 확정한다.
     * @param requesterId 로그인 사용자
     * @param connectionId 현재 연결
     * @param input 최신 가이드의 선택 위치
     * @param clarification 필드별 답변
     * @return 새 생성 작업 UUID
     * @throws ApiException 이전 결과나 원본이 달라졌거나 허용하지 않은 답변인 경우
     */
    @Transactional
    public UUID createClarified(UUID requesterId, UUID connectionId, GenerationInputVo input,
                                SourceClarificationRequest clarification) {
        GenerationJobEntity previous = this.generationJobRepository
                .findByJobIdAndRequesterId(clarification.getJobId(), requesterId)
                .orElseThrow(() -> new ApiException(ErrorCode.GENERATION_JOB_NOT_FOUND));
        this.guidRepository.findForShareByGuidId(input.getDocumentId())
                .filter(guid -> guid.getUpdatedAt().equals(input.getRequestedDocumentUpdatedAt()))
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_BODY_CONFLICT));
        GenerationInputVo clarified = this.sourceClarificationService.apply(previous, input, clarification);
        return this.create(requesterId, connectionId, clarified);
    }

    /**
     * 반영 시에는 DB 정밀도의 저장 시각, 생략 시에는 접수 시각을 근거에 남긴다.
     * @param job 완료할 작업
     * @param evidenceList 위치별 근거
     * @param applied 실제 반영 성공 여부
     */
    private void recordResult(GenerationJobEntity job, List<GenerationEvidenceVo> evidenceList, boolean applied) {
        Instant updatedAt = applied ? this.guidRepository.getStoredUpdatedAt(job.getDocumentId())
                : job.getRequestedDocumentUpdatedAt();
        job.recordEvidence(evidenceList.stream().map(item -> item.withResultUpdatedAt(updatedAt)).toList());
    }
}

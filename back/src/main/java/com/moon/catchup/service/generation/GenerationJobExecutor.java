package com.moon.catchup.service.generation;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.ai.AiGeneratedParagraphVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobFailureReason;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.json.JsonMapper;

/** 커밋된 대기 작업을 선점한 뒤 저장된 입력과 고정 연결로 AI 초안을 생성한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class GenerationJobExecutor {
    private static final int WORKER_COUNT = 2;
    private static final int QUEUE_CAPACITY = 2;

    private final GenerationJobStorageService generationJobStorageService;
    private final AiParagraphGenerationProvider aiParagraphGenerationProvider;
    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 접수 커밋 또는 복구 스캔 때 대기 작업 선점·생성 루프를 제출한다.
     * 동시에 2개를 실행하고 2개까지 대기시킨다. 포화로 거절된 제출은 이후 실행 또는 스캔으로 복구한다.
     */
    private final ExecutorService generationExecutorService = new ThreadPoolExecutor(
            WORKER_COUNT, WORKER_COUNT, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(QUEUE_CAPACITY),
            Thread.ofPlatform().name("generation-job-", 1).factory());

    /**
     * 접수가 커밋되면 비동기 실행을 요청한다.
     *
     * @param event 커밋에 성공한 접수 이벤트
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onJobQueued(GenerationJobStorageService.JobQueued event) {
        this.submitWorker("afterCommit", event.jobId());
    }

    /**
     * 기본 5초 간격으로 누락된 접수 이벤트와 재시작 전에 남은 대기 건을 복구한다.
     *
     * <p>첫 실행과 이후 반복 간격은 {@code catchup.generation.recovery-delay}로 설정한다.
     * 워커가 QUEUED 행만 조회하며 RUNNING 작업은 원격 요청 여부를 알 수 없어 자동 재실행하지 않는다.
     * 제출 거절 또는 선점 오류가 난 대기 건은 이후 스캔에서 다시 시도한다.
     */
    @Scheduled(initialDelayString = "${catchup.generation.recovery-delay:5s}",
            fixedDelayString = "${catchup.generation.recovery-delay:5s}")
    public void recoverQueuedJobs() {
        for (int workerIndex = 0; workerIndex < WORKER_COUNT; workerIndex++) {
            this.submitWorker("recovery", null);
        }
    }

    /**
     * 실행기에 워커를 제출하고 포화되면 다음 복구 스캔에 맡긴다.
     *
     * @param trigger 커밋 이벤트 또는 정기 복구
     * @param jobId 워커를 깨운 작업 UUID 또는 정기 복구이면 null
     */
    private void submitWorker(String trigger, UUID jobId) {
        try {
            this.generationExecutorService.execute(this::drainQueuedJobs);
        } catch (RejectedExecutionException e) {
            log.debug("Generation worker submission deferred stage=submit trigger={} jobId={}", trigger, jobId);
        } catch (RuntimeException e) {
            log.error("Generation worker submission failed stage=submit trigger={} jobId={} exceptionType={}",
                    trigger, jobId, e.getClass().getSimpleName());
        }
    }

    /** 대기 행을 하나씩 선점하며 남은 행이 없거나 스레드가 중단되면 종료한다. */
    private void drainQueuedJobs() {
        while (!Thread.currentThread().isInterrupted()) {
            Optional<GenerationJobEntity> claimedJob;
            try {
                claimedJob = this.generationJobStorageService.claimNextQueued();
            } catch (RuntimeException e) {
                log.warn("Generation job claim deferred stage=claim exceptionType={}", e.getClass().getSimpleName());
                return;
            }
            if (claimedJob.isEmpty()) {
                return;
            }
            this.executeJob(claimedJob.orElseThrow());
        }
    }

    /**
     * 선점 트랜잭션이 끝난 작업을 실행하고, 전체 초안 이벤트를 발행하거나 생성 실패를 저장한다.
     *
     * @param job 선점을 커밋한 실행 작업
     */
    private void executeJob(GenerationJobEntity job) {
        List<AiGeneratedParagraphVo> paragraphList;
        try {
            paragraphList = this.generateParagraphs(job);
        } catch (ApiException e) {
            GenerationJobFailureReason reason = switch (e.getCode()) {
                case AI_CONNECTION_UNAVAILABLE, AI_CONNECTION_NOT_REGISTERED, AI_GENERATION_PLAN_ACCESS_REQUIRED ->
                    GenerationJobFailureReason.CONNECTION_UNAVAILABLE;
                case AI_GENERATION_USAGE_LIMIT -> GenerationJobFailureReason.USAGE_LIMIT_REACHED;
                default -> GenerationJobFailureReason.GENERATION_FAILED;
            };
            log.warn("Generation job failed jobId={} stage=generate failureReason={} code={}",
                    job.getJobId(), reason, e.getCode());
            this.recordFailure(job.getJobId(), reason);
            return;
        } catch (RuntimeException e) {
            log.error("Generation job failed jobId={} stage=generate exceptionType={}",
                    job.getJobId(), e.getClass().getSimpleName());
            this.recordFailure(job.getJobId(), GenerationJobFailureReason.GENERATION_FAILED);
            return;
        }
        try {
            this.applicationEventPublisher.publishEvent(new DraftGenerated(job.getJobId(), paragraphList));
            log.info("Generation draft event published jobId={} stage=publish", job.getJobId());
        } catch (RuntimeException e) {
            log.error("Generation draft event failed jobId={} stage=publish exceptionType={}",
                    job.getJobId(), e.getClass().getSimpleName());
        }
    }

    /**
     * 생성 실패를 저장하고 DB에 기록할 수 없으면 식별자와 안전한 분류로 장애를 남긴다.
     *
     * @param jobId 실행 작업 UUID
     * @param reason 공개 가능한 생성 실패 분류
     */
    private void recordFailure(UUID jobId, GenerationJobFailureReason reason) {
        try {
            this.generationJobStorageService.markFailed(jobId, reason);
        } catch (RuntimeException e) {
            log.error("Generation job failure state could not be stored jobId={} stage=recordFailure "
                    + "failureReason={} exceptionType={}", jobId, reason, e.getClass().getSimpleName());
        }
    }

    /**
     * 접수 시 저장된 입력과 연결을 사용해 대상별 초안을 가이드 순서로 생성한다.
     *
     * @param job 선점을 커밋한 실행 작업
     * @return 제공자가 반환한 대상별 초안
     * @throws ApiException 고정 연결의 자격 또는 제공자 호출에 문제가 생긴 경우
     */
    private List<AiGeneratedParagraphVo> generateParagraphs(GenerationJobEntity job) {
        GenerationInputVo input = job.getInput();
        List<AiGeneratedParagraphVo> paragraphList = new ArrayList<>();
        for (GenerationTargetInputVo target : input.getTargetList()) {
            UUID targetId = UUID.nameUUIDFromBytes(
                    (job.getJobId() + ":" + paragraphList.size()).getBytes(StandardCharsets.UTF_8));
            String prompt = """
                    저장된 대상의 작성 지침과 소재에 맞춰 대상 본문을 한 문단으로 작성하세요.
                    참고 문맥은 대상 본문 작성에만 사용하고 결과 문단만 반환하세요.
                    가이드 제목: %s
                    가이드 유형: %s
                    대상 입력: %s
                    참고 문맥: %s
                    """.formatted(input.getTitle(), input.getGuidType(),
                    JsonMapper.shared().writeValueAsString(target),
                    JsonMapper.shared().writeValueAsString(input.getContextList()));
            paragraphList.add(this.aiParagraphGenerationProvider.generate(
                    job.getRequesterId(), job.getConnectionId(), targetId, prompt));
        }
        return paragraphList;
    }

    /** 종료 시 새 제출과 추가 선점을 중단하고 실행 중 워커에 인터럽트를 전달한다. */
    @PreDestroy
    public void stop() {
        this.generationExecutorService.shutdownNow();
    }

    /**
     * 본문 검증과 최종 상태 기록을 담당할 내부 소비자에게 가이드 초안을 전달한다.
     *
     * <p>목록은 저장된 입력 대상 순서다. 제공자 상관 ID는 작업 UUID와 0부터 시작하는
     * 목록 순번으로 계산한다. 이벤트 발행 시 DB의 작업 상태는 RUNNING이다.
     *
     * @param jobId 선점한 생성 작업 UUID
     * @param paragraphList 제공자가 반환한 전체 대상의 문단 목록
     */
    public record DraftGenerated(UUID jobId, List<AiGeneratedParagraphVo> paragraphList) {
        public DraftGenerated {
            paragraphList = List.copyOf(paragraphList);
        }
    }
}

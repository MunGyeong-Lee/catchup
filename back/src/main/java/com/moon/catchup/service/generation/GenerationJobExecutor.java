package com.moon.catchup.service.generation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.JobUserScope;
import com.moon.catchup.domain.ai.AiGeneratedParagraphVo;
import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobFailureReason;
import com.moon.catchup.domain.generation.GenerationQualityVo;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import com.moon.catchup.service.export.PdfDocumentExportRenderer;
import com.moon.catchup.service.guid.GuidService;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.dao.OptimisticLockingFailureException;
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
    private final JobUserScope jobUserScope;
    private final AiParagraphGenerationProvider aiParagraphGenerationProvider;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final PortfolioGenerator portfolioGenerator;
    private final GuidService guidService;
    private final PdfDocumentExportRenderer pdfDocumentExportRenderer;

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
            GenerationJobEntity job = claimedJob.orElseThrow();
            this.jobUserScope.runAs(job.getRequesterId(), () -> this.executeJob(job));
        }
    }

    /**
     * 작업에 고정된 요청자로 AI 호출과 동기 완료 이벤트 처리, 실패 기록까지 실행한다.
     *
     * @param job 선점을 커밋한 실행 작업
     */
    private void executeJob(GenerationJobEntity job) {
        GenerationQuality quality = new GenerationQuality(() -> this.generationJobStorageService.canCorrect(job));
        List<AiGeneratedParagraphVo> paragraphList;
        try {
            GenerationInputVo input = job.getInput();
            if (input.getPortfolio() != null) {
                this.portfolioGenerator.generate(job, input, quality);
                return;
            }
            paragraphList = this.generateParagraphs(job, input, quality);
        } catch (ApiException e) {
            GenerationJobFailureReason reason = switch (e.getCode()) {
                case AI_CONNECTION_UNAVAILABLE, AI_CONNECTION_NOT_REGISTERED, AI_GENERATION_PLAN_ACCESS_REQUIRED ->
                    GenerationJobFailureReason.CONNECTION_UNAVAILABLE;
                case AI_GENERATION_USAGE_LIMIT -> GenerationJobFailureReason.USAGE_LIMIT_REACHED;
                default -> GenerationJobFailureReason.GENERATION_FAILED;
            };
            log.warn("Generation job failed jobId={} stage=generate failureReason={} code={}",
                    job.getJobId(), reason, e.getCode());
            this.recordFailure(job.getJobId(), reason, quality);
            return;
        } catch (RuntimeException e) {
            log.error("Generation job failed jobId={} stage=generate exceptionType={}",
                    job.getJobId(), e.getClass().getSimpleName());
            this.recordFailure(job.getJobId(), GenerationJobFailureReason.GENERATION_FAILED, quality);
            return;
        }
        try {
            this.applicationEventPublisher.publishEvent(new DraftGenerated(job.getJobId(), paragraphList, quality.reports()));
            log.info("Generation draft event published jobId={} stage=publish", job.getJobId());
        } catch (RuntimeException e) {
            log.error("Generation draft event failed jobId={} stage=publish exceptionType={}",
                    job.getJobId(), e.getClass().getSimpleName());
            this.recordFailure(job.getJobId(), GenerationJobFailureReason.GENERATION_FAILED, quality);
        }
    }

    /**
     * 생성 실패를 저장하고 DB에 기록할 수 없으면 식별자와 안전한 분류로 장애를 남긴다.
     *
     * @param jobId 실행 작업 UUID
     * @param quality 보정 중 실패한 경우 위치별 기록
     * @param reason 공개 가능한 생성 실패 분류
     */
    private void recordFailure(UUID jobId, GenerationJobFailureReason reason, GenerationQuality quality) {
        try {
            if (quality != null && !quality.reports().isEmpty()) {
                this.generationJobStorageService.failWithQuality(jobId, reason, quality.reports());
            } else {
                this.generationJobStorageService.markFailed(jobId, reason);
            }
        } catch (RuntimeException e) {
            log.error("Generation job failure state could not be stored jobId={} stage=recordFailure "
                    + "failureReason={} exceptionType={}", jobId, reason, e.getClass().getSimpleName());
        }
    }

    /**
     * 접수 시 저장된 입력과 연결을 사용해 자기소개서는 문항별로, 그리드는 블록별로 생성한다.
     *
     * @param job 선점을 커밋한 실행 작업
     * @param quality 작업 전체의 보정 한도와 진단
     * @param input 저장된 입력 스냅샷
     * @return 제공자가 반환한 대상별 초안
     * @throws ApiException 고정 연결의 자격 또는 제공자 호출에 문제가 생긴 경우
     */
    private List<AiGeneratedParagraphVo> generateParagraphs(GenerationJobEntity job, GenerationInputVo input,
                                                              GenerationQuality quality) {
        if (input.getGuidType() == GuidType.COVER_LETTER) {
            return new CoverLetterGenerator(this.aiParagraphGenerationProvider).generate(job, input, quality);
        }
        List<AiGeneratedParagraphVo> paragraphList = new ArrayList<>();
        GridGuidContentVo grid = null;
        for (GenerationTargetInputVo target : input.getTargetList()) {
            UUID targetId = targetId(job.getJobId(), paragraphList.size());
            String prompt = """
                    저장된 대상의 작성 지침과 소재에 맞춰 공백 포함 %d자 이내의 한 문단으로 작성하세요.
                    문장마다 근거 키를 표시한 결과 문단 한 줄만 반환하세요. 참고 문맥은 표현에만 사용하세요.
                    가이드 제목: %s
                    가이드 유형: %s
                    대상 입력: %s
                    참고 문맥: %s
                    """.formatted(DraftGenerated.MAX_CODE_POINTS, input.getTitle(), input.getGuidType(),
                    JsonMapper.shared().writeValueAsString(GenerationEvidence.writingContext(target)),
                    JsonMapper.shared().writeValueAsString(input.getContextList()));
            if (!input.getInstructions().isBlank()) prompt += "추가 요청: " + input.getInstructions();
            prompt += "\n" + new GenerationEvidence(target).instructions();
            GenerationQuality.Check check = quality.check(target.getCurrent().getPosition());
            String request = prompt;
            while (true) {
                AiGeneratedParagraphVo paragraph = this.aiParagraphGenerationProvider.generate(
                        job.getRequesterId(), job.getConnectionId(), targetId, request);
                check.begin();
                GenerationEvidence evidence = new GenerationEvidence(target);
                String text = evidence.resolve(paragraph.getParagraph());
                check.inspect(evidence, text, !paragraphList.isEmpty(), 0);
                if (paragraph.getParagraph().codePointCount(0, paragraph.getParagraph().length())
                        > DraftGenerated.MAX_CODE_POINTS) {
                    check.reject("잘림 · 본문이 2,000자를 초과해요.");
                } else if (!text.isBlank() && job.getGuidId() != null) {
                    if (grid == null) grid = (GridGuidContentVo) this.guidService.get(job.getGuidId()).getContent();
                    if (this.exceedsGrid(grid, target.getCurrent().getPosition(), text)) {
                        check.reject("잘림 · 출력 영역의 너비나 높이를 초과해요.");
                    }
                }
                if (check.accept(text) || !evidence.hasFacts() || !check.retry()) {
                    if (!text.isBlank() && check.hasRemaining()) {
                        throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
                    }
                    paragraphList.add(paragraph);
                    break;
                }
                request = prompt + check.instructions();
            }
        }
        return paragraphList;
    }

    /**
     * 고정 그리드의 행 수와 배치를 유지하며 대상 본문만 출력 렌더러로 검사한다.
     * @param grid 저장된 템플릿 복사본
     * @param position 요청 위치
     * @param text 근거 검증을 마친 본문
     * @return PDF와 DOCX가 사용하는 출력 경계 초과 여부
     * @throws ApiException 출력 글꼴을 읽지 못한 경우
     */
    private boolean exceedsGrid(GridGuidContentVo grid, GenerationTargetVo position, String text) {
        GridTemplatePageVo page = grid.getTemplateStructure().getPages().get(position.getPageNumber() - 1);
        int rows = 16;
        GridTemplateBlockVo selected = null;
        for (GridTemplateBlockVo block : page.getBlocks()) {
            rows = Math.max(rows, block.getPlacement().getRow() - 1 + block.getPlacement().getRowSpan());
            if (block.getId() == position.getBlockId().intValue()) selected = block;
        }
        if (selected == null) throw new ApiException(ErrorCode.GUID_BODY_CONFLICT);
        TextVo element = TextVo.of(text, selected.getPlacement(), selected.getId());
        PageVo candidate = PageVo.of(page.getOrientation(), List.of(element), position.getPageNumber(), rows,
                page.getDesign());
        try {
            return !this.pdfDocumentExportRenderer.inspect(DocumentExportInputVo.of("검사", List.of(candidate))).isEmpty();
        } catch (IOException exception) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
    }

    /**
     * 생성 결과를 독립 트랜잭션에서 반영하고 저장 실패 시 롤백 후 실패 상태를 기록한다.
     * 낙관적 잠금 충돌 시 새 트랜잭션에서 한 번 재조회한다. 이미 완료한 작업은 유지한다.
     *
     * @param event 제공자의 전체 생성 결과
     */
    @EventListener
    public void onDraftGenerated(DraftGenerated event) {
        try {
            try {
                this.generationJobStorageService.applyDraft(event);
            } catch (OptimisticLockingFailureException e) {
                log.info("Rechecking concurrent draft completion jobId={} stage=apply", event.jobId());
                this.generationJobStorageService.applyDraft(event);
            }
        } catch (RuntimeException e) {
            log.error("Draft application failed jobId={} stage=apply exceptionType={}",
                    event.jobId(), e.getClass().getSimpleName());
            this.recordFailure(event.jobId(), GenerationJobFailureReason.GENERATION_FAILED, null);
        }
    }

    /**
     * 작업과 대상 순번으로 제공자 요청과 응답 검증에 사용할 동일한 ID를 만든다.
     * @param jobId 작업 식별자
     * @param index 0부터 시작하는 대상 순번
     * @return 대상 상관 ID
     */
    protected static UUID targetId(UUID jobId, int index) {
        return UUID.nameUUIDFromBytes((jobId + ":" + index).getBytes(StandardCharsets.UTF_8));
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
     * @param reports 문제가 발견된 위치의 진단
     * @param paragraphList 제공자가 반환한 전체 대상의 문단 목록
     */
    public record DraftGenerated(UUID jobId, List<AiGeneratedParagraphVo> paragraphList,
                                 Map<GenerationTargetVo, GenerationQualityVo> reports) {
        public DraftGenerated(UUID jobId, List<AiGeneratedParagraphVo> paragraphList) {
            this(jobId, paragraphList, Map.of());
        }

        protected static final int MAX_CODE_POINTS = 2_000;

        public DraftGenerated {
            paragraphList = List.copyOf(paragraphList);
            reports = Map.copyOf(reports);
        }

        /**
         * 접수 순서별 ID를 대조해 누락·추가·중복·순서 변경을 거부한다.
         * {@link AiGeneratedParagraphVo}가 앞뒤 공백을 제거하고 검증한 비어 있지 않은
         * 한 문단을 내부 공백 포함 유니코드 코드 포인트로 최대 2,000자까지 허용한다.
         * @param targetCount 저장된 입력의 대상 수
         * @return 전체 결과가 반영 가능한지 여부
         */
        public boolean matchesTargets(int targetCount) {
            if (this.paragraphList.size() != targetCount) {
                return false;
            }
            for (int index = 0; index < targetCount; index++) {
                AiGeneratedParagraphVo result = this.paragraphList.get(index);
                String text = result.getParagraph();
                if (!targetId(this.jobId, index).equals(result.getTargetId())
                        || text.codePointCount(0, text.length()) > MAX_CODE_POINTS) {
                    return false;
                }
            }
            return true;
        }
    }
}

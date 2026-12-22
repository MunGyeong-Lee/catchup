package com.moon.catchup.service.source;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.source.SourceAttachmentEntity;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.repository.source.SourceAttachmentRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import com.moon.catchup.service.guid.PortfolioReferenceImages;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/** 커밋된 원본을 분석하고 같은 사용자의 동일 입력에 대한 동시 호출을 한 번으로 합친다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class ReferenceAnalysisWorker {
    public static final int VERSION = 1;
    private final SourceRepository sourceRepository;
    private final SourceAttachmentRepository sourceAttachmentRepository;
    private final SourceAttachmentStorage sourceAttachmentStorage;
    private final AiParagraphGenerationProvider aiParagraphGenerationProvider;
    private final PlatformTransactionManager transactionManager;
    private final ConcurrentHashMap<String, CompletableFuture<Map<String, String>>> pending = new ConcurrentHashMap<>();

    /** 커밋 후 2건 동시 처리, 최대 100건 대기, 초과하면 수동 재시도가 가능한 실패로 기록한다. */
    private final ExecutorService executor = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(100));

    /** 같은 바이트를 재첨부한 경우를 위해 이전 AI 결과와 입력 해시를 작업에 전달한다. */
    @RequiredArgsConstructor
    public static final class Requested {
        private final UUID ownerId;
        private final long sourceId;
        private final UUID job;
        private final boolean refresh;
        private final String previousKey;
        private final Map<String, String> previousResult;
    }

    /**
     * 현재 쓰기 트랜잭션에서 원본과 함께 분석 작업을 예약한다.
     * @param source 저장 또는 잠금이 끝난 소스
     * @param changed 입력 변경이면 캐시 조회, 명시적 재분석이면 새 호출
     * @param publisher 커밋 후 실행할 이벤트 발행기
     */
    public static void schedule(SourceEntity source, boolean changed, ApplicationEventPublisher publisher) {
        if (CurrentUser.id() == null) return;
        String previousKey = source.getAnalysisKey();
        Map<String, String> previousResult = source.getAnalysisResult();
        source.beginAnalysis(VERSION, changed);
        publisher.publishEvent(new Requested(CurrentUser.id(), source.getId(), source.getAnalysisJob(),
                !changed, previousKey, previousResult));
    }

    /**
     * 요청 소유자의 보안 컨텍스트에서 커밋된 작업만 실행한다.
     * @param request 원본 저장이 커밋된 작업
     */
    @TransactionalEventListener
    public void submit(Requested request) {
        try {
            this.executor.execute(() -> CurrentUser.runAs(request.ownerId, () -> analyze(request)));
        } catch (RejectedExecutionException exception) {
            finish(request, "FAILED", null, null);
        }
    }

    /**
     * 외부 통신 중에는 소스 잠금이나 DB 연결을 보유하지 않는다.
     * @param request 소유자와 원본 작업 정보
     */
    private void analyze(Requested request) {
        try {
            SourceEntity source = this.sourceRepository.findById(request.sourceId).orElse(null);
            if (source == null || !request.job.equals(source.getAnalysisJob())) return;
            List<?> scopes = (List<?>) source.getDetails().get("referenceScopes");
            String input = scopes.stream().map(Object::toString).sorted().toList() + "\n"
                    + source.getDetails().getOrDefault("content", "");
            StringBuilder fingerprint = new StringBuilder(VERSION + ":" + digest(input.getBytes(StandardCharsets.UTF_8)));
            List<String> imageList = new ArrayList<>();
            for (SourceAttachmentEntity file : this.sourceAttachmentRepository.getAttachments(request.sourceId)) {
                try (InputStream stream = this.sourceAttachmentStorage.read(file.getObjectKey(), null)) {
                    byte[] bytes = stream.readAllBytes();
                    fingerprint.append(':').append(digest(bytes));
                    imageList.addAll(PortfolioReferenceImages.convert(file.getContentType(), bytes));
                    if (imageList.size() > 50) throw new IOException("Too many reference pages");
                }
            }
            if (this.sourceRepository.findById(request.sourceId)
                    .filter(current -> request.job.equals(current.getAnalysisJob())).isEmpty()) return;
            String key = digest(fingerprint.toString().getBytes(StandardCharsets.UTF_8));
            String ownerKey = request.ownerId + ":" + key;
            CompletableFuture<Map<String, String>> future = new CompletableFuture<>();
            CompletableFuture<Map<String, String>> existing = this.pending.putIfAbsent(ownerKey, future);
            if (existing != null) {
                try {
                    finish(request, "READY", key, existing.join());
                } catch (CompletionException failure) {
                    if (failure.getCause() instanceof ApiException apiException) throw apiException;
                    throw failure;
                }
                return;
            }
            try {
                Map<String, String> result = resolve(request, key, input, imageList);
                future.complete(result);
                finish(request, "READY", key, result);
            } catch (RuntimeException failure) {
                future.completeExceptionally(failure);
                throw failure;
            } finally {
                this.pending.remove(ownerKey, future);
            }
        } catch (ApiException exception) {
            String status = switch (exception.getCode()) {
                case AI_GENERATION_PLAN_ACCESS_REQUIRED -> "DISCONNECTED";
                case AI_GENERATION_USAGE_LIMIT -> "LIMIT";
                default -> "FAILED";
            };
            finish(request, status, null, null);
        } catch (IOException | RuntimeException exception) {
            log.warn("Reference analysis failed sourceId={} reason={}", request.sourceId, exception.getClass().getSimpleName());
            finish(request, "FAILED", null, null);
        }
    }

    /**
     * 명시적 재분석 외에는 해당 사용자의 원본 AI 결과를 우선한다.
     * @param request 작업과 이전 결과
     * @param key 현재 입력 해시
     * @param input 범위와 본문
     * @param imageList 축소한 이미지 목록
     * @return 편집본을 포함하지 않는 분석 결과
     */
    private Map<String, String> resolve(Requested request, String key, String input, List<String> imageList) {
        if (!request.refresh) {
            if (key.equals(request.previousKey)) return request.previousResult;
            SourceEntity cached = this.sourceRepository.getCachedAnalysis(key).orElse(null);
            if (cached != null) return cached.getAnalysisResult();
        }
        return this.aiParagraphGenerationProvider.analyzeReference(input, imageList);
    }

    /**
     * 입력 경계를 유지할 수 있도록 고정 길이로 해시한다.
     * @param bytes 입력 원본
     * @return 원본 이름과 S3 키에 독립적인 내용 해시
     */
    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /**
     * 삭제·교체·재시도 후 도착한 결과를 버리고 편집본은 변경하지 않는다.
     * @param request 커밋된 작업
     * @param status 완료 상태 또는 실패 사유
     * @param key 성공한 분석의 입력 해시
     * @param result 성공한 분석 결과 또는 null
     */
    private void finish(Requested request, String status, String key, Map<String, String> result) {
        TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.executeWithoutResult(ignored -> this.sourceRepository.findForUpdate(request.sourceId)
                .filter(source -> request.job.equals(source.getAnalysisJob()))
                .ifPresent(source -> source.finishAnalysis(status, key, result)));
    }

    /** 종료 시 새 작업 접수를 중지한다. */
    @PreDestroy
    public void shutdown() {
        this.executor.shutdown();
    }
}

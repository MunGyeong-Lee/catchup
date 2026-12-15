package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.CatchupApplication;
import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.ai.AiGeneratedParagraphVo;
import com.moon.catchup.domain.generation.GenerationContextVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobFailureReason;
import com.moon.catchup.domain.generation.GenerationJobStatus;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** PostgreSQL 선점과 커밋 이벤트 및 대기 복구의 비동기 흐름을 검증한다. */
@SpringBootTest(properties = "catchup.generation.recovery-delay=150ms",
        classes = {CatchupApplication.class, GenerationJobExecutionIntegrationTest.TestEvents.class})
@ExtendWith(OutputCaptureExtension.class)
public class GenerationJobExecutionIntegrationTest {
    private static final String SENSITIVE_MESSAGE = "private-credentials-prompt-provider-response";

    private final UUID requesterId = UUID.randomUUID();
    private final UUID connectionId = UUID.randomUUID();

    @MockitoSpyBean private GenerationJobStorageService generationJobStorageService;
    @Autowired private GenerationJobRepository generationJobRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private DraftListener draftListener;
    @MockitoSpyBean private GenerationJobExecutor generationJobExecutor;
    @MockitoBean private AiParagraphGenerationProvider aiParagraphGenerationProvider;

    /** 외부 제공자를 대체하고 AI 호출이 선점 커밋 이후 DB 트랜잭션 밖에서 실행되는지 확인한다. */
    @BeforeEach
    public void stubProvider() {
        this.draftListener.eventQueue.clear();
        when(this.aiParagraphGenerationProvider.generate(eq(this.requesterId), eq(this.connectionId),
                any(UUID.class), anyString())).thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    assertThat(this.jdbcTemplate.queryForObject("""
                            SELECT status FROM generation_jobs WHERE requester_id = ?
                            """, String.class, this.requesterId)).isEqualTo("RUNNING");
                    return AiGeneratedParagraphVo.of(invocation.getArgument(2), "생성 초안");
                });
    }

    /** 작업이 남긴 테스트 데이터만 정리한다. */
    @AfterEach
    public void deleteFixtures() {
        this.jdbcTemplate.update("DELETE FROM generation_jobs WHERE requester_id = ?", this.requesterId);
    }

    /** 커밋하기 전에는 실행하지 않으며 커밋 후 저장한 입력의 결과를 내부 이벤트로 전달한다. */
    @Test
    public void startsOnlyAfterAcceptanceCommits() throws Exception {
        UUID jobId = new TransactionTemplate(this.transactionManager).execute(transaction -> {
            UUID pendingId = this.generationJobStorageService.create(this.requesterId, this.connectionId, createInput());
            verify(this.generationJobExecutor, never()).onJobQueued(any());
            verify(this.aiParagraphGenerationProvider, after(350).never()).generate(any(), any(), any(), anyString());
            return pendingId;
        });

        verify(this.generationJobExecutor).onJobQueued(new GenerationJobStorageService.JobQueued(jobId));
        GenerationJobExecutor.DraftGenerated result = this.draftListener.eventQueue.poll(5, TimeUnit.SECONDS);
        assertThat(result).isNotNull();
        assertThat(result.jobId()).isEqualTo(jobId);
        assertThat(result.paragraphList()).extracting(AiGeneratedParagraphVo::getParagraph).containsExactly("생성 초안");
        verify(this.aiParagraphGenerationProvider, after(350)).generate(eq(this.requesterId),
                eq(this.connectionId), any(UUID.class), contains("문단 지침"));
        assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getStatus())
                .isEqualTo(GenerationJobStatus.RUNNING);
    }

    /** 접수를 롤백하면 커밋 이벤트, 작업 행과 AI 실행이 발생하지 않는다. */
    @Test
    public void neverExecutesARolledBackAcceptance() {
        UUID jobId = new TransactionTemplate(this.transactionManager).execute(transaction -> {
            UUID pendingId = this.generationJobStorageService.create(this.requesterId, this.connectionId, createInput());
            transaction.setRollbackOnly();
            return pendingId;
        });

        verify(this.aiParagraphGenerationProvider, after(350).never()).generate(any(), any(), any(), anyString());
        verify(this.generationJobExecutor, never()).onJobQueued(any());
        assertThat(this.generationJobRepository.findById(jobId)).isEmpty();
    }

    /** 접수 이벤트가 없는 대기 건을 정기 스캔에서 한 번 실행한다. */
    @Test
    public void recoversQueuedJobWithoutAcceptanceEvent() throws Exception {
        GenerationJobEntity job = this.generationJobRepository.saveAndFlush(
                new GenerationJobEntity(this.requesterId, this.connectionId, createInput()));

        GenerationJobExecutor.DraftGenerated result = this.draftListener.eventQueue.poll(5, TimeUnit.SECONDS);
        assertThat(result).isNotNull();
        assertThat(result.jobId()).isEqualTo(job.getJobId());
        verify(this.generationJobExecutor, never()).onJobQueued(any());
        verify(this.aiParagraphGenerationProvider, after(350).times(1)).generate(
                eq(this.requesterId), eq(this.connectionId), any(UUID.class), anyString());
    }

    /** 연결 자격 실패를 작업 상태에 반영하고 결과 이벤트를 발행하지 않는다. */
    @Test
    public void recordsUnavailablePinnedConnection(CapturedOutput output) {
        when(this.aiParagraphGenerationProvider.generate(eq(this.requesterId), eq(this.connectionId),
                any(UUID.class), anyString())).thenThrow(new ApiException(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED,
                        new IllegalStateException(SENSITIVE_MESSAGE)));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, createInput());

        verify(this.aiParagraphGenerationProvider, timeout(5000)).generate(eq(this.requesterId),
                eq(this.connectionId), any(UUID.class), anyString());
        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            GenerationJobEntity failed = this.generationJobRepository.findById(jobId).orElseThrow();
            assertThat(failed.getStatus()).isEqualTo(GenerationJobStatus.FAILED);
            assertThat(failed.getFailureReason()).isEqualTo(GenerationJobFailureReason.CONNECTION_UNAVAILABLE);
        });
        assertThat(this.draftListener.eventQueue).isEmpty();
        assertThat(output.getAll())
                .contains("jobId=" + jobId + " stage=generate failureReason=CONNECTION_UNAVAILABLE "
                        + "code=AI_GENERATION_PLAN_ACCESS_REQUIRED")
                .doesNotContain(SENSITIVE_MESSAGE, this.requesterId.toString(), this.connectionId.toString());
    }

    /** 상태 기록 장애를 생성 장애와 구분하고 예외 메시지를 노출하지 않는다. */
    @Test
    public void logsStatusWriteFailureWithoutSensitiveDetails(CapturedOutput output) {
        doThrow(new IllegalStateException(SENSITIVE_MESSAGE)).when(this.generationJobStorageService)
                .markFailed(any(UUID.class), eq(GenerationJobFailureReason.GENERATION_FAILED));
        when(this.aiParagraphGenerationProvider.generate(eq(this.requesterId), eq(this.connectionId),
                any(UUID.class), anyString())).thenThrow(new IllegalStateException(SENSITIVE_MESSAGE));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, createInput());

        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(output.getAll())
                        .contains("jobId=" + jobId + " stage=generate exceptionType=IllegalStateException",
                                "jobId=" + jobId + " stage=recordFailure failureReason=GENERATION_FAILED "
                                        + "exceptionType=IllegalStateException")
                        .doesNotContain(SENSITIVE_MESSAGE, this.requesterId.toString(), this.connectionId.toString()));
        assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getStatus())
                .isEqualTo(GenerationJobStatus.RUNNING);
    }

    private static GenerationInputVo createInput() {
        GuidVo guid = mock(GuidVo.class);
        when(guid.getGuidId()).thenReturn(1L);
        when(guid.getGuidType()).thenReturn(GuidType.COVER_LETTER);
        when(guid.getTitle()).thenReturn("자기소개서");
        when(guid.getUpdatedAt()).thenReturn(Instant.parse("2026-12-13T10:11:12Z"));
        GenerationContextVo current = GenerationContextVo.of(GenerationTargetVo.ofParagraph(1, 2), "문항", 1, "");
        GenerationTargetInputVo target = GenerationTargetInputVo.of(
                current, List.of(), "", null, "", null, "문항 지침", "문단 지침");
        return GenerationInputVo.of(guid, List.of(target), List.of());
    }

    /** 테스트에서 생성 결과 이벤트를 수집하는 빈을 등록한다. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class TestEvents {
        @Bean
        public DraftListener draftListener() {
            return new DraftListener();
        }
    }

    /** 워커가 발행한 내부 결과 이벤트를 테스트 스레드로 전달한다. */
    public static class DraftListener {
        private final BlockingQueue<GenerationJobExecutor.DraftGenerated> eventQueue = new LinkedBlockingQueue<>();

        @EventListener
        public void onDraftGenerated(GenerationJobExecutor.DraftGenerated event) {
            this.eventQueue.add(event);
        }
    }
}

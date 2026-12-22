package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.CatchupApplication;
import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.ai.AiGeneratedParagraphVo;
import com.moon.catchup.domain.generation.GenerationContextVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobApplicationStatus;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobFailureReason;
import com.moon.catchup.domain.generation.GenerationJobStatus;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationQualityVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.generation.RegenerationMode;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import com.moon.catchup.service.generation.GenerationJobExecutor.DraftGenerated;
import com.moon.catchup.service.guid.GuidService;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** PostgreSQL 선점과 커밋 이벤트 및 대기 복구의 비동기 흐름을 검증한다. */
@SpringBootTest(properties = "catchup.generation.recovery-delay=150ms",
        classes = {CatchupApplication.class, GenerationJobExecutionIntegrationTest.TestEvents.class})
@ExtendWith(OutputCaptureExtension.class)
public class GenerationJobExecutionIntegrationTest {
    private static final String SENSITIVE_MESSAGE = "private-credentials-prompt-provider-response";

    private final UUID requesterId = UUID.randomUUID();
    private final UUID connectionId = UUID.randomUUID();

    private Long guidId;
    private final List<Long> sourceIdList = new ArrayList<>();
    private final Map<String, Long> sourceByContribution = new LinkedHashMap<>();

    /**
     * 모의 제공자가 해당 경험의 기여 문구를 인용한 응답을 만든다.
     * @param text 응답에 사용할 기여
     * @return 근거 키가 포함된 문구
     */
    private String cited(String text) {
        return "[" + this.sourceByContribution.get(text) + ":experience.contribution]" + text;
    }

    /**
     * 응답 JSON의 기여 문구에 테스트 소스의 키를 붙인다.
     * @param response 제공자 응답
     * @return 근거를 포함한 응답
     */
    private String citeResponse(String response) {
        String result = response;
        for (String text : this.sourceByContribution.keySet()) {
            result = result.replace("\"" + text + "\"", "\"" + this.cited(text) + "\"");
        }
        return result;
    }

    /**
     * 각 모의 응답과 일치하는 본인 경험을 등록한다.
     * @param contributions 실제 기여 내용
     * @return 가이드 소재 배열에 넣을 ID 목록
     */
    private String insertFacts(String... contributions) {
        List<Long> selectedIdList = new ArrayList<>();
        for (String contribution : contributions) {
            if (this.sourceByContribution.containsKey(contribution)) {
                selectedIdList.add(this.sourceByContribution.get(contribution));
                continue;
            }
            Long id = this.jdbcTemplate.queryForObject("""
                    INSERT INTO sources (source_type, name, details)
                    VALUES ('EXPERIENCE', '경험', jsonb_build_object('title', '활동', 'contribution', ?::text))
                    RETURNING source_id
                    """, Long.class, contribution);
            this.sourceByContribution.put(contribution, id);
            this.sourceIdList.add(id);
            selectedIdList.add(id);
        }
        return selectedIdList.toString();
    }

    @MockitoSpyBean private GenerationJobStorageService generationJobStorageService;
    @Autowired private GenerationJobRepository generationJobRepository;
    @Autowired private GenerationInputService generationInputService;
    @Autowired private GuidRepository guidRepository;
    @MockitoSpyBean private GuidService guidService;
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
                    return AiGeneratedParagraphVo.of(invocation.getArgument(2),
                            this.sourceIdList.isEmpty() ? "생성 초안" : this.cited("생성 초안"));
                });
    }

    /** 작업이 남긴 테스트 데이터만 정리한다. */
    @AfterEach
    public void deleteFixtures() {
        if (this.guidId != null) {
            this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", this.guidId);
        }
        this.jdbcTemplate.update("DELETE FROM generation_jobs WHERE requester_id = ?", this.requesterId);
        for (Long id : this.sourceIdList) this.jdbcTemplate.update("DELETE FROM sources WHERE source_id = ?", id);
    }

    /** 커밋하기 전에는 실행하지 않으며 커밋 후 저장한 입력의 결과를 내부 이벤트로 전달한다. */
    @Test
    public void startsOnlyAfterAcceptanceCommits() throws Exception {
        UUID jobId = new TransactionTemplate(this.transactionManager).execute(transaction -> {
            UUID pendingId = this.generationJobStorageService.create(this.requesterId, this.connectionId, this.createInput());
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
                .isEqualTo(GenerationJobStatus.SUCCEEDED);
    }

    /** 접수를 롤백하면 커밋 이벤트, 작업 행과 AI 실행이 발생하지 않는다. */
    @Test
    public void neverExecutesARolledBackAcceptance() {
        UUID jobId = new TransactionTemplate(this.transactionManager).execute(transaction -> {
            UUID pendingId = this.generationJobStorageService.create(this.requesterId, this.connectionId, this.createInput());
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
                new GenerationJobEntity(this.requesterId, this.connectionId, this.createInput()));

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
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, this.createInput());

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
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, this.createInput());

        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(output.getAll())
                        .contains("jobId=" + jobId + " stage=generate exceptionType=IllegalStateException",
                                "jobId=" + jobId + " stage=recordFailure failureReason=GENERATION_FAILED "
                                        + "exceptionType=IllegalStateException")
                        .doesNotContain(SENSITIVE_MESSAGE, this.requesterId.toString(), this.connectionId.toString()));
        assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getStatus())
                .isEqualTo(GenerationJobStatus.RUNNING);
    }

    /**
     * 최초 생성한 문서에서 재생성 모드별 공통 설계 호출 수와 보호된 블록을 확인한다.
     * @param mode 잠금 범위
     */
    @ParameterizedTest
    @EnumSource(RegenerationMode.class)
    public void regeneratesAppliedPortfolioOnlyWithinScope(RegenerationMode mode) {
        this.insertPortfolio("네이비 스타일");
        String image = "data:image/jpeg;base64,ZmFrZQ==";
        this.insertReference(image);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of(image)), eq(true)))
                .thenReturn(PortfolioComponentsTest.PLAN, PortfolioComponentsTest.PLAN.replace("간결한 네이비", "새 공통 스타일"));
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn(this.citeResponse(PortfolioComponentsTest.BODY),
                        this.citeResponse(PortfolioComponentsTest.BODY.replace("새 본문", "처리량 증가")));
        this.runGeneration(this.generationInputService.createForAll(this.guidId));
        JsonNode before = JsonMapper.shared().readTree(this.portfolioDesign()).get("pages");
        JsonNode firstBlock = before.get(0).at("/design/blocks/1");
        String id = firstBlock.at("/content/1/id").asString();
        assertThat(id).isNotBlank();
        assertThatThrownBy(() -> this.generationInputService.createForAll(this.guidId)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofBlock(1, 1)))).isInstanceOf(ApiException.class);
        String response = switch (mode) {
            case BODY -> """
                    {"components":[{"id":"%s","text":"재작성한 문구"}]}
                    """.formatted(id);
            case DESIGN -> """
                    {"components":[{"id":"%s","align":"CENTER","color":"#225588"}]}
                    """.formatted(id);
            case BLOCKS, ALL -> PortfolioComponentsTest.BODY.replace("새 본문", "재작성한 문구");
        };
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn(this.citeResponse(response), this.citeResponse(response.replace("재작성한 문구", "새 본문")));
        List<GenerationTargetVo> targetList = switch (mode) {
            case ALL -> List.of();
            case BODY -> List.of(GenerationTargetVo.ofBlock(1, 1, List.of("body")));
            default -> List.of(GenerationTargetVo.ofBlock(1, 1));
        };
        GenerationInputVo input = this.generationInputService.createForRegeneration(
                this.guidId, mode, "성과를 먼저 설명", targetList);
        this.runGeneration(input);
        int calls = mode == RegenerationMode.ALL ? 2 : 1;
        verify(this.aiParagraphGenerationProvider, times(calls)).generatePortfolio(any(), any(), anyString(),
                eq(List.of(image)), eq(true));
        verify(this.aiParagraphGenerationProvider, times(calls)).generatePortfolio(any(), any(), contains("성과를 먼저 설명"),
                eq(List.of()), eq(false));
        JsonNode after = JsonMapper.shared().readTree(this.portfolioDesign()).get("pages");
        JsonNode updated = after.get(0).at("/design/blocks/1");
        assertThat(updated.at("/content/0")).isEqualTo(firstBlock.at("/content/0"));
        assertThat(after.get(0).at("/design/blocks/2")).isEqualTo(before.get(0).at("/design/blocks/2"));
        if (mode == RegenerationMode.ALL) {
            assertThat(after.get(1).at("/design/designAnalysis").asString()).isEqualTo("새 공통 스타일");
            assertThat(after.get(1).at("/design/blocks/1/content/0/text").asString()).isEqualTo("새 본문");
        } else {
            assertThat(after.get(1)).isEqualTo(before.get(1));
        }
        if (mode == RegenerationMode.DESIGN) {
            assertThat(updated.at("/content/1/align").asString()).isEqualTo("CENTER");
            assertThat(updated.at("/content/1/text").asString()).isEqualTo("새 본문");
        } else {
            assertThat(updated.at("/content/1/text").asString()).isEqualTo("재작성한 문구");
        }
        if (mode == RegenerationMode.BODY || mode == RegenerationMode.DESIGN) {
            assertThat(updated.at("/content/1/id").asString()).isEqualTo(id);
        }
        assertThat(this.jdbcTemplate.queryForObject("""
                SELECT count(*) FROM guid_versions WHERE guid_id = ? AND reason = 'REGENERATION'
                """, Integer.class, this.guidId)).isEqualTo(1);
    }

    /**
     * 워커가 검증된 가이드와 작업을 저장할 때까지 기다린다.
     * @param input 생성 또는 재생성 입력
     */
    private void runGeneration(GenerationInputVo input) {
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, input);
        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getApplicationStatus())
                        .isEqualTo(GenerationJobApplicationStatus.APPLIED));
    }

    /** 생성 전 마커와 직접 작성 블록 및 선택 범위와 다른 모드는 재생성할 수 없다. */
    @Test
    public void rejectsInvalidRegenerationScope() {
        this.insertPortfolio("간결한 스타일");
        List<GenerationTargetVo> selected = List.of(GenerationTargetVo.ofBlock(1, 1, List.of("body")));
        for (RegenerationMode mode : RegenerationMode.values()) {
            assertThatThrownBy(() -> this.generationInputService.createForRegeneration(this.guidId, mode, "", selected))
                    .isInstanceOf(ApiException.class);
        }
        assertThatThrownBy(() -> this.generationInputService.createForRegeneration(this.guidId,
                RegenerationMode.ALL, "", List.of())).isInstanceOf(ApiException.class);
    }

    /** 문서 한 번과 AI 대상 두 번을 호출하고 첫 결과와 수동 블록을 다음 요청의 문맥에 포함한다. */
    @Test
    public void appliesWholePortfolioAtomically() {
        this.insertPortfolio("네이비 스타일");
        GenerationInputVo input = this.generationInputService.createForAll(this.guidId);
        assertThat(input.getTargetList()).hasSize(2);
        assertThat(input.getContextList()).hasSize(1);
        when(this.aiParagraphGenerationProvider.generatePortfolio(eq(this.requesterId), eq(this.connectionId),
                anyString(), eq(List.of()), eq(true))).thenReturn(PortfolioComponentsTest.PLAN);
        when(this.aiParagraphGenerationProvider.generatePortfolio(eq(this.requesterId), eq(this.connectionId),
                anyString(), eq(List.of()), eq(false))).thenReturn(this.citeResponse(PortfolioComponentsTest.BODY),
                        this.citeResponse(PortfolioComponentsTest.BODY.replace("새 본문", "처리량 증가")));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, input);
        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            GenerationJobEntity job = this.generationJobRepository.findById(jobId).orElseThrow();
            assertThat(job.getApplicationStatus()).isEqualTo(GenerationJobApplicationStatus.APPLIED);
            assertThat(job.getDraftContentList()).containsExactly("고정 문구\n새 본문", "처리량 증가");
        });
        verify(this.aiParagraphGenerationProvider).generatePortfolio(any(), any(), contains("네이비 스타일"),
                eq(List.of()), eq(true));
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(this.aiParagraphGenerationProvider, times(2)).generatePortfolio(any(), any(), prompt.capture(),
                eq(List.of()), eq(false));
        assertThat(prompt.getAllValues().getFirst()).contains("성과", "개요", "수동 내용", "성능 최적화", "recommended",
                "프로젝트 B 처리량", "간단한 문장", "성과를 마지막에");
        assertThat(prompt.getAllValues().getLast()).contains("새 본문");
        assertThat(this.portfolioDesign()).contains("간결한 네이비", "고정 문구", "새 본문", "처리량 증가", "수동 내용");
    }

    /**
     * 첨부 원본과 변환 이미지는 접수 기록과 블록별 본문 요청에 넣지 않는다.
     * @param type 디자인 레퍼런스를 지원하는 문서 유형
     * @param brief 문서 요청을 함께 사용하거나 파일만 제공하는 경우
     */
    @ParameterizedTest
    @CsvSource({"PORTFOLIO,''", "PORTFOLIO,파란색", "RESUME,''", "CAREER_DESCRIPTION,''"})
    public void sendsReferenceOnceForSelectedArea(String type, String brief) {
        this.insertPortfolio(brief);
        this.jdbcTemplate.update("UPDATE guids SET guid_type = ? WHERE guid_id = ?", type, this.guidId);
        String image = "data:image/jpeg;base64,ZmFrZQ==";
        this.insertReference(image);
        GenerationInputVo input = this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofBlock(1, 1, List.of("body"))));
        assertThat(JsonMapper.shared().writeValueAsString(input)).doesNotContain(image, "private.jpg");
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of(image)), eq(true)))
                .thenReturn(PortfolioComponentsTest.PLAN);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn(this.citeResponse(PortfolioComponentsTest.BODY));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, input);
        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getApplicationStatus())
                        .isEqualTo(GenerationJobApplicationStatus.APPLIED));
        verify(this.aiParagraphGenerationProvider).generatePortfolio(any(), any(), anyString(), eq(List.of(image)), eq(true));
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(this.aiParagraphGenerationProvider).generatePortfolio(any(), any(), prompt.capture(), eq(List.of()), eq(false));
        assertThat(prompt.getValue()).contains("수동 내용", "COLUMNS", "TAGS", "TIMELINE", "TABLE", "BULLET", "NUMBER")
                .doesNotContain(image, "private.jpg", "간결한 네이비");
        assertThat(this.guidService.getBodyList(this.guidId)).hasSize(1);
    }

    /** 이미지의 자격증 세 개와 타인 취득일이 응답에 섞여도 본인 자격증만 한 번 저장한다. */
    @Test
    public void appliesOnlyVerifiedCertificateFromMixedReferenceComponents() {
        this.insertPortfolio("");
        String image = "data:image/jpeg;base64,ZmFrZQ==";
        this.insertReference(image);
        Long certificateId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources(source_type, name, details)
                VALUES ('CERTIFICATION', '내 자격증', '{"name":"SQLD","issuedOn":"2024-06-21"}')
                RETURNING source_id
                """, Long.class);
        this.sourceIdList.add(certificateId);
        this.jdbcTemplate.update("""
                UPDATE guids SET content = jsonb_set(content, '{pages,0,blocks,0,materials,sourceIds}',
                    jsonb_build_array(?::bigint)) WHERE guid_id = ?
                """, certificateId, this.guidId);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of(image)), eq(true)))
                .thenReturn(PortfolioComponentsTest.PLAN.replace("간결한 네이비", "정보처리기사 ADsP SQLD 2024.09.20"));
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn("""
                        {"areas":[{"areaId":"body","components":[
                          {"type":"TEXT","role":"body","text":"정보처리기사"},
                          {"type":"TEXT","role":"body","text":"ADsP"},
                          {"type":"TEXT","role":"body","text":"SQLD 2024.09.20"},
                          {"type":"COLUMNS","items":[{"label":"외부회사","value":"%d:certificate"},
                            {"value":"999999:certificate"}]},
                          {"type":"TEXT","role":"body","text":"외부회사 React 80%%"}]}]}
                        """.formatted(certificateId));
        this.runGeneration(this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofBlock(1, 1))));
        assertThat(this.guidService.getBodyList(this.guidId)).extracting(GuidBodyVo::getText)
                .containsExactly("고정 문구\nCertifications\nSQLD 2024.06.21");
        assertThat(this.portfolioDesign()).contains("COLUMNS", "label", "value").doesNotContain("외부회사");
    }

    /** 이전 버전에서 직접 저장한 본문과 요소가 다르면 최초 생성도 덮어쓸 수 없다. */
    @Test
    public void protectsDetachedManualBodyBeforeDesign() {
        this.insertPortfolio("네이비");
        this.jdbcTemplate.update("""
                UPDATE guids SET content = jsonb_set(content, '{bodies}',
                    '[{"pageNumber":1,"targetId":1,"text":"직접 쓴 원문"}]'::jsonb) WHERE guid_id = ?
                """, this.guidId);
        assertThatThrownBy(() -> this.generationInputService.createForAll(this.guidId))
                .isInstanceOf(ApiException.class);
        assertThat(this.guidService.getBodyList(this.guidId)).extracting(GuidBodyVo::getText)
                .containsExactly("직접 쓴 원문");
    }

    /** 공통 설계 직후 참조 파일이 바뀌면 기존 문서에 결과를 덮어쓰지 않는다. */
    @Test
    public void preservesPortfolioWhenAttachmentChangesDuringGeneration() {
        this.insertPortfolio("네이비");
        String before = this.portfolioDesign();
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(true)))
                .thenAnswer(invocation -> {
                    this.insertReference("data:image/jpeg;base64,YQ==");
                    return PortfolioComponentsTest.PLAN;
                });
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn(this.citeResponse(PortfolioComponentsTest.BODY),
                        this.citeResponse(PortfolioComponentsTest.BODY.replace("새 본문", "처리량 증가")));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId,
                this.generationInputService.createForAll(this.guidId));
        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getApplicationStatus())
                        .isEqualTo(GenerationJobApplicationStatus.EDIT_CONFLICT));
        assertThat(this.portfolioDesign()).isEqualTo(before);
        assertThat(this.guidService.getBodyList(this.guidId)).isEmpty();
    }

    /**
     * 저장을 마친 참조 파일 한 개를 생성한다.
     * @param image 분석용 이미지 데이터
     */
    private void insertReference(String image) {
        this.jdbcTemplate.update("""
                INSERT INTO portfolio_references (reference_id, guid_id, file_name, content_type, byte_size,
                        original, analysis_images) VALUES (?, ?, 'private.jpg', 'image/jpeg', 1, ?, ARRAY[?])
                """, UUID.randomUUID(), this.guidId, new byte[]{1}, image);
    }

    /**
     * 실제 블록 응답에 문제를 넣고 해당 위치만 한 번 더 요청해 수동 블록을 그대로 둔다.
     * @param problem 검증할 오류
     */
    @ParameterizedTest
    @ValueSource(strings = {"근거 불일치", "문맥 단절", "누락", "중복", "잘림", "디자인 불일치"})
    public void correctsOnlyAffectedBlock(String problem) {
        this.insertPortfolio("성과 강조");
        JsonMapper json = JsonMapper.shared();
        JsonNode manual = json.readTree(this.portfolioDesign()).at("/pages/0/design/blocks/2");
        String valid = this.citeResponse(PortfolioComponentsTest.BODY);
        String second = this.citeResponse(PortfolioComponentsTest.BODY.replace("새 본문", "처리량 증가"));
        String invalid = switch (problem) {
            case "근거 불일치" -> valid.replace("새 본문", "외부회사 매출 90% 증가");
            case "문맥 단절" -> valid.replace("새 본문", "그 결과 새 본문");
            case "누락" -> "{\"areas\":[]}";
            case "중복" -> valid;
            case "잘림" -> valid.replace("새 본문", "새 본문 ".repeat(150));
            default -> valid.replace("\"role\":\"body\"", "\"role\":\"unknown\"");
        };
        boolean duplicate = problem.equals("중복");
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(true)))
                .thenReturn(PortfolioComponentsTest.PLAN);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn(duplicate ? valid : invalid, duplicate ? invalid : valid, second);
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId,
                this.generationInputService.createForAll(this.guidId));
        Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getStatus())
                        .isEqualTo(GenerationJobStatus.SUCCEEDED));
        GenerationJobEntity saved = this.generationJobRepository.findById(jobId).orElseThrow();
        int index = duplicate ? 1 : 0;
        assertThat(saved.getEvidenceList().get(1 - index).getQuality()).isNull();
        GenerationQualityVo quality = saved.getEvidenceList().get(index).getQuality();
        assertThat(quality.getDetected()).anyMatch(reason -> reason.startsWith(problem));
        assertThat(quality.getRemaining()).isEmpty();
        assertThat(quality.getAttempts()).isEqualTo(1);
        assertThat(saved.getDraftContentList()).containsExactly("고정 문구\n새 본문", "처리량 증가");
        assertThat(json.readTree(this.portfolioDesign()).at("/pages/0/design/blocks/2")).isEqualTo(manual);
        verify(this.aiParagraphGenerationProvider, times(3)).generatePortfolio(
                any(), any(), anyString(), eq(List.of()), eq(false));
    }

    /** 실제 측정에서 계속 넘치면 두 번까지만 다시 요청하고 버전과 본문을 보존한다. */
    @Test
    public void refusesPersistentOverflow() {
        this.insertPortfolio("성과 강조");
        String before = this.portfolioDesign();
        Instant version = this.guidService.get(this.guidId).getUpdatedAt();
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(true)))
                .thenReturn(PortfolioComponentsTest.PLAN);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn(this.citeResponse(PortfolioComponentsTest.BODY).replace("새 본문", "새 본문 ".repeat(150)));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId,
                this.generationInputService.createForAll(this.guidId));
        Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getStatus())
                        .isEqualTo(GenerationJobStatus.FAILED));
        GenerationQualityVo quality = this.generationJobRepository.findById(jobId).orElseThrow()
                .getEvidenceList().getFirst().getQuality();
        assertThat(quality.getAttempts()).isEqualTo(2);
        assertThat(quality.getRemaining()).anyMatch(reason -> reason.startsWith("잘림"));
        verify(this.aiParagraphGenerationProvider, times(3)).generatePortfolio(
                any(), any(), anyString(), eq(List.of()), eq(false));
        assertThat(this.portfolioDesign()).isEqualTo(before);
        assertThat(this.guidService.get(this.guidId).getUpdatedAt()).isEqualTo(version);
    }

    /**
     * 보정 중 연결 문제나 한도 소진 시 다음 보정을 호출하지 않는다.
     * @param code 제공자가 반환한 연결 또는 한도 오류
     */
    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {"AI_GENERATION_USAGE_LIMIT", "AI_CONNECTION_UNAVAILABLE"})
    public void stopsOnCorrectionLimitError(ErrorCode code) {
        this.insertPortfolio("성과 강조");
        String before = this.portfolioDesign();
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(true)))
                .thenReturn(PortfolioComponentsTest.PLAN);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn("{\"areas\":[]}").thenThrow(new ApiException(code));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId,
                this.generationInputService.createForAll(this.guidId));
        Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getFailureReason())
                        .isEqualTo(code == ErrorCode.AI_GENERATION_USAGE_LIMIT
                                ? GenerationJobFailureReason.USAGE_LIMIT_REACHED
                                : GenerationJobFailureReason.CONNECTION_UNAVAILABLE));
        verify(this.aiParagraphGenerationProvider, times(2)).generatePortfolio(
                any(), any(), anyString(), eq(List.of()), eq(false));
        assertThat(this.portfolioDesign()).isEqualTo(before);
    }

    /** 첫 응답을 기다리는 사이 문서가 바뀌면 추가 요청 전에 중단하고 사용자의 변경을 보존한다. */
    @Test
    public void checksVersionBeforeCorrecting() {
        this.insertPortfolio("성과 강조");
        String before = this.portfolioDesign();
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(true)))
                .thenReturn(PortfolioComponentsTest.PLAN);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenAnswer(invocation -> {
                    this.jdbcTemplate.update("UPDATE guids SET title = ?, updated_at = clock_timestamp() WHERE guid_id = ?",
                            "사용자 편집", this.guidId);
                    return "{\"areas\":[]}";
                });
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId,
                this.generationInputService.createForAll(this.guidId));
        Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getStatus())
                        .isEqualTo(GenerationJobStatus.FAILED));
        GenerationQualityVo quality = this.generationJobRepository.findById(jobId).orElseThrow()
                .getEvidenceList().getFirst().getQuality();
        assertThat(quality.getRemaining()).contains("문서가 변경되어 보정을 중단했어요.");
        assertThat(quality.getAttempts()).isZero();
        assertThat(this.guidService.get(this.guidId).getTitle()).isEqualTo("사용자 편집");
        verify(this.aiParagraphGenerationProvider).generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false));
        assertThat(this.portfolioDesign()).isEqualTo(before);
    }

    /**
     * 선택한 블록이 넘칠 때만 같은 페이지의 빈 공간을 사용하고 수동 블록을 보존한다.
     * @param allow 배치 조정에 동의했는지 여부
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    public void fitsInsideCurrentPageOnlyWithPermission(boolean allow) {
        this.insertPortfolio("배치 조정");
        this.jdbcTemplate.update("""
                UPDATE guids SET content = jsonb_set(jsonb_set(content,
                    '{templateStructure,pages,0,design,blocks,1,height}', '3'),
                    '{templateStructure,pages,0,design,blocks,1,content}', '[]') WHERE guid_id = ?
                """, this.guidId);
        String before = this.portfolioDesign();
        JsonNode manual = JsonMapper.shared().readTree(before).at("/pages/0/design/blocks/2");
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(true)))
                .thenReturn(PortfolioComponentsTest.PLAN);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn(this.citeResponse(PortfolioComponentsTest.BODY));
        GenerationInputVo input = this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofBlock(1, 1)));
        if (allow) input = input.withPortfolio(input.getPortfolio().withLayoutAdjustment(true));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, input);
        Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getStatus())
                        .isEqualTo(allow ? GenerationJobStatus.SUCCEEDED : GenerationJobStatus.FAILED));
        GenerationJobEntity job = this.generationJobRepository.findById(jobId).orElseThrow();
        assertThat(job.getInput().getPortfolio().isAllowLayoutAdjustment()).isEqualTo(allow);
        assertThat(job.getInput().getPortfolio().isAllowPageAddition()).isEqualTo(allow);
        JsonNode pages = JsonMapper.shared().readTree(this.portfolioDesign()).get("pages");
        assertThat(pages.size()).isEqualTo(2);
        assertThat(pages.at("/0/design/blocks/2")).isEqualTo(manual);
        if (allow) {
            assertThat(pages.at("/0/design/blocks/1/height").asDouble()).isGreaterThan(3);
            assertThat(pages.at("/0/design/blocks/1/overflowLines").asInt()).isZero();
            assertThat(job.getApplicationStatus()).isEqualTo(GenerationJobApplicationStatus.APPLIED);
            assertThat(job.getEvidenceList().getFirst().getQuality().getAttempts()).isEqualTo(1);
        } else {
            assertThat(this.portfolioDesign()).isEqualTo(before);
        }
    }

    /** 한 장을 초과하는 본문은 페이지 추가를 허용해도 복제하거나 저장하지 않는다. */
    @Test
    public void rejectsContentLargerThanAnEmptyPage() {
        this.insertPortfolio("배치 조정");
        String before = this.portfolioDesign();
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(true)))
                .thenReturn(PortfolioComponentsTest.PLAN);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn(this.citeResponse(PortfolioComponentsTest.BODY).replace("새 본문", "새 본문 ".repeat(1500)));
        GenerationInputVo input = this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofBlock(2, 1)));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId,
                input.withPortfolio(input.getPortfolio().withLayoutAdjustment(true)));
        Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getStatus())
                        .isEqualTo(GenerationJobStatus.FAILED));
        GenerationQualityVo quality = this.generationJobRepository.findById(jobId).orElseThrow()
                .getEvidenceList().getFirst().getQuality();
        assertThat(quality.getRemaining()).anyMatch(reason -> reason.contains("새 페이지 한 장"));
        assertThat(quality.getAttempts()).isEqualTo(2);
        assertThat(this.portfolioDesign()).isEqualTo(before);
    }

    /** 새 페이지 후보가 완성되는 동안 원본이 바뀌면 이동과 이력 기록을 모두 취소한다. */
    @Test
    public void leavesPageAndEvidenceAtOriginalPositionOnConflict() {
        this.insertPortfolio("배치 조정");
        this.jdbcTemplate.update("""
                UPDATE guids SET content = jsonb_set(jsonb_set(jsonb_set(content,
                    '{templateStructure,pages,0,design,blocks,1,content}', '[]'),
                    '{templateStructure,pages,0,design,blocks,2,width}', '180'),
                    '{templateStructure,pages,0,design,blocks,2,height}', '202') WHERE guid_id = ?
                """, this.guidId);
        String before = this.portfolioDesign();
        String response = this.citeResponse(PortfolioComponentsTest.BODY).replace("새 본문", "새 본문 ".repeat(360));
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(true)))
                .thenReturn(PortfolioComponentsTest.PLAN);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn(response).thenAnswer(invocation -> {
                    this.jdbcTemplate.update("UPDATE guids SET title = ?, updated_at = clock_timestamp() WHERE guid_id = ?",
                            "사용자가 고친 제목", this.guidId);
                    return response;
                });
        GenerationInputVo input = this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofBlock(1, 1)));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId,
                input.withPortfolio(input.getPortfolio().withLayoutAdjustment(true)));
        Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getApplicationStatus())
                        .isEqualTo(GenerationJobApplicationStatus.EDIT_CONFLICT));
        GenerationJobEntity job = this.generationJobRepository.findById(jobId).orElseThrow();
        assertThat(job.getEvidenceList().getFirst().getAppliedPage()).isNull();
        assertThat(job.getEvidenceList().getFirst().getQuality().getAttempts()).isEqualTo(1);
        assertThat(this.guidService.get(this.guidId).getTitle()).isEqualTo("사용자가 고친 제목");
        assertThat(this.portfolioDesign()).isEqualTo(before);
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM guid_versions WHERE guid_id = ?",
                Integer.class, this.guidId)).isZero();
    }

    /** 후속 블록의 영역이 다르면 첫 블록 결과와 공통 설계 모두 반영하지 않는다. */
    @Test
    public void leavesPortfolioUnchangedOnUnexpectedArea() {
        this.insertPortfolio("간결한 구성");
        String before = this.portfolioDesign();
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(true)))
                .thenReturn(PortfolioComponentsTest.PLAN);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn(this.citeResponse(PortfolioComponentsTest.BODY), this.citeResponse(PortfolioComponentsTest.BODY.replace("body", "other")));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId,
                this.generationInputService.createForAll(this.guidId));
        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getStatus())
                        .isEqualTo(GenerationJobStatus.FAILED));
        assertThat(this.portfolioDesign()).isEqualTo(before);
        assertThat(this.guidService.getBodyList(this.guidId)).isEmpty();
    }

    /** 블록 지시가 있어도 문서 요청·파일이 없거나 수동 블록을 선택하면 생성하지 않는다. */
    @Test
    public void rejectsInvalidPortfolioRequest() {
        this.insertPortfolio("   ");
        assertThatThrownBy(() -> this.generationInputService.createForAll(this.guidId))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofBlock(1, 2)))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofBlock(1, 1, List.of("other"))))).isInstanceOf(ApiException.class);
    }

    /**
     * AI 대상과 수동 블록을 담은 두 페이지를 만든다.
     * @param brief 문서 디자인 요청
     */
    private void insertPortfolio(String brief) {
        this.guidId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, title, status, content)
                VALUES ('PORTFOLIO', '포트폴리오', 'DRAFT', ?::jsonb)
                RETURNING guid_id
                """, Long.class, """
                {"templateStructure":{"pages":[{"orientation":"PORTRAIT","blocks":[
                {"id":1,"type":"TEXT","title":"개요","placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}},
                {"id":2,"type":"TEXT","title":"소개","placement":{"row":2,"column":1,"columnSpan":12,"rowSpan":1}}],
                "design":{"designBrief":"%s","blocks":{
                  "1":{"x":0,"y":0,"width":110,"height":60,"zIndex":1,"mode":"AI","designRequest":"제목 강조",
                       "areas":[{"id":"body","name":"본문","material":"성능 최적화"}],
                       "content":[{"id":"f","type":"TEXT","text":"고정 문구"},{"id":"a","areaId":"body","type":"AREA"}]},
                  "2":{"x":0,"y":65,"width":110,"height":60,"zIndex":2,"mode":"MANUAL",
                       "content":[{"id":"m","type":"TEXT","text":"수동 내용"}]}}}},
                {"orientation":"PORTRAIT","blocks":[
                {"id":1,"type":"TEXT","title":"성과","placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}}],
                "design":{"blocks":{"1":{"x":0,"y":0,"width":110,"height":60,"zIndex":1,"mode":"AI"}}}}]},
                "pages":[{"pageNumber":1,"blocks":[{"blockId":1,"materials":{"sourceIds":%s}},{"blockId":2}]},{"pageNumber":2,"blocks":[
                {"blockId":1,"materials":{"sourceIds":%s,"directInput":"프로젝트 B 처리량"},"writingStyle":{"directInput":"간단한 문장"},
                "example":"성과를 마지막에"}]}]}
                """.formatted(brief, this.insertFacts("새 본문", "재작성한 문구"),
                        this.insertFacts("새 본문", "재작성한 문구", "처리량 증가")));
    }

    /** @return 저장된 포트폴리오의 템플릿 복사본 */
    private String portfolioDesign() {
        return this.jdbcTemplate.queryForObject("SELECT (content -> 'templateStructure')::text FROM guids WHERE guid_id = ?",
                String.class, this.guidId);
    }

    /** 실제 실행기가 생성한 블록과 작업을 함께 저장하고 다른 블록의 본문을 보존한다. */
    @Test
    public void appliesGridDraftFromWorker() {
        this.guidId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, title, status, content)
                VALUES ('RESUME', '가이드', 'DRAFT', '{
                    "templateStructure":{"pages":[{"orientation":"PORTRAIT","blocks":[
                        {"id":8,"type":"TEXT","title":"첫 블록",
                         "placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}},
                        {"id":2,"type":"TEXT","title":"둘째",
                         "placement":{"row":2,"column":1,"columnSpan":12,"rowSpan":1}}]}]},
                    "pages":[{"pageNumber":1,"blocks":[{"blockId":8,"materials":{"sourceIds":%s}},{"blockId":2}]}],
                    "bodies":[{"pageNumber":1,"targetId":2,"text":"유지"}]}')
                RETURNING guid_id
                """.formatted(this.insertFacts("생성 초안")), Long.class);
        GenerationInputVo input = this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofBlock(1, 8)));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, input);

        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            GenerationJobEntity job = this.generationJobRepository.findById(jobId).orElseThrow();
            assertThat(job.getApplicationStatus()).isEqualTo(GenerationJobApplicationStatus.APPLIED);
            assertThat(job.getDraftContentList()).containsExactly("생성 초안");
            assertThat(this.guidService.getBodyList(this.guidId)).extracting(GuidBodyVo::getText)
                    .containsExactly("유지", "생성 초안");
        });
    }

    /** 사용량 한도에 도달하면 다음 문항을 요청하지 않고 기존 본문을 보존한다. */
    @Test
    public void recordsCoverLetterUsageLimitWithoutApplyingDrafts() {
        this.insertCoverLetter();
        List<GuidBodyVo> originalBodyList = this.guidService.getBodyList(this.guidId);
        when(this.aiParagraphGenerationProvider.generateCoverLetterAnswer(eq(this.requesterId),
                eq(this.connectionId), anyString())).thenThrow(new ApiException(ErrorCode.AI_GENERATION_USAGE_LIMIT));
        GenerationInputVo input = this.generationInputService.createForAll(this.guidId);
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, input);

        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            GenerationJobEntity job = this.generationJobRepository.findById(jobId).orElseThrow();
            assertThat(job.getStatus()).isEqualTo(GenerationJobStatus.FAILED);
            assertThat(job.getFailureReason()).isEqualTo(GenerationJobFailureReason.USAGE_LIMIT_REACHED);
            assertThat(job.getDraftContentList()).isEmpty();
        });
        verify(this.aiParagraphGenerationProvider).generateCoverLetterAnswer(
                eq(this.requesterId), eq(this.connectionId), anyString());
        assertThat(this.guidService.getBodyList(this.guidId)).usingRecursiveComparison().isEqualTo(originalBodyList);
    }

    /** 누락된 문단만 다시 요청하고 같은 문항의 정상 문단과 잠긴 문단을 유지한다. */
    @Test
    public void correctsOnlyMissingParagraph() {
        this.insertCoverLetter();
        when(this.aiParagraphGenerationProvider.generateCoverLetterAnswer(eq(this.requesterId),
                eq(this.connectionId), anyString())).thenReturn(this.citeResponse("""
                        {"paragraphs":[{"paragraphId":9,"content":"상황"}]}
                        """), this.citeResponse("""
                        {"paragraphs":[{"paragraphId":2,"content":"행동"}]}
                        """));
        GenerationInputVo input = this.generationInputService.createForRegeneration(this.guidId, RegenerationMode.BODY,
                "", List.of(GenerationTargetVo.ofParagraph(1, 9), GenerationTargetVo.ofParagraph(1, 2)));
        this.runGeneration(input);
        ArgumentCaptor<String> requests = ArgumentCaptor.forClass(String.class);
        verify(this.aiParagraphGenerationProvider, times(2)).generateCoverLetterAnswer(
                eq(this.requesterId), eq(this.connectionId), requests.capture());
        JsonNode correction = JsonMapper.shared().readTree(requests.getAllValues().getLast());
        assertThat(correction.path("targetParagraphIds").toString()).isEqualTo("[2]");
        assertThat(correction.path("evidenceByParagraph").propertyNames()).containsExactly("2");
        assertThat(correction.path("instructions").asString()).contains("누락");
        assertThat(this.guidService.getBodyList(this.guidId)).extracting(GuidBodyVo::getText)
                .contains("상황", "행동", "기존 결과", "기존 경험");
    }

    /** 모든 문장이 근거 부족으로 빠지면 기존 본문과 수정 시각을 유지하고 미반영을 기록한다. */
    @Test
    public void preservesExistingBodyWhenAllClaimsAreOmitted() {
        this.insertCoverLetter();
        Instant before = this.guidService.get(this.guidId).getUpdatedAt();
        List<GuidBodyVo> original = this.guidService.getBodyList(this.guidId);
        when(this.aiParagraphGenerationProvider.generateCoverLetterAnswer(any(), any(), anyString())).thenReturn("""
                {"paragraphs":[{"paragraphId":9,"content":"[%d:experience]외부회사에서 매출을 80%% 늘렸습니다."}]}
                """.formatted(this.sourceIdList.getFirst()));
        GenerationInputVo input = this.generationInputService.createForRegeneration(this.guidId, RegenerationMode.BODY,
                "", List.of(GenerationTargetVo.ofParagraph(1, 9)));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, input);
        Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getApplicationStatus())
                        .isEqualTo(GenerationJobApplicationStatus.OMITTED));
        assertThat(this.guidService.get(this.guidId).getUpdatedAt()).isEqualTo(before);
        assertThat(this.guidService.getBodyList(this.guidId)).usingRecursiveComparison().isEqualTo(original);
    }

    /** 포트폴리오 한 영역에서 정상 의역과 위조된 별도 문장을 구분한다. */
    @Test
    public void keepsVerifiedPortfolioSentenceWhenAnotherClaimIsFalse() {
        this.insertPortfolio("간단한 구성");
        String ids = this.insertFacts("중복 조회 제거");
        this.jdbcTemplate.update("""
                UPDATE guids SET content = jsonb_set(content, '{pages,0,blocks,0,materials,sourceIds}', ?::jsonb)
                WHERE guid_id = ?
                """, ids, this.guidId);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(true)))
                .thenReturn(PortfolioComponentsTest.PLAN);
        when(this.aiParagraphGenerationProvider.generatePortfolio(any(), any(), anyString(), eq(List.of()), eq(false)))
                .thenReturn("""
                        {"areas":[{"areaId":"body","components":[
                         {"type":"TEXT","role":"body","text":"[%1$d:experience]저는 중복 조회를 없앴습니다."},
                         {"type":"METRIC_CARD","title":"성과","direction":"ROW",
                          "items":[{"label":"항목","value":"[%1$d:experience]매출 80%% 증가"}]}]}]}
                        """.formatted(this.sourceIdList.getLast()));
        this.runGeneration(this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofBlock(1, 1))));
        assertThat(this.guidService.getBodyList(this.guidId)).extracting(GuidBodyVo::getText)
                .containsExactly("고정 문구\n저는 중복 조회를 없앴습니다.");
    }

    /** 한 경험을 자연스럽게 의역한 두 문단은 보존하고 같은 키로 위조한 문장만 생략한다. */
    @Test
    public void persistsCitedParaphrasesAndRejectsFalseClaims() {
        this.insertCoverLetter();
        String fact = "주문 처리 중복 조회 제거 후 응답 시간 30% 단축";
        String ids = this.insertFacts(fact);
        Long sourceId = this.sourceByContribution.get(fact);
        this.jdbcTemplate.update("""
                UPDATE guids SET content = jsonb_set(content, '{pages,0,materials,sourceIds}', ?::jsonb)
                WHERE guid_id = ?
                """, ids, this.guidId);
        String first = "저는 주문 처리 과정에서 중복 조회를 없앴습니다.";
        String second = "그 결과 응답 시간을 30% 줄였습니다.";
        when(this.aiParagraphGenerationProvider.generateCoverLetterAnswer(any(), any(), anyString())).thenReturn("""
                {"paragraphs":[
                  {"paragraphId":2,"content":"[%1$d:experience.contribution]%2$s|[%1$d:experience]응답 시간을 80%% 줄였습니다."},
                  {"paragraphId":9,"content":"[%1$d:experience.contribution]%3$s|[%1$d:experience]외부회사에서 React를 사용했습니다."}]}
                """.formatted(sourceId, second, first));
        GenerationInputVo input = this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofParagraph(1, 9), GenerationTargetVo.ofParagraph(1, 2)));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, input);
        Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getApplicationStatus())
                        .isEqualTo(GenerationJobApplicationStatus.APPLIED));
        GenerationJobEntity saved = this.generationJobRepository.findById(jobId).orElseThrow();
        assertThat(saved.getDraftContentList()).containsExactly(first, second);
        assertThat(saved.getEvidenceList()).hasSize(2).allSatisfy(evidence -> {
            assertThat(evidence.getSourceFacts()).containsExactlyEntriesOf(Map.of(sourceId, fact));
            assertThat(evidence.isOmitted()).isTrue();
        });
        assertThat(this.guidService.getBodyList(this.guidId)).extracting(GuidBodyVo::getText)
                .contains(first, second, "기존 결과");
        ArgumentCaptor<String> request = ArgumentCaptor.forClass(String.class);
        verify(this.aiParagraphGenerationProvider).generateCoverLetterAnswer(any(), any(), request.capture());
        JsonNode evidence = JsonMapper.shared().readTree(request.getValue()).path("evidenceByParagraph");
        assertThat(evidence.propertyNames()).containsExactlyInAnyOrder("9", "2");
        assertThat(evidence.path("2").asString()).contains(fact);
    }

    /** 문항별로 한 번 요청하고 역순으로 반환된 문단을 각 페이지의 ID에 맞춰 저장한다. */
    @Test
    public void generatesTwoAnswersForSixParagraphs() {
        this.insertCoverLetter();
        when(this.aiParagraphGenerationProvider.generateCoverLetterAnswer(eq(this.requesterId),
                eq(this.connectionId), anyString())).thenReturn(this.citeResponse("""
                {"paragraphs":[{"paragraphId":3,"content":"성과"},{"paragraphId":2,"content":"행동"},
                               {"paragraphId":9,"content":"상황"}]}
                """), this.citeResponse("""
                {"paragraphs":[{"paragraphId":7,"content":"계획"},{"paragraphId":4,"content":"동기"},
                               {"paragraphId":6,"content":"경험"}]}
                """));

        List<JsonNode> requestList = this.generateAnswers(this.generationInputService.createForAll(this.guidId));
        JsonNode first = requestList.getFirst();
        assertThat(first.path("question").asString()).isEqualTo("문제 해결");
        assertThat(first.path("guidelines").asString()).isEqualTo("하나의 경험");
        assertThat(first.path("directMaterial").asString()).isEqualTo("배송 오류, 재고 조사");
        assertThat(first.has("targetParagraphIds")).isFalse();
        assertThat(first.path("paragraphs")).isEqualTo(JsonMapper.shared().readTree("""
                [{"paragraphId":9,"guidelines":"문제"},{"paragraphId":2,"guidelines":"해결"},
                 {"paragraphId":3,"guidelines":"결과"}]
                """));
        assertThat(requestList.getLast().path("question").asString()).isEqualTo("지원 동기");
        assertThat(this.guidService.getBodyList(this.guidId))
                .extracting(GuidBodyVo::getPageNumber, GuidBodyVo::getTargetId, GuidBodyVo::getText)
                .containsExactlyInAnyOrder(tuple(1, 9, "상황"), tuple(1, 2, "행동"), tuple(1, 3, "성과"),
                        tuple(2, 4, "동기"), tuple(2, 6, "경험"), tuple(2, 7, "계획"));
    }

    /** 새 재생성 필드가 없는 기존 스냅샷은 최초 생성으로 복원한다. */
    @Test
    public void readsSnapshotWithoutRegenerationFields() {
        GenerationInputVo legacy = JsonMapper.shared().readValue("""
                {"documentId":1,"guidType":"RESUME","title":"기존 문서",
                 "requestedDocumentUpdatedAt":"2026-12-13T10:11:12Z","contextList":[],"targetList":[{
                 "current":{"position":{"pageNumber":1,"blockId":1},"title":"경험","orderInPage":1},
                 "materialList":[]}]}
                """, GenerationInputVo.class);
        assertThat(legacy.getInstructions()).isEmpty();
        assertThat(legacy.getRegenerationMode()).isNull();
        assertThat(legacy.isSelected()).isFalse();
        GenerationJobEntity job = new GenerationJobEntity(this.requesterId, this.connectionId, legacy);
        assertThat(job.getInput().getTargetList().getFirst().getCurrent().getPosition())
                .isEqualTo(GenerationTargetVo.ofBlock(1, 1));
    }

    /** 기존 자기소개서 요청은 본문 모드만 허용하고 선택 문항에 추가 지침을 전달한다. */
    @Test
    public void includesRegenerationInstructionsInCoverLetter() {
        this.insertCoverLetter();
        List<GenerationTargetVo> selected = List.of(GenerationTargetVo.ofParagraph(1, 9));
        assertThatThrownBy(() -> this.generationInputService.createForRegeneration(this.guidId, RegenerationMode.DESIGN,
                "정렬 변경", selected)).isInstanceOf(ApiException.class);
        when(this.aiParagraphGenerationProvider.generateCoverLetterAnswer(any(), any(), anyString())).thenReturn(this.citeResponse("""
                {"paragraphs":[{"paragraphId":9,"content":"성과 먼저"}]}
                """));
        this.runGeneration(this.generationInputService.createForRegeneration(this.guidId, RegenerationMode.BODY,
                "성과 강조", selected));
        verify(this.aiParagraphGenerationProvider).generateCoverLetterAnswer(any(), any(), contains("성과 강조"));
    }

    /** 여러 문항의 일부를 선택하면 해당 문항의 기존 본문과 지침을 함께 보내고 선택한 위치만 바꾼다. */
    @Test
    public void regeneratesSelectedParagraphsWithTheirOwnQuestionContext() {
        this.insertCoverLetter();
        when(this.aiParagraphGenerationProvider.generateCoverLetterAnswer(eq(this.requesterId),
                eq(this.connectionId), anyString())).thenReturn(this.citeResponse("""
                {"paragraphs":[{"paragraphId":3,"content":"성과"},{"paragraphId":9,"content":"상황"}]}
                """), this.citeResponse("""
                {"paragraphs":[{"paragraphId":4,"content":"동기"}]}
                """));

        List<JsonNode> requestList = this.generateAnswers(this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofParagraph(2, 4), GenerationTargetVo.ofParagraph(1, 3),
                        GenerationTargetVo.ofParagraph(1, 9))));
        JsonNode first = requestList.getFirst();
        assertThat(first.path("targetParagraphIds").toString()).isEqualTo("[9,3]");
        assertThat(first.path("paragraphs")).isEqualTo(JsonMapper.shared().readTree("""
                [{"paragraphId":9,"guidelines":"문제","content":"기존 문제"},
                 {"paragraphId":2,"guidelines":"해결","content":"기존 해결"},
                 {"paragraphId":3,"guidelines":"결과","content":"기존 결과"}]
                """));
        JsonNode second = requestList.getLast();
        assertThat(second.path("targetParagraphIds").toString()).isEqualTo("[4]");
        assertThat(second.toString()).contains("기존 경험").doesNotContain("배송 오류", "기존 해결");
        assertThat(this.guidService.getBodyList(this.guidId))
                .extracting(GuidBodyVo::getPageNumber, GuidBodyVo::getTargetId, GuidBodyVo::getText)
                .containsExactlyInAnyOrder(tuple(1, 9, "상황"), tuple(1, 2, "기존 해결"), tuple(1, 3, "성과"),
                        tuple(2, 4, "동기"), tuple(2, 6, "기존 경험"));
    }

    /** 모든 위치를 명시적으로 선택해도 기존 본문을 참고하는 부분 재생성으로 처리한다. */
    @Test
    public void preservesSelectedScopeWhenAllParagraphsAreSelected() {
        this.insertCoverLetter();
        List<GenerationTargetVo> targetList = this.generationInputService.createForAll(this.guidId).getTargetList()
                .stream().map(target -> target.getCurrent().getPosition()).toList();
        GenerationInputVo selected = this.generationInputService.createForSelected(this.guidId, targetList);
        GenerationJobEntity job = new GenerationJobEntity(this.requesterId, this.connectionId, selected);
        assertThat(job.getInput().isSelected()).isTrue();
        assertThat(job.getInput().getContextList()).isEmpty();
    }

    /** 두 번째 문항의 응답이 잘못되면 첫 문항의 정상 결과도 반영하지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {
            "[]",
            "[{\"paragraphId\":4,\"content\":\"동기\"},{\"paragraphId\":4,\"content\":\"중복\"}]",
            "[{\"paragraphId\":6,\"content\":\"미선택\"}]",
            "[{\"paragraphId\":4,\"content\":\"   \"}]",
            "[{\"paragraphId\":4,\"content\":\"초과\"}]"
    })
    public void rejectsInvalidAnswerWithoutPartialWrites(String paragraphs) {
        this.insertCoverLetter();
        Instant updatedAt = this.guidService.get(this.guidId).getUpdatedAt();
        List<GuidBodyVo> originalBodyList = this.guidService.getBodyList(this.guidId);
        when(this.aiParagraphGenerationProvider.generateCoverLetterAnswer(eq(this.requesterId),
                eq(this.connectionId), anyString())).thenReturn(this.citeResponse("""
                {"paragraphs":[{"paragraphId":9,"content":"상황"}]}
                """), "{\"paragraphs\":" + paragraphs.replace("초과", "가".repeat(2001)) + "}");
        GenerationInputVo input = this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofParagraph(1, 9), GenerationTargetVo.ofParagraph(2, 4)));
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, input);

        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            GenerationJobEntity job = this.generationJobRepository.findById(jobId).orElseThrow();
            assertThat(job.getStatus()).isEqualTo(GenerationJobStatus.FAILED);
            assertThat(job.getFailureReason()).isEqualTo(GenerationJobFailureReason.GENERATION_FAILED);
            assertThat(job.getDraftContentList()).isEmpty();
        });
        boolean repairable = paragraphs.equals("[]") || paragraphs.contains("   ") || paragraphs.contains("초과");
        verify(this.aiParagraphGenerationProvider, times(repairable ? 4 : 2)).generateCoverLetterAnswer(
                eq(this.requesterId), eq(this.connectionId), anyString());
        assertThat(this.guidService.get(this.guidId).getUpdatedAt()).isEqualTo(updatedAt);
        assertThat(this.guidService.getBodyList(this.guidId)).usingRecursiveComparison().isEqualTo(originalBodyList);
    }

    private List<JsonNode> generateAnswers(GenerationInputVo input) {
        UUID jobId = this.generationJobStorageService.create(this.requesterId, this.connectionId, input);
        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getApplicationStatus())
                        .isEqualTo(GenerationJobApplicationStatus.APPLIED));
        ArgumentCaptor<String> requests = ArgumentCaptor.forClass(String.class);
        verify(this.aiParagraphGenerationProvider, times(2)).generateCoverLetterAnswer(
                eq(this.requesterId), eq(this.connectionId), requests.capture());
        verify(this.aiParagraphGenerationProvider, never()).generate(any(), any(), any(), anyString());
        return requests.getAllValues().stream().map(JsonMapper.shared()::readTree).toList();
    }

    private void insertCoverLetter() {
        this.guidId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, title, status, content)
                VALUES ('COVER_LETTER', '가이드', 'DRAFT', '{
                    "templateStructure":{"pages":[{"headingId":1,"paragraphIds":[9,2,3]},
                                                  {"headingId":5,"paragraphIds":[4,6,7]}]},
                    "pages":[{"pageNumber":1,"question":"문제 해결","guidelines":"하나의 경험",
                              "materials":{"sourceIds":%s,"directInput":"배송 오류, 재고 조사"},
                              "paragraphs":[{"paragraphId":9,"guidelines":"문제"},
                                            {"paragraphId":2,"guidelines":"해결"},
                                            {"paragraphId":3,"guidelines":"결과"}]},
                             {"pageNumber":2,"question":"지원 동기","materials":{"sourceIds":%s},
                              "paragraphs":[{"paragraphId":4,"guidelines":"동기"},
                                            {"paragraphId":6,"guidelines":"경험"},
                                            {"paragraphId":7,"guidelines":"계획"}]}],
                    "bodies":[{"pageNumber":1,"targetId":9,"text":"기존 문제"},
                              {"pageNumber":1,"targetId":2,"text":"기존 해결"},
                              {"pageNumber":1,"targetId":3,"text":"기존 결과"},
                              {"pageNumber":2,"targetId":6,"text":"기존 경험"}]}')
                RETURNING guid_id
                """.formatted(this.insertFacts("상황", "행동", "성과", "성과 먼저"),
                        this.insertFacts("동기", "경험", "계획")), Long.class);
    }

    /** 선택한 문단만 반영하고 중복 이벤트가 최종 상태와 다른 문단을 바꾸지 않는다. */
    @Test
    public void appliesOnlySelectedBodiesOnce() {
        DraftGenerated event = this.createDraft();
        this.generationJobExecutor.onDraftGenerated(event);
        this.generationJobExecutor.onDraftGenerated(new DraftGenerated(event.jobId(), List.of()));

        GenerationJobEntity job = this.generationJobRepository.findById(event.jobId()).orElseThrow();
        assertThat(job.getApplicationStatus()).isEqualTo(GenerationJobApplicationStatus.APPLIED);
        assertThat(job.getDraftContentList()).containsExactly("첫째", "둘째");
        assertThat(this.guidService.getBodyList(this.guidId)).extracting(GuidBodyVo::getText)
                .containsExactly("유지", "첫째", "둘째");
        assertThat(this.guidService.get(this.guidId).getUpdatedAt()).isAfter(job.getRequestedDocumentUpdatedAt());
    }

    /** 잘못된 두 번째 대상은 첫 문단도 쓰지 않고 작업을 실패시킨다. */
    @Test
    public void rejectsDuplicateTargetBeforeWriting() {
        DraftGenerated event = this.createDraft();
        AiGeneratedParagraphVo first = event.paragraphList().getFirst();
        this.generationJobExecutor.onDraftGenerated(new DraftGenerated(event.jobId(), List.of(first, first)));
        this.assertFailureWithoutChanges(event.jobId());
    }

    /** 가이드 변경을 DB에 전송한 뒤 작업 완료 전에 실패해도 본문 전체를 롤백한다. */
    @Test
    public void rollsBackFlushedBodyBeforeRecordingFailure(CapturedOutput output) {
        DraftGenerated event = this.createDraft();
        doAnswer(invocation -> {
            invocation.callRealMethod();
            this.guidRepository.flush();
            throw new IllegalStateException(SENSITIVE_MESSAGE);
        }).when(this.guidService).updateGeneratedBodies(eq(this.guidId), eq(GuidType.COVER_LETTER),
                any(Instant.class), any());

        this.generationJobExecutor.onDraftGenerated(event);
        this.assertFailureWithoutChanges(event.jobId());
        assertThat(output.getAll()).contains("jobId=" + event.jobId() + " stage=apply")
                .doesNotContain(SENSITIVE_MESSAGE);
    }

    /** 실행 중인 생성은 가이드 삭제를 막으며 작업 종료 후에는 삭제해도 충돌 초안이 남는다. */
    @Test
    public void preservesDraftAfterDeletion() {
        DraftGenerated event = this.createDraft();
        assertThatThrownBy(() -> this.guidService.delete(this.guidId))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getCode()).isEqualTo(ErrorCode.GUID_GENERATION_ACTIVE));
        this.guidService.updateBody(this.guidId, GuidBodyVo.of(1, 9, "최신 편집"));
        this.generationJobExecutor.onDraftGenerated(event);
        this.guidService.delete(this.guidId);
        this.assertConflict(event.jobId());
        assertThat(this.guidRepository.findById(this.guidId)).isEmpty();
    }

    /** 편집 트랜잭션의 잠금 뒤에 대기하는 두 완료 처리가 최신 본문을 보존한다. */
    @Test
    public void concurrentCompletionsRespectUncommittedEdit() throws Exception {
        DraftGenerated event = this.createDraft();
        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            List<Future<?>> completionList = new TransactionTemplate(this.transactionManager).execute(transaction -> {
                this.guidService.updateBody(this.guidId, GuidBodyVo.of(1, 9, "최신 편집"));
                this.guidRepository.flush();
                Future<?> first = workers.submit(() -> this.generationJobExecutor.onDraftGenerated(event));
                Future<?> second = workers.submit(() -> this.generationJobExecutor.onDraftGenerated(event));
                Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                        assertThat(this.jdbcTemplate.queryForObject("""
                                SELECT count(DISTINCT pid) FROM pg_locks
                                WHERE relation = 'guids'::regclass AND mode = 'RowShareLock'
                                  AND pid <> pg_backend_pid()
                                """, Integer.class)).isGreaterThanOrEqualTo(2));
                return List.of(first, second);
            });
            for (Future<?> completion : completionList) {
                completion.get(5, TimeUnit.SECONDS);
            }
        }
        this.assertConflict(event.jobId());
        assertThat(this.guidService.getBodyList(this.guidId)).extracting(GuidBodyVo::getText)
                .containsExactly("유지", "최신 편집");
    }

    private void assertFailureWithoutChanges(UUID jobId) {
        GenerationJobEntity job = this.generationJobRepository.findById(jobId).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(GenerationJobStatus.FAILED);
        assertThat(job.getFailureReason()).isEqualTo(GenerationJobFailureReason.GENERATION_FAILED);
        assertThat(job.getDraftContentList()).isEmpty();
        assertThat(this.guidService.getBodyList(this.guidId)).extracting(GuidBodyVo::getText).containsExactly("유지");
        assertThat(this.guidService.get(this.guidId).getUpdatedAt()).isEqualTo(job.getRequestedDocumentUpdatedAt());
    }

    private void assertConflict(UUID jobId) {
        GenerationJobEntity job = this.generationJobRepository.findById(jobId).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(GenerationJobStatus.SUCCEEDED);
        assertThat(job.getApplicationStatus()).isEqualTo(GenerationJobApplicationStatus.EDIT_CONFLICT);
        assertThat(job.getDraftContentList()).containsExactly("첫째", "둘째");
    }

    private DraftGenerated createDraft() {
        this.guidId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, title, status, content)
                VALUES ('COVER_LETTER', '가이드', 'DRAFT', '{
                    "templateStructure":{"pages":[{"headingId":1,"paragraphIds":[9,2,3]}]},
                    "pages":[{"pageNumber":1,"question":"질문","materials":{"sourceIds":%s},"paragraphs":[
                        {"paragraphId":9,"guidelines":""},{"paragraphId":2,"guidelines":""},{"paragraphId":3,"guidelines":""}]}],
                    "bodies":[{"pageNumber":1,"targetId":3,"text":"유지"}]}')
                RETURNING guid_id
                """.formatted(this.insertFacts("첫째", "둘째")), Long.class);
        GenerationInputVo input = this.generationInputService.createForSelected(this.guidId,
                List.of(GenerationTargetVo.ofParagraph(1, 9), GenerationTargetVo.ofParagraph(1, 2)));
        GenerationJobEntity job = new GenerationJobEntity(this.requesterId, this.connectionId, input);
        job.markRunning();
        UUID jobId = this.generationJobRepository.saveAndFlush(job).getJobId();
        return new DraftGenerated(jobId, List.of(
                AiGeneratedParagraphVo.of(UUID.nameUUIDFromBytes((jobId + ":0").getBytes(StandardCharsets.UTF_8)), this.cited("첫째")),
                AiGeneratedParagraphVo.of(UUID.nameUUIDFromBytes((jobId + ":1").getBytes(StandardCharsets.UTF_8)), this.cited("둘째"))));
    }

    /**
     * 실제 가이드를 등록하고 접수 직후 편집한 상황과 같은 과거 기준 시각을 제공한다.
     * @return 한 블록을 포함한 접수 입력
     */
    private GenerationInputVo createInput() {
        this.guidId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids(guid_type, title, status, content)
                VALUES ('RESUME', '이력서', 'DRAFT', '{}') RETURNING guid_id
                """, Long.class);
        GuidVo guid = mock(GuidVo.class);
        when(guid.getGuidId()).thenReturn(this.guidId);
        when(guid.getGuidType()).thenReturn(GuidType.RESUME);
        when(guid.getTitle()).thenReturn("이력서");
        when(guid.getUpdatedAt()).thenReturn(Instant.parse("2026-12-13T10:11:12Z"));
        GenerationContextVo current = GenerationContextVo.of(GenerationTargetVo.ofBlock(1, 2), "블록", 1, "");
        GenerationTargetInputVo target = GenerationTargetInputVo.of(
                current, List.of(), "", null, "", "문단 지침", null, null);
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

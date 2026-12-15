package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobApplicationStatus;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobFailureReason;
import com.moon.catchup.domain.generation.GenerationJobStatus;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import com.moon.catchup.service.guid.GuidService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 생성 작업의 접수, 독립 복원과 PostgreSQL 중복 제약을 검증한다. */
@SpringBootTest
public class GenerationJobStorageIntegrationTest {
    @MockitoBean private GenerationJobExecutor generationJobExecutor;
    @Autowired private GenerationJobStorageService generationJobStorageService;
    @Autowired private GenerationInputService generationInputService;
    @Autowired private GenerationJobRepository generationJobRepository;
    @Autowired private GuidService guidService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PlatformTransactionManager transactionManager;

    private final List<Long> documentIdList = new ArrayList<>();
    private final List<Long> sourceIdList = new ArrayList<>();

    /** 이 테스트가 커밋한 가이드와 작업 데이터만 정리한다. */
    @AfterEach
    public void deleteFixtures() {
        for (Long documentId : this.documentIdList) {
            this.jdbcTemplate.update("DELETE FROM generation_jobs WHERE document_id = ?", documentId);
            this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", documentId);
        }
        for (Long sourceId : this.sourceIdList) {
            this.jdbcTemplate.update("DELETE FROM sources WHERE source_id = ?", sourceId);
        }
    }

    /** 가이드와 선택 소스를 삭제한 뒤에도 원래 입력과 충돌 결과가 남는다. */
    @Test
    public void restoresSnapshotAndConflictAfterGuideDeletion() {
        long documentId = this.insertGuide();
        UUID requesterId = UUID.randomUUID();
        UUID connectionId = UUID.randomUUID();
        GenerationInputVo input = this.generationInputService.createForSelected(documentId, List.of(
                GenerationTargetVo.ofBlock(1, 5), GenerationTargetVo.ofBlock(1, 9)));
        UUID jobId = this.generationJobStorageService.create(requesterId, connectionId, input);

        GenerationJobEntity queued = this.generationJobRepository.findById(jobId).orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(GenerationJobStatus.QUEUED);
        assertThat(queued.getApplicationStatus()).isNull();
        assertThat(queued.getFailureReason()).isNull();
        assertThat(queued.getDraftContentList()).isEmpty();
        String persistedInput = this.jdbcTemplate.queryForObject(
                "SELECT input_snapshot::text FROM generation_jobs WHERE job_id = ?", String.class, jobId);
        assertThat(persistedInput).doesNotContain("connectionId", "requesterId", "accessToken", "refreshToken",
                "credential", "authorization");

        this.markRunning(jobId);
        new TransactionTemplate(this.transactionManager).executeWithoutResult(transaction -> {
            GenerationJobEntity job = this.generationJobRepository.findById(jobId).orElseThrow();
            job.markSucceeded(GenerationJobApplicationStatus.EDIT_CONFLICT, List.of("  첫 번째 초안\n", "두 번째 초안"));
        });
        this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", documentId);
        this.jdbcTemplate.update("DELETE FROM sources WHERE source_id = ?", this.sourceIdList.getFirst());

        GenerationJobEntity restored = this.generationJobRepository.findById(jobId).orElseThrow();
        assertThat(restored.getDocumentId()).isEqualTo(documentId);
        assertThat(restored.getRequesterId()).isEqualTo(requesterId);
        assertThat(restored.getConnectionId()).isEqualTo(connectionId);
        assertThat(restored.getRequestedDocumentUpdatedAt())
                .isEqualTo(Instant.parse("2026-12-13T10:11:12.123456Z"));
        assertThat(restored.getCreatedAt()).isNotNull();
        assertThat(restored.getStatus()).isEqualTo(GenerationJobStatus.SUCCEEDED);
        assertThat(restored.getApplicationStatus()).isEqualTo(GenerationJobApplicationStatus.EDIT_CONFLICT);
        assertThat(restored.getDraftContentList()).containsExactly("  첫 번째 초안\n", "두 번째 초안");
        assertThat(restored.getInput()).usingRecursiveComparison().isEqualTo(input);
        assertThat(restored.getInput().getTargetList()).extracting(target -> target.getCurrent().getPosition())
                .containsExactly(GenerationTargetVo.ofBlock(1, 9), GenerationTargetVo.ofBlock(1, 5));
        assertThat(restored.getInput().getContextList()).singleElement()
                .satisfies(context -> assertThat(context.getContent()).isEqualTo("  다른 위치의 본문\n"));
        assertThatThrownBy(() -> restored.getInput().getTargetList().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> restored.getInput().getTargetList().getFirst().getMaterialList().getFirst()
                .getDetails().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    /** 활성 중복 범위, 종료 커밋 뒤 재요청과 고정 실패 사유를 검증한다. */
    @Test
    public void rejectsOnlySameActiveRequesterDocumentAndTargetSet() {
        long documentId = this.insertGuide();
        UUID requesterId = UUID.randomUUID();
        UUID connectionId = UUID.randomUUID();
        List<GenerationTargetVo> targetList = List.of(GenerationTargetVo.ofBlock(1, 9), GenerationTargetVo.ofBlock(1, 5));
        GenerationInputVo initial = this.generationInputService.createForSelected(documentId, targetList);
        UUID jobId = this.generationJobStorageService.create(requesterId, connectionId, initial);

        this.jdbcTemplate.update("UPDATE guids SET updated_at = updated_at + interval '1 second' WHERE guid_id = ?",
                documentId);
        GenerationInputVo updated = this.generationInputService.createForSelected(documentId, targetList);
        GuidVo guid = this.guidService.get(documentId);
        GenerationInputVo reversed = GenerationInputVo.of(guid, updated.getTargetList().reversed(),
                updated.getContextList());
        assertThat(reversed.getRequestedDocumentUpdatedAt()).isAfter(initial.getRequestedDocumentUpdatedAt());
        assertThatThrownBy(() -> this.generationJobStorageService.create(requesterId, UUID.randomUUID(), reversed))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("generation_jobs_active_target_unique");

        this.generationJobStorageService.create(UUID.randomUUID(), connectionId, initial);
        this.generationJobStorageService.create(requesterId, connectionId,
                this.generationInputService.createForSelected(documentId, List.of(targetList.getFirst())));
        this.generationJobStorageService.create(requesterId, connectionId,
                this.generationInputService.createForSelected(this.insertGuide(), targetList));

        this.markRunning(jobId);
        assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getStatus())
                .isEqualTo(GenerationJobStatus.RUNNING);
        assertThatThrownBy(() -> this.generationJobStorageService.create(requesterId, connectionId, updated))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("generation_jobs_active_target_unique");
        new TransactionTemplate(this.transactionManager).executeWithoutResult(transaction ->
                this.generationJobRepository.findById(jobId).orElseThrow()
                        .markFailed(GenerationJobFailureReason.USAGE_LIMIT_REACHED));

        GenerationJobEntity failed = this.generationJobRepository.findById(jobId).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(GenerationJobStatus.FAILED);
        assertThat(failed.getFailureReason()).isEqualTo(GenerationJobFailureReason.USAGE_LIMIT_REACHED);
        assertThat(failed.getDraftContentList()).isEmpty();
        assertThat(failed.getApplicationStatus()).isNull();
        UUID retryId = this.generationJobStorageService.create(requesterId, connectionId, updated);
        assertThat(retryId).isNotEqualTo(jobId);
        assertThat(this.generationJobRepository.findById(retryId).orElseThrow().getStatus())
                .isEqualTo(GenerationJobStatus.QUEUED);
    }

    /** 두 접수 트랜잭션을 동시에 시작해 활성 행이 하나만 커밋되는지 검증한다. */
    @Test
    public void commitsOnlyOneOfTwoConcurrentSubmissions() throws Exception {
        long documentId = this.insertGuide();
        UUID requesterId = UUID.randomUUID();
        GenerationInputVo input = this.generationInputService.createForAll(documentId);
        CyclicBarrier startBarrier = new CyclicBarrier(2);
        try (ExecutorService executorService = Executors.newFixedThreadPool(2)) {
            Future<Boolean> first = executorService.submit(
                    () -> this.submitConcurrently(startBarrier, requesterId, input));
            Future<Boolean> second = executorService.submit(
                    () -> this.submitConcurrently(startBarrier, requesterId, input));
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(this.jdbcTemplate.queryForObject(
                "SELECT count(*) FROM generation_jobs WHERE document_id = ? AND requester_id = ? AND status = 'QUEUED'",
                Integer.class, documentId, requesterId)).isEqualTo(1);
    }

    /** 잠긴 대기 행을 건너뛰고 선점이 커밋되면 같은 작업을 다시 가져오지 않는다. */
    @Test
    public void skipsAnotherWorkersUncommittedClaim() throws Exception {
        GenerationInputVo input = this.generationInputService.createForAll(this.insertGuide());
        UUID jobId = this.generationJobStorageService.create(UUID.randomUUID(), UUID.randomUUID(), input);

        try (ExecutorService executorService = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(this.transactionManager).executeWithoutResult(transaction -> {
                GenerationJobEntity locked = this.generationJobRepository.findNextQueuedForUpdate().orElseThrow();
                assertThat(locked.getJobId()).isEqualTo(jobId);
                locked.markRunning();
                Future<Boolean> secondClaim = executorService.submit(
                        () -> this.generationJobStorageService.claimNextQueued().isPresent());
                try {
                    assertThat(secondClaim.get(5, TimeUnit.SECONDS)).isFalse();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                } catch (ExecutionException | TimeoutException e) {
                    throw new AssertionError(e);
                }
            });
        }
        assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getStatus())
                .isEqualTo(GenerationJobStatus.RUNNING);
        assertThat(this.generationJobStorageService.claimNextQueued()).isEmpty();
    }

    /** 새 스키마와 기존 가이드 스키마의 초기화 및 재실행에서 데이터를 보존한다. */
    @Test
    public void initializesFreshAndExistingSchemasRepeatedly() throws Exception {
        String schemaSql = new ClassPathResource("schema.sql").getContentAsString(StandardCharsets.UTF_8);
        for (boolean existing : List.of(false, true)) {
            String schema = "generation_job_" + UUID.randomUUID().toString().replace("-", "");
            new TransactionTemplate(this.transactionManager).executeWithoutResult(transaction -> {
                this.jdbcTemplate.execute("CREATE SCHEMA " + schema);
                this.jdbcTemplate.execute("SET LOCAL search_path TO " + schema);
                if (existing) {
                    this.jdbcTemplate.execute("""
                            CREATE TABLE guids (
                                guid_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                                guid_type text NOT NULL, title text NOT NULL, status text NOT NULL,
                                content jsonb NOT NULL, created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
                                updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
                            )
                            """);
                    this.jdbcTemplate.update("""
                            INSERT INTO guids(guid_type, title, status, content)
                            VALUES ('RESUME', '기존 가이드', 'DRAFT', '{"saved":true}')
                            """);
                }
                this.jdbcTemplate.execute(schemaSql);
                UUID jobId = UUID.randomUUID();
                this.jdbcTemplate.update("""
                        INSERT INTO generation_jobs(job_id, document_id, requester_id, connection_id,
                            requested_document_updated_at, input_snapshot, target_key, status, revision)
                        VALUES (?, 1, ?, ?, CURRENT_TIMESTAMP, '{"snapshot":true}', '["1:block:1"]', 'QUEUED', 0)
                        """, jobId, UUID.randomUUID(), UUID.randomUUID());
                this.jdbcTemplate.execute(schemaSql);
                assertThat(this.jdbcTemplate.queryForObject(
                        "SELECT input_snapshot ->> 'snapshot' FROM generation_jobs WHERE job_id = ?",
                        String.class, jobId)).isEqualTo("true");
                if (existing) {
                    assertThat(this.jdbcTemplate.queryForObject("SELECT content ->> 'saved' FROM guids", String.class))
                            .isEqualTo("true");
                }
                transaction.setRollbackOnly();
            });
        }
    }

    private boolean submitConcurrently(CyclicBarrier startBarrier, UUID requesterId, GenerationInputVo input) {
        try {
            new TransactionTemplate(this.transactionManager).executeWithoutResult(transaction -> {
                this.jdbcTemplate.execute("SET LOCAL statement_timeout = '10s'");
                try {
                    startBarrier.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                } catch (BrokenBarrierException | TimeoutException exception) {
                    throw new IllegalStateException(exception);
                }
                this.generationJobStorageService.create(requesterId, UUID.randomUUID(), input);
            });
            return true;
        } catch (DataIntegrityViolationException exception) {
            assertThat(exception).hasMessageContaining("generation_jobs_active_target_unique");
            return false;
        }
    }

    private void markRunning(UUID jobId) {
        new TransactionTemplate(this.transactionManager).executeWithoutResult(transaction ->
                this.generationJobRepository.findById(jobId).orElseThrow().markRunning());
    }

    private long insertGuide() {
        Long sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources (source_type, name, details)
                VALUES ('TARGET_COMPANY', '지원회사', '{"companyName":"회사","jobTitle":"백엔드","extra":{"levels":[1,null]}}')
                RETURNING source_id
                """, Long.class);
        this.sourceIdList.add(sourceId);
        String content = """
                {"templateStructure":{"pages":[{"orientation":"PORTRAIT","blocks":[
                  {"id":9,"type":"TEXT","title":"첫 위치","placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}},
                  {"id":5,"type":"TEXT","title":"두 번째 위치","placement":{"row":2,"column":1,"columnSpan":12,"rowSpan":1}},
                  {"id":3,"type":"TEXT","title":"다른 위치","placement":{"row":3,"column":1,"columnSpan":12,"rowSpan":1}}]}]},
                 "pages":[{"pageNumber":1,"blocks":[{"blockId":9,"materials":{"sourceIds":[%d],"directInput":"직접 소재"},
                  "example":"예시"},{"blockId":5},{"blockId":3}]}],
                 "bodies":[{"pageNumber":1,"targetId":3,"text":"  다른 위치의 본문\\n"}]}
                """.formatted(sourceId);
        Long documentId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, title, status, content, updated_at)
                VALUES ('RESUME', '가이드', 'DRAFT', CAST(? AS jsonb), '2026-12-13T10:11:12.123456Z') RETURNING guid_id
                """, Long.class, content);
        this.documentIdList.add(documentId);
        return documentId;
    }
}

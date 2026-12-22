package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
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

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobApplicationStatus;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobFailureReason;
import com.moon.catchup.domain.generation.GenerationJobStatus;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import com.moon.catchup.service.guid.GuidService;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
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
            this.jdbcTemplate.update("""
                    DELETE FROM generation_jobs WHERE guid_id = ? OR
                        (guid_id IS NULL AND input_snapshot ->> 'documentId' = ?)
                    """, documentId, documentId.toString());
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

        assertThatThrownBy(() -> this.guidService.delete(documentId))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getCode()).isEqualTo(ErrorCode.GUID_GENERATION_ACTIVE));
        this.markRunning(jobId);
        new TransactionTemplate(this.transactionManager).executeWithoutResult(transaction -> {
            GenerationJobEntity job = this.generationJobRepository.findById(jobId).orElseThrow();
            job.markSucceeded(GenerationJobApplicationStatus.EDIT_CONFLICT, List.of("  첫 번째 초안\n", "두 번째 초안"));
        });
        this.jdbcTemplate.update("UPDATE guids SET title = '새 제목' WHERE guid_id = ?", documentId);
        this.guidService.delete(documentId);
        this.jdbcTemplate.update("DELETE FROM sources WHERE source_id = ?", this.sourceIdList.getFirst());

        GenerationJobEntity restored = this.generationJobRepository.findById(jobId).orElseThrow();
        assertThat(restored.getDocumentId()).isEqualTo(documentId);
        assertThat(restored.getGuidId()).isNull();
        assertThat(restored.getGuidTitle()).isEqualTo("새 제목");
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
        assertThatThrownBy(() -> restored.getInput().getTargetList().getFirst().getReferenceList().getFirst()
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
                "SELECT count(*) FROM generation_jobs WHERE guid_id = ? AND requester_id = ? AND status = 'QUEUED'",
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

    /**
     * 접수가 먼저 잠근 가이드는 커밋까지 삭제를 대기하고 대기 작업이 확정되면 충돌을 반환한다.
     * @throws Exception 동시 요청 실패 시
     */
    @Test
    public void waitsForAcceptanceBeforeCheckingDeletion() throws Exception {
        long guidId = this.insertGuide();
        GenerationInputVo input = this.generationInputService.createForAll(guidId);
        try (ExecutorService workers = Executors.newSingleThreadExecutor()) {
            Future<?> pending = new TransactionTemplate(this.transactionManager).execute(transaction -> {
                this.generationJobStorageService.create(UUID.randomUUID(), UUID.randomUUID(), input);
                Future<?> deletion = workers.submit(() -> this.guidService.delete(guidId));
                this.awaitBlockedRequest();
                return deletion;
            });
            assertThatThrownBy(() -> pending.get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .cause().isInstanceOfSatisfying(ApiException.class,
                            failure -> assertThat(failure.getCode()).isEqualTo(ErrorCode.GUID_GENERATION_ACTIVE));
        }
    }

    /**
     * 삭제가 먼저 잠근 가이드는 이전에 읽은 입력으로 접수할 때 404가 되며 고아 작업을 생성하지 않는다.
     * @throws Exception 동시 요청 실패 시
     */
    @Test
    public void waitsForDeletionBeforeSubmittingSnapshot() throws Exception {
        long guidId = this.insertGuide();
        GenerationInputVo input = this.generationInputService.createForAll(guidId);
        UUID requester = UUID.randomUUID();
        try (ExecutorService workers = Executors.newSingleThreadExecutor()) {
            Future<?> pending = new TransactionTemplate(this.transactionManager).execute(transaction -> {
                this.guidService.delete(guidId);
                Future<?> acceptance = workers.submit(() ->
                        this.generationJobStorageService.create(requester, UUID.randomUUID(), input));
                this.awaitBlockedRequest();
                return acceptance;
            });
            assertThatThrownBy(() -> pending.get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .cause().isInstanceOfSatisfying(ApiException.class,
                            failure -> assertThat(failure.getCode()).isEqualTo(ErrorCode.GUID_NOT_FOUND));
            assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM generation_jobs WHERE requester_id = ?",
                    Integer.class, requester)).isZero();
        }
    }

    /** 테스트 트랜잭션이 다른 가이드 요청을 실제로 차단한 상태에서만 커밋하도록 대기한다. */
    private void awaitBlockedRequest() {
        Awaitility.await().pollInSameThread().atMost(Duration.ofSeconds(5)).until(() ->
                Boolean.TRUE.equals(this.jdbcTemplate.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM pg_stat_activity
                          WHERE datname = current_database() AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                        """, Boolean.class)));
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
                if (!existing) {
                    this.jdbcTemplate.update("""
                            INSERT INTO guids(guid_type, title, status, content)
                            VALUES ('RESUME', '신규 가이드', 'DRAFT', '{}')
                            """);
                }
                UUID jobId = UUID.randomUUID();
                this.jdbcTemplate.update("""
                        INSERT INTO generation_jobs(job_id, guid_id, guid_title, requester_id, connection_id,
                            requested_document_updated_at, input_snapshot, target_key, status, revision)
                        VALUES (?, 1, '가이드', ?, ?, CURRENT_TIMESTAMP, '{"snapshot":true}', '["1:block:1"]', 'QUEUED', 0)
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

    /**
     * 기존 document_id와 부분 유일 인덱스가 있는 스키마에 Spring의 초기화 경로를 두 번 적용한다.
     * 원본 문서가 없는 이력은 FK를 비우면서 작업 ID, 입력, 초안과 충돌 상태를 유지해야 한다.
     */
    @Test
    public void migratesExistingJobsAndKeepsActiveTargetIndex() {
        String schema = "legacy_jobs_" + UUID.randomUUID().toString().replace("-", "");
        new TransactionTemplate(this.transactionManager).executeWithoutResult(transaction -> {
            this.jdbcTemplate.execute("CREATE SCHEMA " + schema);
            this.jdbcTemplate.execute("SET LOCAL search_path TO " + schema);
            this.jdbcTemplate.execute("""
                    CREATE TABLE guids (
                        guid_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, guid_type text NOT NULL,
                        title text NOT NULL, status text NOT NULL, content jsonb NOT NULL,
                        created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now()
                    )
                    """);
            this.jdbcTemplate.update("""
                    INSERT INTO guids(guid_type, title, status, content) VALUES ('RESUME', '현재 가이드', 'DRAFT', '{}')
                    """);
            this.jdbcTemplate.execute("""
                    CREATE TABLE generation_jobs (
                        job_id uuid PRIMARY KEY, document_id bigint NOT NULL CHECK(document_id > 0),
                        requester_id uuid NOT NULL, connection_id uuid NOT NULL, requested_document_updated_at timestamptz NOT NULL,
                        input_snapshot jsonb NOT NULL, target_key jsonb NOT NULL, status text NOT NULL, application_status text,
                        draft_contents jsonb, failure_reason text, revision bigint NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
                    )
                    """);
            this.jdbcTemplate.execute("""
                    CREATE UNIQUE INDEX generation_jobs_active_target_unique
                    ON generation_jobs (requester_id, document_id, sha256(target_key::text::bytea))
                    WHERE status IN ('QUEUED', 'RUNNING')
                    """);
            long originalIndex = this.jdbcTemplate.queryForObject(
                    "SELECT 'generation_jobs_active_target_unique'::regclass::oid", Long.class);
            UUID queued = UUID.randomUUID();
            UUID orphan = UUID.randomUUID();
            UUID requester = UUID.randomUUID();
            this.jdbcTemplate.update("""
                    INSERT INTO generation_jobs(job_id, document_id, requester_id, connection_id, requested_document_updated_at,
                        input_snapshot, target_key, status, application_status, draft_contents, revision)
                    VALUES (?, 1, ?, ?, now(), '{"documentId":1}', '["1:block:1"]', 'QUEUED', NULL, NULL, 0),
                           (?, 9, ?, ?, now(), '{"documentId":9}', '["1:block:1"]', 'SUCCEEDED', 'EDIT_CONFLICT', '["초안"]', 2)
                    """, queued, requester, UUID.randomUUID(), orphan, requester, UUID.randomUUID());
            ResourceDatabasePopulator migration = new ResourceDatabasePopulator(new ClassPathResource("schema.sql"));
            migration.execute(this.jdbcTemplate.getDataSource());
            assertThat(this.jdbcTemplate.queryForObject("SELECT nextval('generation_event_seq')", Long.class)).isOne();
            migration.execute(this.jdbcTemplate.getDataSource());
            assertThat(this.jdbcTemplate.queryForObject("SELECT nextval('generation_event_seq')", Long.class)).isEqualTo(2L);
            assertThat(this.jdbcTemplate.queryForObject("""
                    SELECT guid_id = 1 AND guid_title = '현재 가이드' AND status = 'QUEUED' AND event_id = 0
                    FROM generation_jobs WHERE job_id = ?
                    """, Boolean.class, queued)).isTrue();
            assertThat(this.jdbcTemplate.queryForObject("""
                    SELECT guid_id IS NULL AND guid_title = '삭제된 가이드' AND revision = 2 AND event_id = 0
                        AND input_snapshot = '{"documentId":9}' AND application_status = 'EDIT_CONFLICT'
                        AND draft_contents = '["초안"]'
                    FROM generation_jobs WHERE job_id = ?
                    """, Boolean.class, orphan)).isTrue();
            assertThat(this.jdbcTemplate.queryForObject("SELECT 'generation_jobs_active_target_unique'::regclass::oid",
                    Long.class)).isEqualTo(originalIndex);
            assertThat(this.jdbcTemplate.queryForObject("""
                    SELECT pg_get_indexdef('generation_jobs_active_target_unique'::regclass)
                    """, String.class)).contains("guid_id", "UNIQUE", "QUEUED", "RUNNING").doesNotContain("document_id");
            assertThat(this.jdbcTemplate.queryForObject("""
                    SELECT confdeltype = 'n' AND convalidated FROM pg_constraint
                    WHERE conrelid = 'generation_jobs'::regclass AND conname = 'generation_jobs_guid_fk'
                    """, Boolean.class)).isTrue();
            this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = 1");
            assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM generation_jobs WHERE guid_id IS NULL",
                    Long.class)).isEqualTo(2L);
            transaction.setRollbackOnly();
        });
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

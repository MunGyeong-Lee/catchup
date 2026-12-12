package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.guid.dto.GuidUpdateRequest;
import com.moon.catchup.repository.guid.GuidRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** PostgreSQL에서 가이드 삭제 범위와 트랜잭션 경합을 검증한다. */
@SpringBootTest
public class GuidDeleteIntegrationTest {
    private static final String TEMPLATE_STRUCTURE = """
            {"pages":[{"headingId":1,"paragraphIds":[1]}]}
            """;

    @Autowired private GuidService guidService;
    @Autowired private GuidRepository guidRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JsonMapper jsonMapper;

    /** 대상 행을 삭제하고 원본 템플릿, 참조 소스와 첨부, 독립 가이드를 보존한다. */
    @Test
    @Transactional
    public void preservesRelatedDataAndIndependentGuide() {
        long templateId = this.insertTemplate();
        long sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources (source_type, name, details)
                VALUES ('OTHER_TEXT', '참조한 소스', '{"content":"소스 본문"}')
                RETURNING source_id
                """, Long.class);
        UUID attachmentId = UUID.randomUUID();
        this.jdbcTemplate.update("""
                INSERT INTO attachments (attachment_id, source_id, original_name, content_type, size_bytes, object_key)
                VALUES (?, ?, 'source.pdf', 'application/pdf', 12, ?)
                """, attachmentId, sourceId, "test/" + attachmentId);
        long guidId = this.insertGuide(templateId, """
                {"templateStructure":%s,"pages":[{"pageNumber":1,"materials":{"sourceIds":[%d]},
                  "paragraphs":[{"paragraphId":1,"guidelines":""}]}]}
                """.formatted(TEMPLATE_STRUCTURE, sourceId));
        long independentGuidId = this.insertGuide(templateId);
        String independentGuideBefore = this.jdbcTemplate.queryForObject(
                "SELECT to_jsonb(guids)::text FROM guids WHERE guid_id = ?", String.class, independentGuidId);

        this.guidService.delete(guidId);

        assertThat(this.guidRepository.existsById(guidId)).isFalse();
        assertThat(this.jdbcTemplate.queryForObject(
                "SELECT to_jsonb(guids)::text FROM guids WHERE guid_id = ?", String.class, independentGuidId))
                .isEqualTo(independentGuideBefore);
        assertThat(this.jdbcTemplate.queryForObject("SELECT title FROM templates WHERE template_id = ?",
                String.class, templateId)).isEqualTo("원본 템플릿");
        assertThat(this.jdbcTemplate.queryForObject("SELECT name FROM sources WHERE source_id = ?",
                String.class, sourceId)).isEqualTo("참조한 소스");
        assertThat(this.jdbcTemplate.queryForObject("SELECT source_id FROM attachments WHERE attachment_id = ?",
                Long.class, attachmentId)).isEqualTo(sourceId);
        assertThatThrownBy(() -> this.guidService.get(guidId))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.GUID_NOT_FOUND));
    }

    /** 처음부터 없는 대상과 이미 삭제된 대상에 같은 업무 오류를 반환한다. */
    @Test
    public void rejectsMissingAndPreviouslyDeletedGuide() {
        this.assertMissingGuide(Long.MAX_VALUE);
        long guidId = this.insertGuide(1L);
        try {
            this.guidService.delete(guidId);

            this.assertMissingGuide(guidId);
            assertThat(this.guidRepository.existsById(guidId)).isFalse();
        } finally {
            this.guidRepository.deleteById(guidId);
        }
    }

    /** 바깥 트랜잭션이 실패하면 대상 행의 삭제도 롤백한다. */
    @Test
    public void rollsBackDeletion() {
        long guidId = this.insertGuide(1L);
        try {
            new TransactionTemplate(this.transactionManager).executeWithoutResult(status -> {
                this.guidService.delete(guidId);
                assertThat(this.guidRepository.existsById(guidId)).isFalse();
                status.setRollbackOnly();
            });

            assertThat(this.guidRepository.existsById(guidId)).isTrue();
        } finally {
            this.guidRepository.deleteById(guidId);
        }
    }

    /**
     * 두 트랜잭션의 동시 삭제에서 한 요청만 성공하는지 확인한다.
     *
     * @throws Exception 동시 삭제의 대기 시간이 초과되거나 작업이 실패한 경우
     */
    @Test
    public void allowsOnlyOneConcurrentDelete() throws Exception {
        long guidId = this.insertGuide(1L);
        CyclicBarrier deleteStart = new CyclicBarrier(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<String> firstDelete = executor.submit(() -> {
                deleteStart.await(10, TimeUnit.SECONDS);
                return this.deleteAndGetOutcome(guidId);
            });
            Future<String> secondDelete = executor.submit(() -> {
                deleteStart.await(10, TimeUnit.SECONDS);
                return this.deleteAndGetOutcome(guidId);
            });

            assertThat(List.of(firstDelete.get(10, TimeUnit.SECONDS), secondDelete.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("DELETED", ErrorCode.GUID_NOT_FOUND.name());
            assertThat(this.guidRepository.existsById(guidId)).isFalse();
        } finally {
            this.guidRepository.deleteById(guidId);
        }
    }

    /** 수정 트랜잭션에서 읽은 행이 먼저 삭제되면 수정이 실패하고 삭제한 행이 되살아나지 않는다. */
    @Test
    public void doesNotRecreateGuideWhenDeleteCommitsAfterUpdateReadsIt() {
        long templateId = this.insertTemplate();
        long guidId = this.insertGuide(templateId);
        GuidUpdateRequest req = this.jsonMapper.readValue("""
                {"guid_type":"COVER_LETTER","title":"수정한 가이드",
                 "pages":[{"page_number":1,"paragraphs":[{"paragraph_id":1,"guidelines":""}]}]}
                """, GuidUpdateRequest.class);
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            TransactionTemplate updateTransaction = new TransactionTemplate(this.transactionManager);

            assertThatThrownBy(() -> updateTransaction.executeWithoutResult(status -> {
                this.guidRepository.findById(guidId).orElseThrow();
                CompletableFuture.runAsync(() -> this.guidService.delete(guidId), executor)
                        .orTimeout(10, TimeUnit.SECONDS).join();
                this.guidService.update(guidId, req);
                this.guidRepository.flush();
            })).isInstanceOf(OptimisticLockingFailureException.class);

            assertThat(this.guidRepository.existsById(guidId)).isFalse();
        } finally {
            this.guidRepository.deleteById(guidId);
            this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId);
        }
    }

    /**
     * 가이드 삭제의 성공 또는 업무 오류를 두 동시 요청에서 비교할 값으로 반환한다.
     *
     * @param guidId 삭제할 가이드 식별자
     * @return 삭제 성공 표시 또는 업무 오류 코드의 이름
     */
    private String deleteAndGetOutcome(long guidId) {
        try {
            this.guidService.delete(guidId);
            return "DELETED";
        } catch (ApiException exception) {
            return exception.getCode().name();
        }
    }

    /**
     * 삭제 대상이 없는 경우의 업무 오류를 확인한다.
     *
     * @param guidId 삭제할 가이드 식별자
     */
    private void assertMissingGuide(long guidId) {
        assertThatThrownBy(() -> this.guidService.delete(guidId))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.GUID_NOT_FOUND));
    }

    /**
     * 검증에 사용할 자기소개서 템플릿을 저장한다.
     *
     * @return 저장한 템플릿 식별자
     */
    private long insertTemplate() {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (document_type, title, structure)
                VALUES ('COVER_LETTER', '원본 템플릿', CAST(? AS jsonb))
                RETURNING template_id
                """, Long.class, TEMPLATE_STRUCTURE);
    }

    /**
     * 기본 자기소개서 가이드를 저장한다.
     *
     * @param templateId 가이드의 원본 템플릿 식별자
     * @return 저장한 가이드 식별자
     */
    private long insertGuide(long templateId) {
        return this.insertGuide(templateId, """
                {"templateStructure":%s,"pages":[{"pageNumber":1,
                  "paragraphs":[{"paragraphId":1,"guidelines":""}]}]}
                """.formatted(TEMPLATE_STRUCTURE));
    }

    /**
     * 검증용 가이드를 저장한다.
     *
     * @param templateId 가이드의 원본 템플릿 식별자
     * @param content 가이드 콘텐츠 JSON
     * @return 저장한 가이드 식별자
     */
    private long insertGuide(long templateId, String content) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, template_id, title, status, content)
                VALUES ('COVER_LETTER', ?, '저장한 가이드', 'DRAFT', CAST(? AS jsonb))
                RETURNING guid_id
                """, Long.class, templateId, content);
    }
}

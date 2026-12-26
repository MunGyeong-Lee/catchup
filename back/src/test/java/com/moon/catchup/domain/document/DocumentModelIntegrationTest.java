package com.moon.catchup.domain.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiExceptionHandler;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.http.ResponseVo;
import com.moon.catchup.common.security.CurrentUser;
import jakarta.persistence.EntityManager;
import jakarta.persistence.OptimisticLockException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 실제 PostgreSQL의 문서 저장, 계정 경계와 낙관 잠금을 검증한다. */
@SpringBootTest
public class DocumentModelIntegrationTest {
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private TransactionTemplate transactionTemplate;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final UUID ownerId = UUID.randomUUID();
    private final UUID otherId = UUID.randomUUID();
    private final Map<String, Object> pages = Map.of("schemaVersion", 1, "pages", List.of(
            Map.of("pageId", UUID.randomUUID().toString(), "blocks", List.of(
                    Map.of("blockId", UUID.randomUUID().toString(), "type", "TEXT",
                            "x", 1, "y", 2, "width", 30, "height", 10)))));

    @BeforeEach
    public void createOwners() {
        this.jdbcTemplate.update("INSERT INTO catchup_users(user_id) VALUES (?), (?)", this.ownerId, this.otherId);
    }

    @AfterEach
    public void deleteFixtures() {
        this.jdbcTemplate.update("DELETE FROM documents WHERE owner_id = ?", this.ownerId);
        this.jdbcTemplate.update("DELETE FROM templates_v2 WHERE owner_id = ?", this.ownerId);
        this.jdbcTemplate.update("DELETE FROM sources WHERE owner_id IN (?, ?)", this.ownerId, this.otherId);
        this.jdbcTemplate.update("DELETE FROM catchup_users WHERE user_id IN (?, ?)", this.ownerId, this.otherId);
    }

    @Test
    public void copiesSurviveTemplateDeletionAndRejectStaleUpdates() {
        DocumentTemplateEntity template = DocumentTemplateEntity.builder().title("원본")
                .documentType(DocumentType.RESUME).content(this.pages).build();
        this.persist(template);
        DocumentEntity document = DocumentEntity.builder().title("복사")
                .documentType(DocumentType.RESUME).templateId(template.getId()).content(this.pages).build();
        this.persist(document);
        this.jdbcTemplate.update("DELETE FROM templates_v2 WHERE template_id = ?", template.getId());
        Long id = document.getId();
        DocumentEntity stale = this.entityManager.find(DocumentEntity.class, id);
        assertNull(stale.getTemplateId());
        assertEquals(this.pages, stale.getContent());
        this.transactionTemplate.executeWithoutResult(transaction ->
                this.entityManager.find(DocumentEntity.class, id).update("저장", this.pages));
        stale.update("충돌", this.pages);
        OptimisticLockException conflict = assertThrows(OptimisticLockException.class, () ->
                this.transactionTemplate.executeWithoutResult(transaction -> this.entityManager.merge(stale)));
        ResponseEntity<ResponseVo> response = new ApiExceptionHandler().handleRevisionConflict(conflict);
        assertEquals(409, response.getStatusCode().value());
        assertEquals(ErrorCode.DOCUMENT_REVISION_CONFLICT, response.getBody().getError());
        DocumentEntity saved = this.entityManager.find(DocumentEntity.class, id);
        assertEquals("저장", saved.getTitle());
        assertEquals(stale.getRevision() + 1, saved.getRevision());
    }

    /** 소스만 연결한 저장도 기존 편집본을 무효화하고 템플릿 연결을 따로 해제할 수 있다. */
    @Test
    public void sourceOnlyUpdateAdvancesRevisionAndRejectsStaleEditor() {
        DocumentTemplateEntity template = DocumentTemplateEntity.builder().title("원본")
                .documentType(DocumentType.RESUME).content(this.pages).build();
        this.persist(template);
        DocumentEntity document = DocumentEntity.builder().title("이력서").documentType(DocumentType.RESUME)
                .templateId(template.getId()).content(this.pages).build();
        this.persist(document);
        Long id = document.getId();
        DocumentEntity stale = this.entityManager.find(DocumentEntity.class, id);
        Long sourceId = this.createSource(this.ownerId, "REFERENCE");
        CurrentUser.runAs(this.ownerId, () -> this.transactionTemplate.executeWithoutResult(transaction -> {
            DocumentEntity current = this.entityManager.find(DocumentEntity.class, id);
            current.update(current.getTitle(), current.getContent(), current.getTemplateId());
            this.entityManager.persist(DocumentSourceEntity.builder().documentId(id).sourceId(sourceId)
                    .sourceType("REFERENCE").sortOrder(0).build());
        }));
        DocumentEntity saved = this.entityManager.find(DocumentEntity.class, id);
        assertEquals(stale.getRevision() + 1, saved.getRevision());
        assertTrue(saved.getUpdatedAt().isAfter(stale.getUpdatedAt()));
        assertEquals(template.getId(), saved.getTemplateId());
        stale.update(stale.getTitle(), stale.getContent(), null);
        assertThrows(OptimisticLockException.class, () ->
                this.transactionTemplate.executeWithoutResult(transaction -> this.entityManager.merge(stale)));
        assertEquals(template.getId(), this.entityManager.find(DocumentEntity.class, id).getTemplateId());
        this.transactionTemplate.executeWithoutResult(transaction ->
                this.entityManager.find(DocumentEntity.class, id).update(saved.getTitle(), saved.getContent(), null));
        assertNull(this.entityManager.find(DocumentEntity.class, id).getTemplateId());
    }

    @Test
    public void storesQuestionsAndChecksSourceOrderTypeAndOwnership() {
        Map<String, Object> questions = Map.of("schemaVersion", 1, "questions", List.of(Map.of(
                "questionId", UUID.randomUUID().toString(), "question", "지원 동기", "answer", "", "maxLength", 500)));
        DocumentEntity document = DocumentEntity.builder().title("자기소개서")
                .documentType(DocumentType.COVER_LETTER).content(questions).build();
        this.persist(document);
        Long id = document.getId();
        assertEquals(questions, this.entityManager.find(DocumentEntity.class, id).getContent());
        Long guide = this.createSource(this.ownerId, "GUIDE");
        Long reference = this.createSource(this.ownerId, "REFERENCE");
        Long secondGuide = this.createSource(this.ownerId, "GUIDE");
        Long foreign = this.createSource(this.otherId, "REFERENCE");
        this.persist(DocumentSourceEntity.builder().documentId(id).sourceId(guide).sourceType("GUIDE").sortOrder(1).build());
        this.persist(DocumentSourceEntity.builder().documentId(id).sourceId(reference).sourceType("REFERENCE").sortOrder(0).build());
        assertEquals(List.of(reference, guide), this.jdbcTemplate.queryForList(
                "SELECT source_id FROM document_sources WHERE document_id = ? ORDER BY sort_order", Long.class, id));
        String insert = "INSERT INTO document_sources(document_id, owner_id, source_id, source_type, sort_order) VALUES (?, ?, ?, ?, 2)";
        assertThrows(DataIntegrityViolationException.class, () ->
                this.jdbcTemplate.update(insert, id, this.ownerId, secondGuide, "REFERENCE"));
        assertThrows(DataIntegrityViolationException.class, () ->
                this.jdbcTemplate.update(insert, id, this.ownerId, secondGuide, "GUIDE"));
        assertThrows(DataIntegrityViolationException.class, () ->
                this.jdbcTemplate.update(insert, id, this.ownerId, foreign, "REFERENCE"));
        assertThrows(DataIntegrityViolationException.class, () -> this.jdbcTemplate.update(
                "UPDATE documents SET content = '{\"schemaVersion\":1,\"pages\":[]}' WHERE document_id = ?", id));
        UUID assetId = UUID.randomUUID();
        this.persist(DocumentAssetEntity.builder().documentId(id).id(assetId).objectKey(assetId.toString())
                .fileName("이미지.png").contentType("image/png").sizeBytes(10).build());
        assertThrows(DataIntegrityViolationException.class, () -> this.jdbcTemplate.update(
                "UPDATE document_assets SET owner_id = ? WHERE asset_id = ?", this.otherId, assetId));
    }

    private void persist(Object entity) {
        CurrentUser.runAs(this.ownerId, () -> this.transactionTemplate.executeWithoutResult(transaction ->
                this.entityManager.persist(entity)));
    }

    private Long createSource(UUID owner, String type) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO sources(owner_id, source_type, name, details) VALUES (?, ?, '자료', '{}') RETURNING source_id
                """, Long.class, owner, type);
    }
}

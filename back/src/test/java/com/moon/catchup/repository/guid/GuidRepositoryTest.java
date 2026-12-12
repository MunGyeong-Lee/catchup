package com.moon.catchup.repository.guid;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidEntity.GuidStatus;
import com.moon.catchup.domain.guid.GuidType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** PostgreSQL에서 가이드 저장 구조를 검증한다. */
@SpringBootTest
@Transactional
public class GuidRepositoryTest {
    private static final long LEGACY_TEMPLATE_ID = 1;

    @Autowired private GuidRepository guidRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;

    /** 원본 템플릿을 삭제한 뒤에도 그리드 구조와 작성 설정을 복원한다. */
    @Test
    public void restoresGridGuideAfterTemplateDeletion() {
        Long templateId = this.insertTemplate();
        Map<String, Object> content = Map.of(
                "templateStructure", Map.of("pages", List.of(Map.of("orientation", "PORTRAIT",
                        "blocks", List.of(Map.of("id", 3, "type", "TEXT", "placement",
                                Map.of("row", 1, "column", 1, "columnSpan", 12)))))),
                "pages", List.of(Map.of("pageNumber", 1,
                        "blocks", List.of(Map.of("blockId", 3, "example", "작성 예시")))));
        long guidId = this.insertGuide(GuidType.RESUME, templateId, "이력서 가이드", content);
        this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId);

        GuidEntity restored = this.guidRepository.findById(guidId).orElseThrow();
        assertThat(restored.getTitle()).isEqualTo("이력서 가이드");
        assertThat(restored.getGuidType()).isEqualTo(GuidType.RESUME);
        assertThat(restored.getContent()).isEqualTo(content);
        assertThat(restored.getStatus()).isEqualTo(GuidStatus.DRAFT);
        assertThat(restored.getCreatedAt()).isNotNull();
        assertThat(restored.getUpdatedAt()).isEqualTo(restored.getCreatedAt());
    }

    /** 원본 ID의 NOT NULL 제약과 구조 버전을 제거하고 재적용해도 기존 가이드를 보존한다. */
    @Test
    public void preservesParagraphGuideAndExistingDataOnSchemaReapplication() {
        Long templateId = this.insertTemplate();
        Long sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources (source_type, name, details)
                VALUES ('OTHER_TEXT', '기존 소스', '{"content":"기존 본문"}')
                RETURNING source_id
                """, Long.class);
        Map<String, Object> content = Map.of(
                "templateStructure", Map.of("pages",
                        List.of(Map.of("headingId", 21, "paragraphIds", List.of(12, 11)))),
                "pages", List.of(Map.of("pageNumber", 1, "question", "지원 동기를 작성하세요.",
                        "paragraphs", List.of(Map.of("paragraphId", 12, "guidelines", ""),
                                Map.of("paragraphId", 11, "guidelines", "경험을 구체적으로 설명한다.")))));
        this.jdbcTemplate.execute("""
                ALTER TABLE guids ADD COLUMN structure_version integer NOT NULL CHECK (structure_version > 0)
                """);
        this.jdbcTemplate.execute("ALTER TABLE guids ALTER COLUMN template_id SET NOT NULL");
        Long guidId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, template_id, title, status, structure_version,
                                   content, created_at, updated_at)
                VALUES ('COVER_LETTER', ?, '자기소개서 가이드', 'DRAFT', 1, '{
                    "templateStructure": {"pages": [{"headingId": 21, "paragraphIds": [12, 11]}]},
                    "pages": [{"pageNumber": 1, "question": "지원 동기를 작성하세요.", "paragraphs": [
                        {"paragraphId": 12, "guidelines": ""},
                        {"paragraphId": 11, "guidelines": "경험을 구체적으로 설명한다."}
                    ]}]
                }', '2026-01-01T00:00:00Z', '2026-01-02T00:00:00Z')
                RETURNING guid_id
                """, Long.class, templateId);
        assertThat(this.readTemplateIdNullability()).isEqualTo("NO");
        this.applySchema();
        assertThat(this.readTemplateIdNullability()).isEqualTo("YES");

        GuidEntity restored = this.guidRepository.findById(guidId).orElseThrow();
        assertThat(restored.getGuidId()).isEqualTo(guidId);
        assertThat(restored.getCreatedAt()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(restored.getUpdatedAt()).isEqualTo(Instant.parse("2026-01-02T00:00:00Z"));
        assertThat(restored.getTitle()).isEqualTo("자기소개서 가이드");
        assertThat(restored.getStatus()).isEqualTo(GuidStatus.DRAFT);
        assertThat(restored.getGuidType()).isEqualTo(GuidType.COVER_LETTER);
        assertThat(restored.getContent()).isEqualTo(content);

        restored.update("수정한 자기소개서 가이드", content);
        this.guidRepository.flush();
        OffsetDateTime updatedAt = this.jdbcTemplate.queryForObject(
                "SELECT updated_at FROM guids WHERE guid_id = ?", OffsetDateTime.class, guidId);
        this.applySchema();
        this.entityManager.clear();

        assertThat(this.readTemplateIdNullability()).isEqualTo("YES");
        assertThat(this.jdbcTemplate.queryForObject(
                "SELECT template_id FROM guids WHERE guid_id = ?", Long.class, guidId)).isEqualTo(templateId);
        assertThat(this.jdbcTemplate.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.columns
                    WHERE table_schema = current_schema() AND table_name = 'guids' AND column_name = 'structure_version'
                )
                """, Boolean.class)).isFalse();
        GuidEntity reapplied = this.guidRepository.findById(guidId).orElseThrow();
        assertThat(reapplied.getTitle()).isEqualTo("수정한 자기소개서 가이드");
        assertThat(reapplied.getContent()).isEqualTo(content);
        assertThat(reapplied.getGuidType()).isEqualTo(GuidType.COVER_LETTER);
        assertThat(reapplied.getStatus()).isEqualTo(GuidStatus.DRAFT);
        assertThat(reapplied.getCreatedAt()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(reapplied.getUpdatedAt()).isEqualTo(updatedAt.toInstant());
        assertThat(this.insertGuide(GuidType.COVER_LETTER, templateId, "새 자기소개서 가이드", content))
                .isGreaterThan(guidId);
        assertThat(this.jdbcTemplate.queryForObject("SELECT title FROM templates WHERE template_id = ?",
                String.class, templateId)).isEqualTo("기존 템플릿");
        assertThat(this.jdbcTemplate.queryForObject("SELECT name FROM sources WHERE source_id = ?",
                String.class, sourceId)).isEqualTo("기존 소스");
    }

    /** 빈 검증 스키마에서 원본 ID를 생략할 수 있고 재적용 시 해당 행을 보존한다. */
    @Test
    public void acceptsNullTemplateIdOnFreshSchemaAndReapplication() {
        String schemaName = "guid_repository_" + UUID.randomUUID().toString().replace("-", "");
        this.jdbcTemplate.execute("CREATE SCHEMA " + schemaName);
        this.jdbcTemplate.execute("SET LOCAL search_path TO " + schemaName);
        this.applySchema();
        assertThat(this.readTemplateIdNullability()).isEqualTo("YES");

        Long guidId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, title, status, content)
                VALUES ('RESUME', '신규 스키마 가이드', 'DRAFT', '{"pages":[]}')
                RETURNING guid_id
                """, Long.class);
        String saved = this.jdbcTemplate.queryForObject(
                "SELECT to_jsonb(guids)::text FROM guids WHERE guid_id = ?", String.class, guidId);
        this.applySchema();

        assertThat(this.readTemplateIdNullability()).isEqualTo("YES");
        assertThat(this.jdbcTemplate.queryForObject(
                "SELECT template_id FROM guids WHERE guid_id = ?", Long.class, guidId)).isNull();
        assertThat(this.jdbcTemplate.queryForObject(
                "SELECT to_jsonb(guids)::text FROM guids WHERE guid_id = ?", String.class, guidId)).isEqualTo(saved);
    }

    /** 같은 제목과 콘텐츠를 다시 적용해도 수정 시각이 유지된다. */
    @Test
    public void preservesTimestampForUnchangedGuide() {
        Map<String, Object> content = Map.of("pages", List.of(Map.of("pageNumber", 1,
                "blocks", List.of(Map.of("blockId", 3, "materials", Map.of("sourceIds", List.of(105L)))))));
        long guidId = this.insertGuide(GuidType.RESUME, LEGACY_TEMPLATE_ID, "이력서 가이드", content);
        GuidEntity guid = this.guidRepository.findById(guidId).orElseThrow();
        Instant updatedAt = guid.getUpdatedAt();
        assertThat(updatedAt).isEqualTo(guid.getCreatedAt());

        guid.update("이력서 가이드", content);
        this.guidRepository.flush();
        this.entityManager.clear();

        GuidEntity restored = this.guidRepository.findById(guidId).orElseThrow();
        assertThat(restored.getUpdatedAt()).isEqualTo(updatedAt);
    }

    /** 제목 또는 콘텐츠의 변경은 수정 시각을 갱신한다. */
    @Test
    public void updatesTimestampForTitleOrContentChanges() {
        Map<String, Object> content = Map.of("pages", List.of());
        long guidId = this.insertGuide(GuidType.RESUME, LEGACY_TEMPLATE_ID, "이력서 가이드", content);
        OffsetDateTime previousUpdatedAt = OffsetDateTime.parse("2026-01-02T00:00:00Z");
        this.jdbcTemplate.update("UPDATE guids SET updated_at = ? WHERE guid_id = ?", previousUpdatedAt, guidId);
        this.entityManager.clear();

        GuidEntity guid = this.guidRepository.findById(guidId).orElseThrow();
        Instant createdAt = guid.getCreatedAt();
        guid.update("수정한 가이드", content);
        this.guidRepository.flush();
        this.entityManager.clear();

        GuidEntity renamed = this.guidRepository.findById(guidId).orElseThrow();
        assertThat(renamed.getTitle()).isEqualTo("수정한 가이드");
        assertThat(renamed.getContent()).isEqualTo(content);
        assertThat(renamed.getUpdatedAt()).isAfter(previousUpdatedAt.toInstant());

        this.jdbcTemplate.update("UPDATE guids SET updated_at = ? WHERE guid_id = ?", previousUpdatedAt, guidId);
        this.entityManager.clear();
        GuidEntity contentEdit = this.guidRepository.findById(guidId).orElseThrow();
        Map<String, Object> updatedContent = Map.of("pages", List.of(Map.of("pageNumber", 1)));
        contentEdit.update("수정한 가이드", updatedContent);
        this.guidRepository.flush();
        this.entityManager.clear();

        GuidEntity updated = this.guidRepository.findById(guidId).orElseThrow();
        assertThat(updated.getContent()).isEqualTo(updatedContent);
        assertThat(updated.getUpdatedAt()).isAfter(previousUpdatedAt.toInstant());
        assertThat(updated.getCreatedAt()).isEqualTo(createdAt);
    }

    /** 현재 테스트 트랜잭션에 스키마 초기화 SQL을 적용한다. */
    private void applySchema() {
        this.jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
            return null;
        });
    }

    /**
     * 현재 검증 스키마에서 원본 ID 컬럼의 NULL 허용 여부를 읽는다.
     *
     * @return NULL을 허용하면 YES, 제약이 있으면 NO
     */
    private String readTemplateIdNullability() {
        return this.jdbcTemplate.queryForObject("""
                SELECT is_nullable FROM information_schema.columns
                WHERE table_schema = current_schema() AND table_name = 'guids' AND column_name = 'template_id'
                """, String.class);
    }

    /**
     * 현재 애플리케이션이 읽을 수 있는 가이드 픽스처를 저장한다.
     *
     * @param guidType 가이드 유형
     * @param templateId 기존 매핑과 호환되는 원본 ID 값
     * @param title 가이드 제목
     * @param content 복사한 템플릿 구조와 작성 설정
     * @return 저장한 가이드 식별자
     */
    private long insertGuide(GuidType guidType, long templateId, String title, Map<String, Object> content) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, template_id, title, status, content)
                VALUES (?, ?, ?, 'DRAFT', CAST(? AS jsonb))
                RETURNING guid_id
                """, Long.class, guidType.name(), templateId, title, this.jsonMapper.writeValueAsString(content));
    }

    /**
     * 기존 데이터 검증용 템플릿을 저장한다.
     *
     * @return 생성한 템플릿 식별자
     */
    private Long insertTemplate() {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (document_type, title, structure)
                VALUES ('RESUME', '기존 템플릿', '{"pages":[]}')
                RETURNING template_id
                """, Long.class);
    }
}

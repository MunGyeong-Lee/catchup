package com.moon.catchup.repository.guid;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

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

/** PostgreSQL에서 가이드 저장 구조를 검증한다. */
@SpringBootTest
@Transactional
public class GuidRepositoryTest {
    @Autowired private GuidRepository guidRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbcTemplate;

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
        GuidEntity saved = this.guidRepository.saveAndFlush(
                new GuidEntity(GuidType.RESUME, templateId, "이력서 가이드", content));
        this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId);
        this.entityManager.clear();

        GuidEntity restored = this.guidRepository.findById(saved.getGuidId()).orElseThrow();
        assertThat(restored.getTemplateId()).isEqualTo(templateId);
        assertThat(restored.getTitle()).isEqualTo("이력서 가이드");
        assertThat(restored.getGuidType()).isEqualTo(GuidType.RESUME);
        assertThat(restored.getContent()).isEqualTo(content);
        assertThat(restored.getStatus()).isEqualTo(GuidStatus.DRAFT);
        assertThat(restored.getStructureVersion()).isEqualTo(1);
        assertThat(restored.getCreatedAt()).isNotNull();
        assertThat(restored.getUpdatedAt()).isEqualTo(restored.getCreatedAt());
    }

    /** 스키마를 다시 적용해도 자기소개서의 문단 순서와 기존 데이터를 유지한다. */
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
        GuidEntity saved = this.guidRepository.saveAndFlush(
                new GuidEntity(GuidType.COVER_LETTER, templateId, "자기소개서 가이드", content));

        this.jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
            return null;
        });
        this.entityManager.clear();

        GuidEntity restored = this.guidRepository.findById(saved.getGuidId()).orElseThrow();
        assertThat(restored.getGuidType()).isEqualTo(GuidType.COVER_LETTER);
        assertThat(restored.getContent()).isEqualTo(content);
        assertThat(this.jdbcTemplate.queryForObject("SELECT title FROM templates WHERE template_id = ?",
                String.class, templateId)).isEqualTo("기존 템플릿");
        assertThat(this.jdbcTemplate.queryForObject("SELECT name FROM sources WHERE source_id = ?",
                String.class, sourceId)).isEqualTo("기존 소스");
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

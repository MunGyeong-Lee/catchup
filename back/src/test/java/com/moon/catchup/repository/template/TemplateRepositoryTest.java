package com.moon.catchup.repository.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneOffset;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.domain.template.TemplateSummaryVo;
import com.moon.catchup.domain.template.TemplateVo;
import com.moon.catchup.service.template.TemplateService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** DB에서 템플릿을 복원하고 목록 조회와 스키마 재실행을 검증한다. */
@SpringBootTest
@Transactional
public class TemplateRepositoryTest {
    private static final String STRUCTURE = """
            {
              "pages": [
                {
                  "orientation": "PORTRAIT",
                  "blocks": [
                    {
                      "id": 1,
                      "type": "IMAGE_PLACEHOLDER",
                      "placement": { "row": 1, "column": 1, "columnSpan": 4 }
                    },
                    {
                      "id": 2,
                      "type": "TEXT",
                      "title": "지원동기",
                      "placement": { "row": 1, "column": 5, "columnSpan": 8 }
                    },
                    {
                      "id": 3,
                      "type": "TEXT",
                      "title": "자기소개",
                      "placement": { "row": 2, "column": 1, "columnSpan": 12 }
                    }
                  ]
                },
                {
                  "orientation": "PORTRAIT",
                  "blocks": [
                    {
                      "id": 4,
                      "type": "TEXT",
                      "title": "경력",
                      "placement": { "row": 1, "column": 1, "columnSpan": 12 }
                    }
                  ]
                }
              ]
            }
            """;

    @Autowired private TemplateRepository templateRepository;
    @Autowired private TemplateService templateService;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbcTemplate;

    /** DB가 생성한 등록 정보와 페이지 순서, 숫자 블록 식별자, 그리드 배치를 복원한다. */
    @Test
    public void restoresStoredTemplate() {
        Long templateId = this.insertTemplate("기본 이력서", TemplateDocumentType.RESUME, STRUCTURE);
        this.entityManager.clear();

        TemplateVo restored = this.templateService.getTemplate(templateId);
        JsonMapper jsonMapper = JsonMapper.shared();

        assertThat(restored.getTemplateId()).isEqualTo(templateId);
        assertThat(restored.getDocumentType()).isEqualTo(TemplateDocumentType.RESUME);
        assertThat(this.jdbcTemplate.queryForObject(
                "SELECT document_type FROM templates WHERE template_id = ?", String.class, templateId))
                .isEqualTo("RESUME");
        assertThat(restored.getTitle()).isEqualTo("기본 이력서");
        assertThat(restored.getCreatedAt()).isNotNull();
        JsonNode rawStructure = jsonMapper.valueToTree(this.templateRepository.findById(templateId).orElseThrow().getStructure());
        assertThat(rawStructure).isEqualTo(jsonMapper.readTree(STRUCTURE));
    }

    /** 문단형 상세 조회에서 저장한 문항 순서와 각 문항의 문단을 복원한다. */
    @Test
    public void restoresStoredParagraphTemplate() {
        String structure = """
                {"pages":[
                    {"headingId":31,"paragraphIds":[1,2,3]},
                    {"headingId":14,"paragraphIds":[1,2]}
                ]}
                """;
        Long templateId = this.insertTemplate("기본 자기소개서", TemplateDocumentType.COVER_LETTER, structure);
        this.entityManager.clear();

        TemplateVo restored = this.templateService.getTemplate(templateId);
        JsonMapper jsonMapper = JsonMapper.shared();

        assertThat(restored.getTemplateId()).isEqualTo(templateId);
        assertThat(restored.getDocumentType()).isEqualTo(TemplateDocumentType.COVER_LETTER);
        assertThat(restored.getTitle()).isEqualTo("기본 자기소개서");
        assertThat(restored.getCreatedAt()).isNotNull();
        JsonNode restoredStructure = jsonMapper.valueToTree(restored.toStoredStructure());
        assertThat(restoredStructure).isEqualTo(jsonMapper.readTree(structure));
    }

    /** DB에 없는 식별자의 상세 요청에 템플릿 없음 오류를 반환한다. */
    @Test
    public void rejectsMissingTemplateDetail() {
        assertThatThrownBy(() -> this.templateService.getTemplate(Long.MAX_VALUE))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.TEMPLATE_NOT_FOUND));
    }

    /** 등록 시각과 식별자의 내림차순을 조회하고 페이지가 바뀌어도 순서와 건수가 유지되는지 확인한다. */
    @Test
    public void listsSummariesInRegistrationOrderAcrossPages() {
        Instant newer = Instant.parse("2026-11-20T10:00:00Z");
        Instant older = Instant.parse("2026-11-19T10:00:00Z");
        Long lowerId = this.insertTemplate("같은 시각의 첫 템플릿", TemplateDocumentType.RESUME, newer);
        Long higherId = this.insertTemplate("같은 시각의 둘째 템플릿", TemplateDocumentType.PORTFOLIO, newer);
        Long olderId = this.insertTemplate("먼저 등록한 템플릿", TemplateDocumentType.RESUME, older);

        Page<TemplateSummaryVo> first = this.templateService.list(1, 1);
        TemplateSummaryVo summary = first.getContent().getFirst();
        assertThat(summary.getTemplateId()).isEqualTo(higherId);
        assertThat(summary.getTitle()).isEqualTo("같은 시각의 둘째 템플릿");
        assertThat(summary.getDocumentType()).isEqualTo(TemplateDocumentType.PORTFOLIO);
        assertThat(summary.getCreatedAt()).isEqualTo(newer);
        assertThat(first.getNumber()).isZero();
        assertThat(first.getSize()).isEqualTo(1);
        assertThat(first.getTotalPages()).isEqualTo(3);
        assertThat(first.getTotalElements()).isEqualTo(3);
        assertThat(this.templateService.list(2, 1).getContent())
                .extracting(TemplateSummaryVo::getTemplateId).containsExactly(lowerId);
        assertThat(this.templateService.list(3, 1).getContent())
                .extracting(TemplateSummaryVo::getTemplateId).containsExactly(olderId);
        assertThat(this.templateService.list(2, 1).getContent())
                .extracting(TemplateSummaryVo::getTemplateId).containsExactly(lowerId);

        Page<TemplateSummaryVo> pastLast = this.templateService.list(4, 1);
        assertThat(pastLast.getContent()).isEmpty();
        assertThat(pastLast.getTotalElements()).isEqualTo(3);
        Page<TemplateSummaryVo> largeOffset = this.templateService.list(Integer.MAX_VALUE, 2);
        assertThat(largeOffset.getContent()).isEmpty();
        assertThat(largeOffset.getTotalElements()).isEqualTo(3);
    }

    /** 저장된 템플릿이 없으면 전체 건수와 목록이 비어 있는지 확인한다. */
    @Test
    public void returnsEmptyPageWhenNoTemplatesExist() {
        Page<TemplateSummaryVo> page = this.templateService.list(1, 100);

        assertThat(page.getContent()).isEmpty();
        assertThat(page.getTotalElements()).isZero();
        assertThat(page.getTotalPages()).isZero();
    }

    /** 범위를 벗어난 페이지 번호와 크기를 공통 검증 오류로 처리하는지 확인한다. */
    @Test
    public void rejectsInvalidPageNumberAndSize() {
        assertPageValidation(0, 20, "page_number");
        assertPageValidation(1, 0, "page_size");
        assertPageValidation(1, 101, "page_size");
    }

    /**
     * 지정한 등록 시각으로 목록 검증용 템플릿을 저장한다.
     * @param title 템플릿 제목
     * @param documentType 문서 유형
     * @param createdAt 등록 시각
     * @return 저장한 템플릿 식별자
     */
    private Long insertTemplate(String title, TemplateDocumentType documentType, Instant createdAt) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (title, document_type, structure, created_at)
                VALUES (?, ?, CAST(? AS jsonb), ?)
                RETURNING template_id
                """, Long.class, title, documentType.name(), STRUCTURE, createdAt.atOffset(ZoneOffset.UTC));
    }

    /**
     * 유효하지 않은 페이지 입력과 연결된 검증 오류를 확인한다.
     * @param pageNumber 페이지 번호
     * @param pageSize 페이지 크기
     * @param fieldName 오류 응답에 들어갈 필드
     */
    private void assertPageValidation(int pageNumber, int pageSize, String fieldName) {
        assertThatThrownBy(() -> this.templateService.list(pageNumber, pageSize))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(error.getFieldErrors()).containsOnlyKeys(fieldName);
                });
    }

    /**
     * JSONB에 기존 형태의 상세 조회용 구조를 저장한다.
     *
     * @param title 템플릿 제목
     * @param documentType 문서 유형
     * @param structure 저장할 편집 구조 JSON
     * @return 저장한 템플릿 식별자
     */
    private Long insertTemplate(String title, TemplateDocumentType documentType, String structure) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (title, document_type, structure)
                VALUES (?, ?, CAST(? AS jsonb))
                RETURNING template_id
                """, Long.class, title, documentType.name(), structure);
    }

    /** 공통 스크립트를 다시 적용해도 기존 소스와 템플릿이 유지된다. */
    @Test
    public void preservesDataOnSchemaReapplication() {
        Long sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources (source_type, name, details)
                VALUES ('OTHER_TEXT', '기존 소스', '{"content":"기존 본문"}')
                RETURNING source_id
                """, Long.class);
        Long templateId = this.insertTemplate("기존 템플릿", TemplateDocumentType.PORTFOLIO, STRUCTURE);

        this.jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("schema.sql"));
            return null;
        });
        this.entityManager.clear();

        String sourceName = this.jdbcTemplate.queryForObject(
                "SELECT name FROM sources WHERE source_id = ?", String.class, sourceId);
        assertThat(sourceName).isEqualTo("기존 소스");
        assertThat(this.templateRepository.findById(templateId).orElseThrow().getTitle())
                .isEqualTo("기존 템플릿");
    }
}

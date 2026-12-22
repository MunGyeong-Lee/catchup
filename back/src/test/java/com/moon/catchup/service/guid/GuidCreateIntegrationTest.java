package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidEntity.GuidStatus;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.repository.guid.GuidRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 가이드 등록 서비스의 PostgreSQL 저장과 원본 복사를 검증한다. */
@SpringBootTest
@Transactional
public class GuidCreateIntegrationTest {
    @Autowired private GuidService guidService;
    @Autowired private GuidRepository guidRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;

    /** 명시한 빈 선택과 직접 입력, 기존 등록을 유지하고 자동 요청에서만 최근 본인 경험을 제한한다. */
    @Test
    public void assignsOnlyMissingMaterialsOnOptIn() {
        long templateId = this.insertTemplate("RESUME", """
                {"pages":[{"orientation":"PORTRAIT","blocks":[
                  {"id":1,"type":"TEXT","title":"프로젝트","placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}},
                  {"id":2,"type":"TEXT","title":"경험","placement":{"row":2,"column":1,"columnSpan":12,"rowSpan":1}},
                  {"id":3,"type":"TEXT","title":"경험","placement":{"row":3,"column":1,"columnSpan":12,"rowSpan":1}}
                ]}]}
                """);
        this.insertSource("EXPERIENCE", "오래된 자료", "{}");
        long first = this.insertSource("EXPERIENCE", "배포", "{}");
        long second = this.insertSource("EXPERIENCE", "검증", "{}");
        this.insertSource("EXPERIENCE", "연락처 포함", """
                {"contribution":"담당자 a@example.test"}
                """);
        this.insertSource("REFERENCE", "참고", "{}");
        this.insertSource("TARGET_COMPANY", "다른 공고", "{}");
        String payload = """
                {"guid_type":"RESUME","template_id":%d,"title":"추천","auto_materials":%s,
                 "pages":[{"page_number":1,"blocks":[{"block_id":1},
                 {"block_id":2,"materials":{"source_ids":[]}},
                 {"block_id":3,"materials":{"direct_input":"수동"}}]}]}
                """;
        GuidEntity previous = this.reload(this.create(payload.formatted(templateId, false)));
        JsonNode original = this.jsonMapper.valueToTree(previous.getContent());
        assertThat(original.at("/pages/0/blocks/0/materials/sourceIds").isMissingNode()).isTrue();
        GuidEntity created = this.reload(this.create(payload.formatted(templateId, true)));
        JsonNode content = this.jsonMapper.valueToTree(created.getContent());
        JsonNode blocks = content.at("/pages/0/blocks");
        assertThat(blocks.at("/0/materials/sourceIds").valueStream().map(JsonNode::asLong)).containsExactly(second, first);
        assertThat(blocks.at("/1/materials/sourceIds").isEmpty()).isTrue();
        assertThat(blocks.at("/2/materials/directInput").asString()).isEqualTo("수동");
        assertThat(blocks.at("/2/materials/sourceIds").isEmpty()).isTrue();
    }

    /** 그리드 페이지·블록 순서를 복원하고 소재와 문체의 식별자와 직접 입력값을 저장한다. */
    @Test
    public void storesGridSettingsInTemplateOrder() {
        String structure = """
                {"pages":[
                  {"orientation":"PORTRAIT","blocks":[
                    {"id":1,"type":"TEXT","title":null,"placement":{"row":1,"column":1,"columnSpan":6,"rowSpan":1}},
                    {"id":2,"type":"TEXT","title":null,"placement":{"row":1,"column":7,"columnSpan":6,"rowSpan":1}}]},
                  {"orientation":"LANDSCAPE","blocks":[
                    {"id":3,"type":"TEXT","title":null,"placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}}]}
                ]}
                """;
        long templateId = this.insertTemplate("RESUME", structure);
        long materialId = this.insertSource("EXPERIENCE", "경험", """
                {"contribution":"기존 기여 내용"}
                """);
        long styleId = this.insertSource("REFERENCE", "간결체", """
                {"content":"결론부터 작성","referenceScopes":["WRITING_STYLE"]}
                """);
        long guidId = this.create("""
                {"guid_type":"RESUME","template_id":%d,"title":"  이력서 가이드  ","pages":[
                  {"page_number":2,"blocks":[{"block_id":3}]},
                  {"page_number":1,"blocks":[
                    {"block_id":2,"materials":{"source_ids":[%d],"direct_input":"직접 소재"},
                     "writing_style":{"source_id":%d,"direct_input":"직접 문체"},"example":"예시"},
                    {"block_id":1}]}
                ]}
                """.formatted(templateId, materialId, styleId));
        this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId);

        GuidEntity guid = this.reload(guidId);
        JsonNode content = this.jsonMapper.valueToTree(guid.getContent());
        assertThat(guid.getGuidType()).isEqualTo(GuidType.RESUME);
        assertThat(guid.getTitle()).isEqualTo("이력서 가이드");
        assertThat(guid.getStatus()).isEqualTo(GuidStatus.DRAFT);
        assertThat(content.path("templateStructure")).isEqualTo(this.jsonMapper.readTree(structure));
        JsonNode page = content.path("pages").get(0);
        assertThat(page.path("pageNumber").asInt()).isEqualTo(1);
        assertThat(page.path("blocks").get(0).path("blockId").asInt()).isEqualTo(1);
        JsonNode block = page.path("blocks").get(1);
        assertThat(block.path("blockId").asInt()).isEqualTo(2);
        assertThat(block.path("example").asString()).isEqualTo("예시");
        JsonNode materials = block.path("materials");
        assertThat(materials.propertyNames()).containsExactlyInAnyOrder("sourceIds", "directInput");
        assertThat(materials.path("directInput").asString()).isEqualTo("직접 소재");
        assertThat(materials.path("sourceIds").valueStream().map(JsonNode::asLong)).containsExactly(materialId);
        JsonNode style = block.path("writingStyle");
        assertThat(style.propertyNames()).containsExactlyInAnyOrder("sourceId", "directInput");
        assertThat(style.path("directInput").asString()).isEqualTo("직접 문체");
        assertThat(style.path("sourceId").asLong()).isEqualTo(styleId);
    }

    /** 자기소개서 소재에 지원회사를 담고 템플릿 문단 순서와 빈 지침을 보존한다. */
    @Test
    public void storesCoverLetterParagraphsAndTargetCompany() {
        String structure = """
                {"pages":[{"headingId":1,"paragraphIds":[1,2]}]}
                """;
        long templateId = this.insertTemplate("COVER_LETTER", structure);
        long companyId = this.insertSource("TARGET_COMPANY", "지원회사", """
                {"companyName":"Catchup"}
                """);
        long guidId = this.create("""
                {"guid_type":"COVER_LETTER","template_id":%d,"title":"자기소개서 가이드",
                 "pages":[{"page_number":1,"question":"지원 동기","guidelines":"700자",
                   "materials":{"source_ids":[%d]},
                   "paragraphs":[{"paragraph_id":2,"guidelines":"성과로 마무리"},{"paragraph_id":1,"guidelines":""}]}]}
                """.formatted(templateId, companyId));

        GuidEntity guid = this.reload(guidId);
        JsonNode content = this.jsonMapper.valueToTree(guid.getContent());
        assertThat(guid.getGuidType()).isEqualTo(GuidType.COVER_LETTER);
        assertThat(guid.getTitle()).isEqualTo("자기소개서 가이드");
        assertThat(guid.getStatus()).isEqualTo(GuidStatus.DRAFT);
        assertThat(content.path("templateStructure")).isEqualTo(this.jsonMapper.readTree(structure));
        JsonNode page = content.path("pages").get(0);
        assertThat(page.path("question").asString()).isEqualTo("지원 동기");
        assertThat(page.path("guidelines").asString()).isEqualTo("700자");
        assertThat(page.path("paragraphs").get(0).path("paragraphId").asInt()).isEqualTo(1);
        assertThat(page.path("paragraphs").get(0).path("guidelines").asString()).isEmpty();
        JsonNode materials = page.path("materials");
        assertThat(materials.propertyNames()).containsExactly("sourceIds");
        assertThat(materials.path("sourceIds").valueStream().map(JsonNode::asLong)).containsExactly(companyId);
    }

    /** 여러 작성 설정 중 뒤에 나오는 소스가 없어도 가이드를 남기지 않는다. */
    @Test
    public void leavesNoGuideWhenSourceValidationFails() {
        long templateId = this.insertTemplate("COVER_LETTER", """
                {"pages":[{"headingId":1,"paragraphIds":[1]},{"headingId":2,"paragraphIds":[1]}]}
                """);
        long materialId = this.insertSource("TARGET_COMPANY", "지원회사", """
                {"companyName":"Catchup"}
                """);
        long count = this.guidRepository.count();

        assertThatThrownBy(() -> this.create("""
                {"guid_type":"COVER_LETTER","template_id":%d,"title":"실패 검증",
                 "pages":[
                   {"page_number":1,"materials":{"source_ids":[%d]},
                    "paragraphs":[{"paragraph_id":1,"guidelines":""}]},
                   {"page_number":2,"materials":{"source_ids":[%d]},
                    "paragraphs":[{"paragraph_id":1,"guidelines":""}]}
                 ]}
                """.formatted(templateId, materialId, Long.MAX_VALUE)))
                .isInstanceOfSatisfying(ApiException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.SOURCE_NOT_FOUND));

        assertThat(this.guidRepository.count()).isEqualTo(count);
    }

    /**
     * 템플릿을 PostgreSQL에 저장한다.
     *
     * @param type 저장할 템플릿 유형
     * @param structure 구조 JSON
     * @return 템플릿 식별자
     */
    private long insertTemplate(String type, String structure) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (document_type, title, structure)
                VALUES (?, '기본 템플릿', CAST(? AS jsonb))
                RETURNING template_id
                """, Long.class, type, structure);
    }

    /**
     * 소재와 문체 선택에 사용할 소스를 저장한다.
     *
     * @param type 소스 유형
     * @param name 소스 이름
     * @param details 상세 정보 JSON
     * @return 저장한 소스 식별자
     */
    private long insertSource(String type, String name, String details) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO sources (source_type, name, details)
                VALUES (?, ?, CAST(? AS jsonb))
                RETURNING source_id
                """, Long.class, type, name, details);
    }

    /**
     * JSON 요청을 실제 서비스에서 등록한다.
     *
     * @param json 등록 요청 JSON
     * @return 저장한 가이드 식별자
     */
    private long create(String json) {
        return this.guidService.create(this.jsonMapper.readValue(json, GuidCreateRequest.class));
    }

    /**
     * 영속성 컨텍스트를 초기화한 후 DB에서 가이드를 조회한다.
     *
     * @param guidId 저장한 가이드 식별자
     * @return DB에서 읽은 가이드
     */
    private GuidEntity reload(long guidId) {
        this.entityManager.flush();
        this.entityManager.clear();
        return this.guidRepository.findById(guidId).orElseThrow();
    }
}

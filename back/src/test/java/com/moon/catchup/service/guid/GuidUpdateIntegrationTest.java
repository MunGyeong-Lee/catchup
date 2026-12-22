package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.guid.dto.GuidUpdateRequest;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.repository.guid.GuidRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 저장된 템플릿 복사본을 사용하는 가이드 수정과 PostgreSQL 트랜잭션을 검증한다. */
@SpringBootTest
@Transactional
public class GuidUpdateIntegrationTest {
    private static final Instant PREVIOUS_UPDATE = Instant.parse("2026-01-02T00:00:00Z");
    private static final String GRID_STRUCTURE = """
            {"pages":[
              {"orientation":"PORTRAIT","blocks":[
                {"id":7,"type":"TEXT","title":null,"placement":{"row":1,"column":1,"columnSpan":6,"rowSpan":1}},
                {"id":3,"type":"TEXT","title":null,"placement":{"row":1,"column":7,"columnSpan":6,"rowSpan":1}}]},
              {"orientation":"LANDSCAPE","blocks":[
                {"id":9,"type":"TEXT","title":null,"placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}}]}
            ]}
            """;
    private static final String COVER_STRUCTURE = """
            {"pages":[{"headingId":1,"paragraphIds":[3,1]}]}
            """;
    private static final String COVER_CONTENT = """
            {"templateStructure":%s,"pages":[{"pageNumber":1,"question":"기존 문항","paragraphs":[
              {"paragraphId":3,"guidelines":"기존 지침"},{"paragraphId":1,"guidelines":""}
            ]}]}
            """.formatted(COVER_STRUCTURE);
    private static final String COVER_UPDATE = """
            {"guid_type":"COVER_LETTER","title":"  수정한 제목  ","pages":[{"page_number":1,
              "question":"수정한 문항","guidelines":"700자 이내",
              "paragraphs":[{"paragraph_id":1,"guidelines":""},{"paragraph_id":3,"guidelines":"수정한 지침"}]
            }]}
            """;

    @Autowired private GuidService guidService;
    @Autowired private GuidRepository guidRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private PlatformTransactionManager transactionManager;

    /** 기존 DRAFT에 본문을 추가하고 같은 블록 ID가 다른 페이지에서 독립적으로 저장되는지 검증한다. */
    @Test
    public void restoresGridBodiesAndPreservesSettingsAndReferences() {
        long materialId = this.insertSource("EXPERIENCE");
        long styleId = this.insertSource("REFERENCE");
        String storedContent = """
                {"templateStructure":%s,"pages":[
                  {"pageNumber":1,"blocks":[{"blockId":7,"materials":{"sourceIds":[%d]},
                    "writingStyle":{"sourceId":%d}},{"blockId":3}]},
                  {"pageNumber":2,"blocks":[{"blockId":7}]}
                ]}
                """.formatted(GRID_STRUCTURE.replace("\"id\":9", "\"id\":7"), materialId, styleId);
        long guidId = this.insertGuide("RESUME", storedContent);

        assertThat(this.guidService.getBodyList(guidId)).isEmpty();
        this.guidService.updateBody(guidId, GuidBodyVo.of(1, 7, "첫 초안"));
        this.guidService.updateBody(guidId, GuidBodyVo.of(2, 7, ""));
        this.guidService.updateBody(guidId, GuidBodyVo.of(1, 7, "  편집한 첫째 줄\n둘째 줄  "));

        JsonNode before = this.jsonMapper.readTree(storedContent);
        JsonNode afterBodyWrite = this.jsonMapper.valueToTree(this.reload(guidId).getContent());
        assertThat(afterBodyWrite.path("templateStructure")).isEqualTo(before.path("templateStructure"));
        assertThat(afterBodyWrite.path("pages")).isEqualTo(before.path("pages"));

        this.update(guidId, """
                {"guid_type":"RESUME","title":"기존 제목","pages":[
                  {"page_number":1,"blocks":[{"block_id":7,"materials":{"source_ids":[%d]},
                    "writing_style":{"source_id":%d},"example":"새 예시"},{"block_id":3}]},
                  {"page_number":2,"blocks":[{"block_id":7}]}
                ]}
                """.formatted(materialId, styleId));

        JsonNode afterSettingsWrite = this.jsonMapper.valueToTree(this.reload(guidId).getContent());
        assertThat(afterSettingsWrite.path("bodies")).isEqualTo(afterBodyWrite.path("bodies"));
        assertThat(afterSettingsWrite.path("templateStructure")).isEqualTo(before.path("templateStructure"));
        assertThat(afterSettingsWrite.at("/pages/0/blocks/0/materials/sourceIds/0").asLong()).isEqualTo(materialId);
        assertThat(afterSettingsWrite.at("/pages/0/blocks/0/writingStyle/sourceId").asLong()).isEqualTo(styleId);
        assertThat(afterSettingsWrite.at("/pages/0/blocks/0/example").asString()).isEqualTo("새 예시");
        assertThat(this.guidService.getBodyList(guidId))
                .extracting(GuidBodyVo::getPageNumber, GuidBodyVo::getTargetId, GuidBodyVo::getText)
                .containsExactly(tuple(1, 7, "  편집한 첫째 줄\n둘째 줄  "),
                        tuple(2, 7, ""));
    }

    /** 본문이 없는 자기소개서에 문단 본문을 저장하고 같은 본문을 저장하면 수정 시각을 유지한다. */
    @Test
    public void restoresParagraphBodyAndPreservesTimestampForUnchangedWrite() {
        long guidId = this.insertGuide("COVER_LETTER", COVER_CONTENT);
        GuidBodyVo body = GuidBodyVo.of(1, 3, "저장할 문단");

        assertThat(this.guidService.getBodyList(guidId)).isEmpty();
        this.guidService.updateBody(guidId, body);
        Instant updatedAt = this.reload(guidId).getUpdatedAt();
        assertThat(updatedAt).isAfter(PREVIOUS_UPDATE);
        this.guidService.updateBody(guidId, body);
        assertThat(this.reload(guidId).getUpdatedAt()).isEqualTo(updatedAt);

        this.update(guidId, COVER_UPDATE);
        this.reload(guidId);

        assertThat(this.guidService.getBodyList(guidId))
                .extracting(GuidBodyVo::getPageNumber, GuidBodyVo::getTargetId, GuidBodyVo::getText)
                .containsExactly(tuple(1, 3, "저장할 문단"));
    }

    /** 없는 페이지·문단과 null 본문을 거부하고 기존 본문을 보존한다. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void rejectsInvalidBodyUpdatesWithoutChangingStoredBody() {
        long guidId = this.insertGuide("COVER_LETTER", COVER_CONTENT);
        try {
            this.guidService.updateBody(guidId, GuidBodyVo.of(1, 3, "기존 본문"));
            for (GuidBodyVo body : List.of(GuidBodyVo.of(2, 3, "없는 페이지"),
                    GuidBodyVo.of(1, 4, "없는 문단"), GuidBodyVo.of(1, 3, null))) {
                assertThatThrownBy(() -> this.guidService.updateBody(guidId, body))
                        .isInstanceOfSatisfying(ApiException.class,
                                exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
            }
            assertThat(this.guidService.getBodyList(guidId))
                    .extracting(GuidBodyVo::getText)
                    .containsExactly("기존 본문");
        } finally {
            this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", guidId);
        }
    }

    /** 작성 설정을 읽은 뒤 다른 트랜잭션이 본문을 저장하면 이전 JSONB의 쓰기를 거부한다. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void preservesCommittedBodyWhenStaleSettingsWriteConflicts() {
        long guidId = this.insertGuide("COVER_LETTER", COVER_CONTENT);
        try {
            TransactionTemplate settingsTransaction = new TransactionTemplate(this.transactionManager);
            assertThatThrownBy(() -> settingsTransaction.executeWithoutResult(status -> {
                assertThat(this.guidService.getBodyList(guidId)).isEmpty();
                CompletableFuture.runAsync(() -> this.guidService.updateBody(guidId, GuidBodyVo.of(1, 3, "먼저 확정된 본문")))
                        .orTimeout(10, TimeUnit.SECONDS)
                        .join();
                this.update(guidId, COVER_UPDATE);
            })).isInstanceOf(OptimisticLockingFailureException.class);

            assertThat(this.guidService.get(guidId).getTitle()).isEqualTo("기존 제목");
            assertThat(this.guidService.getBodyList(guidId))
                    .extracting(GuidBodyVo::getText)
                    .containsExactly("먼저 확정된 본문");
        } finally {
            this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", guidId);
        }
    }

    /** 원본 블록이 바뀌어도 복사본의 블록 순서와 기존 JSONB 필드를 보존한다. */
    @Test
    public void updatesGridSettingsAfterOriginalTemplateChanges() {
        long templateId = this.insertTemplate("RESUME", GRID_STRUCTURE);
        long guidId = this.insertGuide("RESUME", """
                {"templateStructure":%s,"savedMetadata":{"revision":1},"pages":[
                  {"pageNumber":1,"blocks":[{"blockId":7},{"blockId":3}]},
                  {"pageNumber":2,"blocks":[{"blockId":9}]}
                ]}
                """.formatted(GRID_STRUCTURE.replace("\"orientation\":\"PORTRAIT\"",
                        "\"orientation\":\"PORTRAIT\",\"savedLabel\":\"기존 페이지\"")));
        JsonNode before = this.jsonMapper.valueToTree(this.reload(guidId).getContent());
        String currentStructure = GRID_STRUCTURE.replace("\"id\":9", "\"id\":11");
        this.jdbcTemplate.update("UPDATE templates SET structure = CAST(? AS jsonb) WHERE template_id = ?",
                currentStructure, templateId);
        long materialId = this.insertSource("EXPERIENCE");
        long styleId = this.insertSource("REFERENCE");

        this.update(guidId, """
                {"guid_type":"RESUME","title":"  새 그리드 제목  ","pages":[
                  {"page_number":2,"blocks":[{"block_id":9}]},
                  {"page_number":1,"blocks":[{"block_id":3},{"block_id":7,
                    "materials":{"source_ids":[%d],"direct_input":"직접 소재"},
                    "writing_style":{"source_id":%d},"example":"수정한 예시"}]}
                ]}
                """.formatted(materialId, styleId));

        GuidEntity guid = this.reload(guidId);
        JsonNode content = this.jsonMapper.valueToTree(guid.getContent());
        assertThat(guid.getTitle()).isEqualTo("새 그리드 제목");
        assertThat(guid.getCreatedAt()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(guid.getUpdatedAt()).isAfter(PREVIOUS_UPDATE);
        assertThat(content.path("templateStructure")).isEqualTo(before.path("templateStructure"));
        assertThat(content.path("savedMetadata")).isEqualTo(before.path("savedMetadata"));
        JsonNode pages = content.path("pages");
        assertThat(pages.valueStream().map(page -> page.path("pageNumber").asInt())).containsExactly(1, 2);
        assertThat(pages.get(1).path("blocks").get(0).path("blockId").asInt()).isEqualTo(9);
        JsonNode blocks = pages.get(0).path("blocks");
        assertThat(blocks.valueStream().map(block -> block.path("blockId").asInt())).containsExactly(7, 3);
        assertThat(blocks.get(0).path("materials").path("sourceIds").get(0).asLong()).isEqualTo(materialId);
        assertThat(blocks.get(0).path("writingStyle").path("sourceId").asLong()).isEqualTo(styleId);
        assertThat(blocks.get(0).path("example").asString()).isEqualTo("수정한 예시");
    }

    /** 자기소개서의 기존 작성 설정을 교체하고 문단 순서와 빈 지침을 유지한다. */
    @Test
    public void updatesCoverLetterSettingsInSnapshotOrder() {
        long templateId = this.insertTemplate("COVER_LETTER", COVER_STRUCTURE);
        long guidId = this.insertGuide("COVER_LETTER", COVER_CONTENT);
        String currentStructure = COVER_STRUCTURE.replace("[3,1]", "[1,3]");
        this.jdbcTemplate.update("UPDATE templates SET structure = CAST(? AS jsonb) WHERE template_id = ?",
                currentStructure, templateId);

        this.update(guidId, COVER_UPDATE);

        GuidEntity guid = this.reload(guidId);
        JsonNode content = this.jsonMapper.valueToTree(guid.getContent());
        assertThat(guid.getTitle()).isEqualTo("수정한 제목");
        assertThat(guid.getUpdatedAt()).isAfter(PREVIOUS_UPDATE);
        assertThat(content.path("templateStructure")).isEqualTo(this.jsonMapper.readTree(COVER_STRUCTURE));
        JsonNode page = content.path("pages").get(0);
        assertThat(page.path("question").asString()).isEqualTo("수정한 문항");
        assertThat(page.path("guidelines").asString()).isEqualTo("700자 이내");
        JsonNode paragraphs = page.path("paragraphs");
        assertThat(paragraphs.valueStream().map(paragraph -> paragraph.path("paragraphId").asInt()))
                .containsExactly(3, 1);
        assertThat(paragraphs.valueStream().map(paragraph -> paragraph.path("guidelines").asString()))
                .containsExactly("수정한 지침", "");
    }

    /** 같은 설정을 다시 저장해도 기존 소재와 문체 객체의 표현과 수정 시각을 보존한다. */
    @Test
    public void preservesLegacySettingsAndTimestampForUnchangedSave() {
        long materialId = this.insertSource("EXPERIENCE");
        long styleId = this.insertSource("REFERENCE");
        String legacyContent = """
                {"templateStructure":%s,"pages":[
                  {"pageNumber":1,"blocks":[{"blockId":7,
                    "materials":{"sources":[{"sourceId":%d,"name":"기존 소재"}]},
                    "writingStyle":{"source":{"sourceId":%d,"name":"기존 문체"}}},{"blockId":3}]},
                  {"pageNumber":2,"blocks":[{"blockId":9}]}
                ]}
                """.formatted(GRID_STRUCTURE, materialId, styleId);
        long guidId = this.insertGuide("RESUME", legacyContent);

        this.update(guidId, """
                {"guid_type":"RESUME","title":" 기존 제목 ","pages":[
                  {"page_number":2,"blocks":[{"block_id":9}]},
                  {"page_number":1,"blocks":[{"block_id":3},{"block_id":7,
                    "materials":{"source_ids":[%d]},"writing_style":{"source_id":%d}}]}
                ]}
                """.formatted(materialId, styleId));

        GuidEntity guid = this.reload(guidId);
        JsonNode content = this.jsonMapper.valueToTree(guid.getContent());
        assertThat(guid.getTitle()).isEqualTo("기존 제목");
        assertThat(guid.getUpdatedAt()).isEqualTo(PREVIOUS_UPDATE);
        assertThat(content).isEqualTo(this.jsonMapper.readTree(legacyContent));
    }

    /** 원본 구조만 바뀐 뒤 동일한 요청을 저장하면 기존 JSONB와 수정 시각을 보존한다. */
    @Test
    public void preservesStoredGuideWhenOnlyOriginalStructureChanges() {
        long templateId = this.insertTemplate("COVER_LETTER", COVER_STRUCTURE);
        long guidId = this.insertGuide("COVER_LETTER", COVER_CONTENT);
        String currentStructure = COVER_STRUCTURE.replace("\"headingId\":1", "\"headingId\":2");
        this.jdbcTemplate.update("UPDATE templates SET structure = CAST(? AS jsonb) WHERE template_id = ?",
                currentStructure, templateId);

        this.update(guidId, """
                {"guid_type":"COVER_LETTER","title":"기존 제목","pages":[{"page_number":1,"question":"기존 문항",
                 "paragraphs":[{"paragraph_id":3,"guidelines":"기존 지침"},{"paragraph_id":1,"guidelines":""}]}]}
                """);

        this.assertOriginalCoverGuide(guidId);
    }

    /** 원본 템플릿을 삭제한 뒤에도 저장한 문단의 작성 설정을 수정한다. */
    @Test
    public void updatesGuideAfterOriginalTemplateDeletion() {
        long templateId = this.insertTemplate("COVER_LETTER", COVER_STRUCTURE);
        long guidId = this.insertGuide("COVER_LETTER", COVER_CONTENT);
        this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId);

        this.update(guidId, COVER_UPDATE);

        GuidEntity guid = this.reload(guidId);
        JsonNode content = this.jsonMapper.valueToTree(guid.getContent());
        assertThat(guid.getTitle()).isEqualTo("수정한 제목");
        assertThat(guid.getUpdatedAt()).isAfter(PREVIOUS_UPDATE);
        assertThat(content.path("templateStructure")).isEqualTo(this.jsonMapper.readTree(COVER_STRUCTURE));
        assertThat(content.at("/pages/0/paragraphs/0/guidelines").asString()).isEqualTo("수정한 지침");
    }

    /** 원본에만 추가된 문단을 거부하고 저장된 가이드를 보존한다. */
    @Test
    public void rejectsParagraphAddedOnlyToOriginalTemplate() {
        long templateId = this.insertTemplate("COVER_LETTER", COVER_STRUCTURE);
        long guidId = this.insertGuide("COVER_LETTER", COVER_CONTENT);
        this.jdbcTemplate.update("UPDATE templates SET structure = CAST(? AS jsonb) WHERE template_id = ?",
                COVER_STRUCTURE.replace("[3,1]", "[4,1]"), templateId);

        String invalidUpdate = COVER_UPDATE.replace("\"paragraph_id\":3", "\"paragraph_id\":4");
        assertThatThrownBy(() -> this.update(guidId, invalidUpdate))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(exception.getFieldErrors()).containsOnlyKeys("paragraphList");
                });
        this.assertOriginalCoverGuide(guidId);
    }

    /** 요청 소재의 검증 실패 시 기존 제목과 콘텐츠를 보존한다. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void preservesStoredGuideOnValidationFailure() {
        long guidId = this.insertGuide("COVER_LETTER", COVER_CONTENT);
        try {
            String invalidUpdate = COVER_UPDATE.replace("\"question\":", """
                    "materials":{"source_ids":[9223372036854775807]},"question":
                    """);
            assertThatThrownBy(() -> this.update(guidId, invalidUpdate))
                    .isInstanceOfSatisfying(ApiException.class,
                            exception -> assertThat(exception.getCode()).isEqualTo(ErrorCode.SOURCE_NOT_FOUND));
            this.assertOriginalCoverGuide(guidId);
        } finally {
            this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", guidId);
        }
    }

    /** PostgreSQL이 수정 제목을 거부하면 이전 값을 그대로 유지한다. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void preservesStoredGuideOnPersistenceFailure() {
        long guidId = this.insertGuide("COVER_LETTER", COVER_CONTENT);
        try {
            // PostgreSQL text 컬럼은 NUL 문자를 저장할 수 없다.
            String rejectedUpdate = COVER_UPDATE.replace("수정한 제목", "수정한\\u0000제목");
            assertThatThrownBy(() -> this.update(guidId, rejectedUpdate))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("0x00");
            this.assertOriginalCoverGuide(guidId);
        } finally {
            this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", guidId);
        }
    }

    /**
     * 저장된 자기소개서 제목, 일시 및 콘텐츠가 기존과 같은지 확인한다.
     *
     * @param guidId 확인할 가이드 식별자
     */
    private void assertOriginalCoverGuide(long guidId) {
        GuidEntity guid = this.guidRepository.findById(guidId).orElseThrow();
        JsonNode content = this.jsonMapper.valueToTree(guid.getContent());
        assertThat(guid.getTitle()).isEqualTo("기존 제목");
        assertThat(guid.getUpdatedAt()).isEqualTo(PREVIOUS_UPDATE);
        assertThat(content).isEqualTo(this.jsonMapper.readTree(COVER_CONTENT));
    }

    /**
     * JSON으로 받은 수정 요청을 서비스에 전달한다.
     *
     * @param guidId 수정할 가이드 식별자
     * @param payload 수정 요청 JSON
     */
    private void update(long guidId, String payload) {
        this.guidService.update(guidId, this.jsonMapper.readValue(payload, GuidUpdateRequest.class));
    }

    /**
     * 영속성 컨텍스트를 비우고 실제 저장 결과를 조회한다.
     *
     * @param guidId 조회할 가이드 식별자
     * @return PostgreSQL에서 읽은 가이드
     */
    private GuidEntity reload(long guidId) {
        this.entityManager.flush();
        this.entityManager.clear();
        return this.guidRepository.findById(guidId).orElseThrow();
    }

    /**
     * 수정 대상 가이드를 기존 시각과 함께 저장한다.
     *
     * @param type 저장할 가이드 유형
     * @param content 저장 형식의 콘텐츠 JSON
     * @return 저장한 가이드 식별자
     */
    private long insertGuide(String type, String content) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, title, status, content, created_at, updated_at)
                VALUES (?, '기존 제목', 'DRAFT', CAST(? AS jsonb), '2026-01-01T00:00:00Z', '2026-01-02T00:00:00Z')
                RETURNING guid_id
                """, Long.class, type, content);
    }

    /**
     * 구조 변경 또는 삭제에 사용할 원본 템플릿을 저장한다.
     *
     * @param type 원본 템플릿 유형
     * @param structure 템플릿 구조 JSON
     * @return 원본 템플릿 식별자
     */
    private long insertTemplate(String type, String structure) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (document_type, title, structure)
                VALUES (?, '원본 템플릿', CAST(? AS jsonb)) RETURNING template_id
                """, Long.class, type, structure);
    }

    /**
     * 작성 설정에 선택할 소스를 저장한다.
     *
     * @param type 선택할 소스 유형
     * @return 저장한 소스 식별자
     */
    private long insertSource(String type) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO sources (source_type, name, details)
                VALUES (?, '수정 요청 검증 소스', CAST(? AS jsonb)) RETURNING source_id
                """, Long.class, type, "REFERENCE".equals(type) ? "{\"referenceScopes\":[\"WRITING_STYLE\"]}" : "{}");
    }
}

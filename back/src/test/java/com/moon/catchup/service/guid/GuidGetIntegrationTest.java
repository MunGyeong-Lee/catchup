package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;

import com.moon.catchup.domain.guid.CoverLetterGuidContentVo;
import com.moon.catchup.domain.guid.CoverLetterPageVo;
import com.moon.catchup.domain.guid.CoverLetterParagraphVo;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GridGuidPageVo;
import com.moon.catchup.domain.guid.GuidBlockVo;
import com.moon.catchup.domain.guid.GuidEntity.GuidStatus;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidVo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** PostgreSQL에 저장된 가이드 스냅샷의 상세 조회를 검증한다. */
@SpringBootTest
@Transactional
public class GuidGetIntegrationTest {
    @Autowired private GuidService guidService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;

    /** 원본 템플릿 삭제 후에도 그리드 배치와 기존 소스 식별자를 저장 순서대로 복원한다. */
    @Test
    public void restoresLegacyGridAfterTemplateDeletion() {
        String structure = """
                {"pages":[
                  {"orientation":"PORTRAIT","blocks":[
                    {"id":7,"type":"TEXT","title":null,"placement":{"row":1,"column":1,"columnSpan":6,"rowSpan":1}},
                    {"id":3,"type":"TEXT","title":null,"placement":{"row":1,"column":7,"columnSpan":6,"rowSpan":1}}]},
                  {"orientation":"LANDSCAPE","blocks":[
                    {"id":9,"type":"TEXT","title":null,"placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}}]}
                ]}
                """;
        long templateId = this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (document_type, title, structure)
                VALUES ('RESUME', '원본 템플릿', CAST(? AS jsonb))
                RETURNING template_id
                """, Long.class, structure);
        long guidId = this.insertGuide(GuidType.RESUME, templateId, """
                {"templateStructure": %s, "pages":[
                  {"pageNumber":1,"blocks":[
                    {"blockId":7,"materials":{"sources":[{"sourceId":9000000001},{"sourceId":21}],
                                               "directInput":"직접 소재"},
                     "writingStyle":{"source":{"sourceId":9000000002},"directInput":"직접 문체"},
                     "example":"예시"},
                    {"blockId":3}]},
                  {"pageNumber":2,"blocks":[{"blockId":9}]}
                ]}
                """.formatted(structure));
        assertThat(this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId)).isEqualTo(1);

        GuidVo guid = this.guidService.get(guidId);

        assertThat(guid.getGuidId()).isEqualTo(guidId);
        assertThat(guid.getGuidType()).isEqualTo(GuidType.RESUME);
        assertThat(guid.getTemplateId()).isEqualTo(templateId);
        assertThat(guid.getTitle()).isEqualTo("저장된 가이드");
        assertThat(guid.getStatus()).isEqualTo(GuidStatus.DRAFT);
        assertThat(guid.getCreatedAt()).isNotNull();
        assertThat(guid.getUpdatedAt()).isNotNull();
        GridGuidContentVo content = (GridGuidContentVo) guid.getContent();
        JsonNode restoredStructure = this.jsonMapper.valueToTree(content.getTemplateStructure().toStoredFields());
        assertThat(restoredStructure).isEqualTo(this.jsonMapper.readTree(structure));
        assertThat(content.getPages()).extracting(GridGuidPageVo::getPageNumber).containsExactly(1, 2);
        assertThat(content.getPages().getFirst().getBlocks())
                .extracting(GuidBlockVo::getBlockId).containsExactly(7, 3);
        GuidBlockVo block = content.getPages().getFirst().getBlocks().getFirst();
        assertThat(block.getMaterials().getSourceIdList()).containsExactly(9000000001L, 21L);
        assertThat(block.getMaterials().getDirectInput()).isEqualTo("직접 소재");
        assertThat(block.getWritingStyle().getSourceId()).isEqualTo(9000000002L);
        assertThat(block.getWritingStyle().getDirectInput()).isEqualTo("직접 문체");
        assertThat(block.getExample()).isEqualTo("예시");
    }

    /** 자기소개서의 문항과 문단 순서, 직접 입력값 및 빈 지침을 복원한다. */
    @Test
    public void restoresCoverLetterSnapshot() {
        long guidId = this.insertGuide(GuidType.COVER_LETTER, Long.MAX_VALUE, """
                {"templateStructure":{"pages":[{"headingId":1,"paragraphIds":[3,1]},
                                               {"headingId":2,"paragraphIds":[5]}]},
                 "pages":[
                  {"pageNumber":1,"question":"지원 동기","guidelines":"700자",
                   "materials":{"sourceIds":[91,42],"directInput":"직접 소재"},
                   "paragraphs":[{"paragraphId":3,"guidelines":"성과부터"},{"paragraphId":1,"guidelines":""}]},
                  {"pageNumber":2,"question":"입사 후 포부",
                   "paragraphs":[{"paragraphId":5,"guidelines":""}]}
                 ]}
                """);

        GuidVo guid = this.guidService.get(guidId);

        assertThat(guid.getGuidType()).isEqualTo(GuidType.COVER_LETTER);
        CoverLetterGuidContentVo content = (CoverLetterGuidContentVo) guid.getContent();
        assertThat(content.getTemplateStructure().getPages().getFirst().getParagraphIds()).containsExactly(3, 1);
        assertThat(content.getPages()).extracting(CoverLetterPageVo::getPageNumber).containsExactly(1, 2);
        CoverLetterPageVo page = content.getPages().getFirst();
        assertThat(page.getQuestion()).isEqualTo("지원 동기");
        assertThat(page.getGuidelines()).isEqualTo("700자");
        assertThat(page.getMaterials().getSourceIdList()).containsExactly(91L, 42L);
        assertThat(page.getMaterials().getDirectInput()).isEqualTo("직접 소재");
        assertThat(page.getParagraphs()).extracting(CoverLetterParagraphVo::getParagraphId).containsExactly(3, 1);
        assertThat(page.getParagraphs()).extracting(CoverLetterParagraphVo::getGuidelines)
                .containsExactly("성과부터", "");
    }

    /**
     * 조회할 가이드 스냅샷을 PostgreSQL에 저장한다.
     *
     * @param guidType 가이드 유형
     * @param templateId 원본 템플릿 식별자
     * @param content 저장 형식의 콘텐츠 JSON
     * @return 저장한 가이드 식별자
     */
    private long insertGuide(GuidType guidType, long templateId, String content) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, template_id, title, status, content)
                VALUES (?, ?, '저장된 가이드', 'DRAFT', CAST(? AS jsonb))
                RETURNING guid_id
                """, Long.class, guidType.name(), templateId, content);
    }
}

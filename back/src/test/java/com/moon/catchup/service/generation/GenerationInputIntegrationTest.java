package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.generation.GenerationContextVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.generation.RegenerationMode;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.service.guid.DocumentCopyService;
import com.moon.catchup.service.guid.GuidService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** PostgreSQL 가이드에서 생성 입력과 현재 편집 문맥을 복사하는 흐름을 검증한다. */
@SpringBootTest
@Transactional
public class GenerationInputIntegrationTest {
    @Autowired private GenerationInputService generationInputService;
    @Autowired private GuidService guidService;
    @Autowired private DocumentCopyService documentCopyService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private EntityManager entityManager;

    /** 문단별 상속 결과만 전달하며 직접 작성 위치와 원본 레퍼런스 사실은 제외한다. */
    @Test
    public void resolvesDocumentPreferencesWithoutAddingFacts() {
        long referenceId = this.insertSource("REFERENCE", """
                {"content":"타인의 경력","referenceScopes":["AUTO"]}
                """);
        long guidId = this.insertGuide("COVER_LETTER", """
                {"templateStructure":{"pages":[{"headingId":5,"paragraphIds":[1,2]}]},
                 "writingSettings":{"defaults":{"global":{"tone":"기본","rules":"요약","references":[%d]},
                   "p5_1":{"tone":"블록"},"p5_2":{"ai":false}},
                   "overrides":{"global":{"tone":"문서"}},
                   "copies":{"%d":{"name":"이전","analysis":{"style":"간결하게"}}}},
                 "pages":[{"pageNumber":1,"question":"지원 동기",
                   "paragraphs":[{"paragraphId":1,"guidelines":""},{"paragraphId":2,"guidelines":""}]}]}
                """.formatted(referenceId, referenceId));
        GenerationInputVo input = this.generationInputService.createForAll(guidId);
        assertThat(input.getTargetList()).singleElement().satisfies(target -> {
            assertThat(target.getPreferences()).containsEntry("tone", "문서").containsEntry("rules", "요약")
                    .containsEntry("styleHints", List.of(Map.of("style", "간결하게")));
            assertThat(target.getMaterialList()).isEmpty();
            assertThat(GenerationEvidence.writingContext(target).toString()).doesNotContain("타인의 경력");
        });
        assertThatExceptionOfType(ApiException.class).isThrownBy(() ->
                this.generationInputService.createForSelected(guidId, List.of(GenerationTargetVo.ofParagraph(1, 2))));
    }

    /** 선택한 그리드 블록의 입력과 다른 페이지의 편집 본문을 같은 저장 시각 기준으로 복사한다. */
    @Test
    public void copiesGridMaterialsAndOtherPagesWithEditedBody() {
        long companyId = this.insertSource("TARGET_COMPANY", """
                {"companyName":"지원회사","jobTitle":"백엔드"}
                """);
        long styleId = this.insertSource("REFERENCE", """
                {"content":"간결하게","referenceScopes":["WRITING_STYLE"]}
                """);
        this.jdbcTemplate.update("""
                UPDATE sources SET analysis_result = '{"style":"기본 문체"}', analysis_edit = '{"style":"편집 문체"}'
                WHERE source_id = ?
                """, styleId);
        long guidId = this.insertGrid(companyId, styleId);
        this.guidService.updateBody(guidId, GuidBodyVo.of(2, 8, " 최신 편집 "));
        this.entityManager.flush();
        this.entityManager.clear();
        Instant updatedAt = this.guidService.get(guidId).getUpdatedAt();

        GenerationInputVo all = this.generationInputService.createForAll(guidId);
        assertThat(all.getContextList()).isEmpty();
        assertThat(all.getTargetList()).extracting(target -> target.getCurrent().getPosition())
                .containsExactly(GenerationTargetVo.ofBlock(1, 8), GenerationTargetVo.ofBlock(1, 2),
                        GenerationTargetVo.ofBlock(2, 8));

        GenerationInputVo input = this.generationInputService.createForSelected(guidId,
                List.of(GenerationTargetVo.ofBlock(1, 8)));

        assertThat(input.getDocumentId()).isEqualTo(guidId);
        assertThat(input.getRequestedDocumentUpdatedAt()).isEqualTo(updatedAt);
        GenerationTargetInputVo target = input.getTargetList().getFirst();
        assertThat(target.getCurrent().getPosition()).isEqualTo(GenerationTargetVo.ofBlock(1, 8));
        assertThat(target.getCurrent().getContent()).isEmpty();
        assertThat(target.getMaterialList()).isEmpty();
        assertThat(target.getReferenceList()).singleElement().satisfies(source -> {
            assertThat(source.getSourceType()).isEqualTo(SourceType.TARGET_COMPANY);
            assertThat(source.getDetails()).containsEntry("jobTitle", "백엔드");
        });
        assertThat(target.getDirectMaterial()).isEqualTo("직접 소재");
        assertThat(target.getWritingStyle().getDetails()).containsEntry("content", "간결하게");
        assertThat(target.getWritingStyle().getDetails()).containsEntry("analysis", Map.of("style", "편집 문체"));
        assertThat(target.getDirectWritingStyle()).isEqualTo("직접 문체");
        assertThat(target.getExample()).isEqualTo("예시");
        assertThat(input.getContextList()).extracting(GenerationContextVo::getPosition)
                .containsExactly(GenerationTargetVo.ofBlock(1, 2), GenerationTargetVo.ofBlock(2, 8));
        assertThat(input.getContextList()).extracting(GenerationContextVo::getTitle).containsExactly("미저장", "두 번째 페이지");
        assertThat(input.getContextList()).extracting(GenerationContextVo::getOrderInPage).containsExactly(3, 1);
        assertThat(input.getContextList()).extracting(GenerationContextVo::getContent).containsExactly(null, " 최신 편집 ");

        this.jdbcTemplate.update("""
                UPDATE sources SET details = '{"companyName":"변경된 회사"}'::jsonb WHERE source_id = ?
                """, companyId);
        this.guidService.updateBody(guidId, GuidBodyVo.of(2, 8, "후속 편집"));
        this.entityManager.flush();
        this.entityManager.clear();
        assertThat(target.getReferenceList().getFirst().getDetails()).containsEntry("jobTitle", "백엔드");
        assertThat(input.getContextList().getLast().getContent()).isEqualTo(" 최신 편집 ");
        assertThatExceptionOfType(UnsupportedOperationException.class)
                .isThrownBy(() -> target.getReferenceList().getFirst().getDetails().clear());
        assertThatExceptionOfType(UnsupportedOperationException.class).isThrownBy(input.getTargetList()::clear);
    }

    /** 전체·선택 생성 결과의 순서와 페이지별 같은 문단 ID 및 빈 지침을 검증한다. */
    @Test
    public void preservesCoverLetterOrderAndBlankSettings() {
        long guidId = this.insertGuide("COVER_LETTER", """
                {"templateStructure":{"pages":[{"headingId":1,"paragraphIds":[9,2]},
                                               {"headingId":2,"paragraphIds":[9]}]},
                 "pages":[
                   {"pageNumber":1,"question":"지원 동기","materials":{"sourceIds":[]},"guidelines":"문항 지침",
                    "paragraphs":[{"paragraphId":9,"guidelines":""},{"paragraphId":2,"guidelines":"성과부터"}]},
                   {"pageNumber":2,"question":"포부",
                    "paragraphs":[{"paragraphId":9,"guidelines":"구체적으로"}]}]}
                """);
        GenerationTargetVo first = GenerationTargetVo.ofParagraph(1, 9);
        GenerationTargetVo second = GenerationTargetVo.ofParagraph(1, 2);
        GenerationTargetVo last = GenerationTargetVo.ofParagraph(2, 9);

        GenerationInputVo all = this.generationInputService.createForAll(guidId);
        assertThat(all.getContextList()).isEmpty();
        assertThat(all.getTargetList()).extracting(target -> target.getCurrent().getPosition())
                .containsExactly(first, second, last);
        assertThat(all.getTargetList()).extracting(target -> target.getCurrent().getContent())
                .containsExactly(null, null, null);
        assertThat(all.getTargetList().getFirst().getMaterialList()).isEmpty();
        assertThat(all.getTargetList().getFirst().getParagraphGuidelines()).isEmpty();
        assertThat(all.getTargetList().getFirst().getPageGuidelines()).isEqualTo("문항 지침");

        GenerationInputVo selected = this.generationInputService.createForSelected(guidId, List.of(last, first));
        assertThat(selected.getTargetList()).extracting(target -> target.getCurrent().getPosition())
                .containsExactly(first, last);
        assertThat(selected.getContextList()).singleElement().satisfies(context -> {
            assertThat(context.getPosition()).isEqualTo(second);
            assertThat(context.getTitle()).isEqualTo("지원 동기");
            assertThat(context.getOrderInPage()).isEqualTo(2);
        });
    }

    /** 저장된 문서의 소재가 가이드로 바뀌면 기존 생성 경로에 지침을 노출하지 않는다. */
    @Test
    public void rejectsGuideAsLegacyMaterial() {
        long sourceId = this.insertSource("GUIDE", "{\"content\":\"사용자 지침\"}");
        long guidId = this.insertGrid(sourceId, sourceId);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> this.generationInputService.createForAll(guidId))
                .satisfies(error -> assertThat(error.getFieldErrors()).containsKey("materials"));
    }

    /** 연결된 레퍼런스의 문체 범위가 제거되면 생성 시점에 다시 거절한다. */
    @Test
    public void rejectsLayoutOnlyReferenceForWritingStyle() {
        long sourceId = this.insertSource("REFERENCE", """
                {"content":"참고","referenceScopes":["LAYOUT"]}
                """);
        long guidId = this.insertGrid(sourceId, sourceId);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> this.generationInputService.createForAll(guidId))
                .satisfies(error -> assertThat(error.getFieldErrors()).containsKey("writing_style"));
    }

    /** 잘못된 위치는 거부하고, 관련 없는 블록의 삭제된 소재는 참고 문맥에 영향을 주지 않는다. */
    @Test
    public void validatesWritableTargetsAndSelectedReferences() {
        long sourceId = this.insertSource("OTHER_TEXT", "{\"content\":\"참고\"}");
        long guidId = this.insertGrid(sourceId, sourceId);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> this.generationInputService.createForSelected(guidId,
                        List.of(GenerationTargetVo.ofBlock(1, 9))))
                .satisfies(error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> this.generationInputService.createForSelected(guidId,
                        List.of(GenerationTargetVo.ofBlock(1, 7))))
                .satisfies(error -> assertThat(error.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> this.generationInputService.createForAll(guidId))
                .satisfies(error -> assertThat(error.getFieldErrors()).containsKey("writing_style"));

        this.jdbcTemplate.update("DELETE FROM sources WHERE source_id = ?", sourceId);
        this.entityManager.clear();
        assertThat(this.generationInputService.createForSelected(guidId, List.of(GenerationTargetVo.ofBlock(2, 8)))
                .getContextList()).hasSize(2);
        assertThatExceptionOfType(ApiException.class)
                .isThrownBy(() -> this.generationInputService.createForAll(guidId))
                .satisfies(error -> assertThat(error.getCode()).isEqualTo(ErrorCode.SOURCE_NOT_FOUND));
    }

    /**
     * 반복된 블록 ID와 이미지 자리가 포함된 두 페이지 그리드 가이드를 저장한다.
     * @param materialId 첫 블록의 소재 식별자
     * @param styleId 첫 블록의 문체 식별자
     * @return 저장된 가이드 식별자
     */
    private long insertGrid(long materialId, long styleId) {
        return this.insertGuide("RESUME", """
                {"templateStructure":{"pages":[
                  {"orientation":"PORTRAIT","blocks":[
                    {"id":8,"type":"TEXT","title":"첫 블록","placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}},
                    {"id":7,"type":"IMAGE_PLACEHOLDER","placement":{"row":2,"column":1,"columnSpan":12,"rowSpan":1}},
                    {"id":2,"type":"TEXT","title":"미저장","placement":{"row":3,"column":1,"columnSpan":12,"rowSpan":1}},
                    {"id":9,"type":"TABLE","placement":{"row":4,"column":1,"columnSpan":12,"rowSpan":1}}]},
                  {"orientation":"PORTRAIT","blocks":[
                    {"id":8,"type":"TEXT","title":"두 번째 페이지",
                     "placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}}]}]},
                 "pages":[
                   {"pageNumber":1,"blocks":[{"blockId":8,"materials":{"sourceIds":[%d],"directInput":"직접 소재"},
                    "writingStyle":{"sourceId":%d,"directInput":"직접 문체"},"example":"예시"},
                    {"blockId":7},{"blockId":2},{"blockId":9}]},
                   {"pageNumber":2,"blocks":[{"blockId":8}]}],
                 "bodies":[{"pageNumber":2,"targetId":8,"text":"기존 본문"},{"pageNumber":1,"targetId":8,"text":""}]}
                """.formatted(materialId, styleId));
    }

    /**
     * 저장 형식의 가이드 픽스처를 삽입한다.
     * @param type 가이드 유형
     * @param content 가이드 콘텐츠 JSON
     * @return 저장된 가이드 식별자
     */
    private long insertGuide(String type, String content) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, title, status, content)
                VALUES (?, '가이드', 'DRAFT', CAST(? AS jsonb)) RETURNING guid_id
                """, Long.class, type, content);
    }

    /**
     * 생성에서 참조할 소스 픽스처를 삽입한다.
     * @param type 소스 유형
     * @param details 저장할 상세 JSON
     * @return 저장된 소스 식별자
     */
    private long insertSource(String type, String details) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO sources (source_type, name, details)
                VALUES (?, '소스', CAST(? AS jsonb)) RETURNING source_id
                """, Long.class, type, details);
    }

    /** 사본은 사실 변경을 개별 승인할 때까지 계획과 해당 문단만 막고 다른 문단은 허용한다. */
    @Test
    public void requiresReviewedSourceVersionBeforeRegeneratingCopy() {
        long first = this.insertSource("EXPERIENCE", "{\"title\":\"첫 경험\"}");
        long second = this.insertSource("EXPERIENCE", "{\"title\":\"다른 경험\"}");
        long original = this.insertGuide("COVER_LETTER", """
                {"templateStructure":{"pages":[{"headingId":5,"paragraphIds":[1,2]}]},
                 "writingPlan":{"flow":"흐름","sections":{
                    "1:p1":{"sourceIds":[%d],"direction":"첫 경험"},
                    "1:p2":{"sourceIds":[%d],"direction":"다른 경험"}}},
                 "pages":[{"pageNumber":1,"question":"직무 경험","materials":{"sourceIds":[%d,%d]},
                   "paragraphs":[{"paragraphId":1,"guidelines":""},{"paragraphId":2,"guidelines":""}]}],
                 "bodies":[{"pageNumber":1,"targetId":1,"text":"이전 본문"}]}
                """.formatted(first, second, first, second));
        long copy = this.documentCopyService.create(original, this.guidService.get(original).getUpdatedAt());
        this.entityManager.flush();
        this.jdbcTemplate.update("""
                UPDATE sources SET details='{"title":"새 경험"}', updated_at=clock_timestamp() WHERE source_id=?
                """, first);
        this.entityManager.clear();
        GuidVo pending = this.guidService.get(copy);
        assertThat(pending.getChangedFacts()).containsOnlyKeys(first);
        List<GenerationTargetVo> targetList = List.of(GenerationTargetVo.ofParagraph(1, 1));
        assertThatExceptionOfType(ApiException.class).isThrownBy(() ->
                this.generationInputService.createForRegeneration(copy, RegenerationMode.BODY, "", targetList))
                .extracting(ApiException::getCode).isEqualTo(ErrorCode.COPY_SOURCE_CHANGED);
        assertThatExceptionOfType(ApiException.class).isThrownBy(() -> this.generationInputService.planningTargets(pending))
                .extracting(ApiException::getCode).isEqualTo(ErrorCode.COPY_SOURCE_CHANGED);
        GenerationInputVo unrelated = this.generationInputService.createForSelected(copy,
                List.of(GenerationTargetVo.ofParagraph(1, 2)));
        assertThat(unrelated.getTargetList().getFirst().getMaterialList().getFirst().getSourceId()).isEqualTo(second);
        long another = this.documentCopyService.create(copy, pending.getUpdatedAt());
        assertThat(this.guidService.get(another).getChangedFacts()).containsOnlyKeys(first);
        this.jdbcTemplate.update("UPDATE sources SET updated_at=clock_timestamp() WHERE source_id=?", second);
        this.entityManager.clear();
        this.documentCopyService.approveFact(copy, first, pending.getUpdatedAt(), pending.getChangedFacts().get(first));
        this.entityManager.clear();
        assertThat(this.guidService.get(copy).getChangedFacts()).containsOnlyKeys(second);
        GenerationInputVo accepted = this.generationInputService.createForRegeneration(copy, RegenerationMode.BODY, "", targetList);
        assertThat(accepted.getTargetList().getFirst().getMaterialList().getFirst().getDetails()).containsEntry("title", "새 경험");
        assertThat(accepted.getTargetList().getFirst().getCurrent().getContent()).isNull();
        assertThat(this.guidService.get(another).getChangedFacts()).containsOnlyKeys(first, second);
        assertThat(this.guidService.get(original).getChangedFacts()).isEmpty();
    }

    /** 문항 공통 소재를 문단별로 제한하고 저장한 방향을 전체·선택·재생성에 전달한다. */
    @Test
    public void usesPlanForAllSelectedAndRegeneratedParagraphs() {
        long first = this.insertSource("EXPERIENCE", "{\"title\":\"첫 경험\"}");
        long second = this.insertSource("EXPERIENCE", "{\"title\":\"다른 경험\"}");
        long guidId = this.insertGuide("COVER_LETTER", """
                {"templateStructure":{"pages":[{"headingId":5,"paragraphIds":[1,2]}]},
                 "writingPlan":{"flow":"역량에서 성과로","sections":{
                    "1:p1":{"sourceIds":[%d],"direction":"담당 역할","tone":"명확","length":"두 줄","missing":""},
                    "1:p2":{"sourceIds":[%d],"direction":"성과","tone":"간결","length":"한 줄","missing":""}}},
                 "pages":[{"pageNumber":1,"question":"직무 경험","materials":{"sourceIds":[%d,%d]},
                   "paragraphs":[{"paragraphId":1,"guidelines":""},{"paragraphId":2,"guidelines":""}]}],
                 "bodies":[{"pageNumber":1,"targetId":1,"text":"기존 본문"}]}
                """.formatted(first, second, first, second));
        List<GenerationTargetVo> selectedList = List.of(GenerationTargetVo.ofParagraph(1, 1));
        GenerationInputVo all = this.generationInputService.createForAll(guidId);
        assertThat(all.getTargetList().getLast().getMaterialList()).singleElement()
                .satisfies(source -> assertThat(source.getSourceId()).isEqualTo(second));
        for (GenerationInputVo input : List.of(all, this.generationInputService.createForSelected(guidId, selectedList),
                this.generationInputService.createForRegeneration(guidId, RegenerationMode.BODY, "수정", selectedList))) {
            GenerationTargetInputVo target = input.getTargetList().getFirst();
            assertThat(target.getMaterialList()).singleElement()
                    .satisfies(source -> assertThat(source.getSourceId()).isEqualTo(first));
            assertThat(GenerationEvidence.writingContext(target).toString()).contains("역량에서 성과로", "담당 역할", "두 줄");
        }
    }
}

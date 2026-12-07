package com.moon.catchup.service.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementUpdateVo;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.GridTemplateBlockUpdateVo;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.GridTemplatePageUpdateVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.GridTemplateStructureUpdateVo;
import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.ParagraphTemplatePageUpdateVo;
import com.moon.catchup.domain.template.ParagraphTemplatePageVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureUpdateVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateBlockType;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import com.moon.catchup.domain.template.TemplateStructureUpdateVo;
import com.moon.catchup.domain.template.TemplateUpdateVo;
import com.moon.catchup.domain.template.TemplateVo;
import com.moon.catchup.repository.template.TemplateRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 저장한 템플릿의 교체, 검증 실패와 트랜잭션 롤백을 PostgreSQL로 검증한다. */
@SpringBootTest
public class TemplateUpdateTest {
    @Autowired private TemplateService templateService;
    @Autowired private TemplateRepository templateRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private EntityManager entityManager;

    private final List<Long> templateIdList = new ArrayList<>();

    /** 테스트가 등록한 템플릿만 삭제한다. */
    @AfterEach
    public void deleteFixtures() {
        this.templateRepository.deleteAllById(this.templateIdList);
    }

    /** 그리드형의 제목과 전체 페이지를 저장하고 기존 메타데이터는 보존한다. */
    @Test
    public void replacesGridTemplate() {
        long templateId = this.createGrid();
        TemplateVo before = this.templateService.getTemplate(templateId);
        GridTemplateBlockUpdateVo photo = GridTemplateBlockUpdateVo.of(32, TemplateBlockType.IMAGE_PLACEHOLDER, null,
                GridTemplateBlockPlacementUpdateVo.of(5, 3, 6, 1));
        GridTemplateStructureUpdateVo replacement = GridTemplateStructureUpdateVo.of(List.of(
                GridTemplatePageUpdateVo.of(TemplatePageOrientation.LANDSCAPE, List.of(gridBlockUpdate(31, 2, 3), photo))));
        TemplateUpdateVo update = TemplateUpdateVo.of(TemplateDocumentType.RESUME, "  새 이력서 제목  ", replacement);

        assertThat(this.templateService.updateTemplate(templateId, update)).isEqualTo(templateId);

        TemplateVo stored = this.templateService.getTemplate(templateId);
        assertMetadata(stored, before);
        assertThat(stored.getTitle()).isEqualTo("새 이력서 제목");
        assertThat(stored.getStructure()).isInstanceOfSatisfying(GridTemplateStructureVo.class, structure ->
                assertThat(structure.getPages()).singleElement().satisfies(page -> {
                    assertThat(page.getOrientation()).isEqualTo(TemplatePageOrientation.LANDSCAPE);
                    List<GridTemplateBlockVo> blockList = page.getBlocks();
                    assertThat(blockList).extracting(GridTemplateBlockVo::getId).containsExactly(31, 32);
                    assertThat(blockList).extracting(GridTemplateBlockVo::getType)
                            .containsExactly(TemplateBlockType.TEXT, TemplateBlockType.IMAGE_PLACEHOLDER);
                    assertThat(blockList).extracting(GridTemplateBlockVo::getTitle).containsExactly("블록 31", null);
                    GridTemplateBlockPlacementVo placement = blockList.getLast().getPlacement();
                    assertThat(placement.getRow()).isEqualTo(5);
                    assertThat(placement.getColumn()).isEqualTo(3);
                    assertThat(placement.getColumnSpan()).isEqualTo(6);
                    assertThat(placement.getRowSpan()).isEqualTo(1);
                    assertThat(blockList.getFirst().getPlacement().getRowSpan()).isEqualTo(3);
                }));
    }

    /** 문단형의 문항과 문단 순서를 새 구조 전체로 교체한다. */
    @Test
    public void replacesParagraphTemplate() {
        long templateId = this.createParagraph();
        TemplateVo before = this.templateService.getTemplate(templateId);
        ParagraphTemplateStructureUpdateVo replacement = ParagraphTemplateStructureUpdateVo.of(List.of(
                ParagraphTemplatePageUpdateVo.of(9, List.of(1, 2, 3)),
                ParagraphTemplatePageUpdateVo.of(4, List.of(1))));
        TemplateUpdateVo update = TemplateUpdateVo.of(TemplateDocumentType.COVER_LETTER, "새 자기소개서", replacement);

        assertThat(this.templateService.updateTemplate(templateId, update)).isEqualTo(templateId);

        TemplateVo stored = this.templateService.getTemplate(templateId);
        assertMetadata(stored, before);
        assertThat(stored.getTitle()).isEqualTo("새 자기소개서");
        assertThat(stored.toStoredStructure()).isEqualTo(Map.of("pages", List.of(
                Map.of("headingId", 9, "paragraphIds", List.of(1, 2, 3)),
                Map.of("headingId", 4, "paragraphIds", List.of(1)))));
    }

    /** 같은 템플릿을 연속 수정하면 마지막으로 보낸 전체 내용을 저장한다. */
    @Test
    public void storesLastUpdateWithoutVersionCheck() {
        long templateId = this.createParagraph();
        TemplateVo before = this.templateService.getTemplate(templateId);
        TemplateUpdateVo firstUpdate = TemplateUpdateVo.of(TemplateDocumentType.COVER_LETTER,
                "첫 번째 수정", paragraphStructureUpdate(8, List.of(1, 2, 3)));
        TemplateUpdateVo lastUpdate = TemplateUpdateVo.of(TemplateDocumentType.COVER_LETTER,
                "마지막 수정", paragraphStructureUpdate(4, List.of(1)));

        this.templateService.updateTemplate(templateId, firstUpdate);
        this.templateService.updateTemplate(templateId, lastUpdate);

        TemplateVo stored = this.templateService.getTemplate(templateId);
        assertMetadata(stored, before);
        assertThat(stored.getTitle()).isEqualTo("마지막 수정");
        assertThat(stored.toStoredStructure()).isEqualTo(Map.of("pages",
                List.of(Map.of("headingId", 4, "paragraphIds", List.of(1)))));
    }

    /** 식별자가 없으면 필드 오류 없이 템플릿 없음 오류를 반환한다. */
    @Test
    public void rejectsMissingTemplate() {
        TemplateUpdateVo update = TemplateUpdateVo.of(TemplateDocumentType.RESUME, "새 제목", gridStructureUpdate());

        assertThatThrownBy(() -> this.templateService.updateTemplate(Long.MAX_VALUE, update))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo(ErrorCode.TEMPLATE_NOT_FOUND);
                    assertThat(exception.getFieldErrors()).isEmpty();
                });
    }

    /** 배치가 같아도 저장된 문서 유형과 다르면 교체하지 않는다. */
    @Test
    public void rejectsDifferentDocumentType() {
        TemplateUpdateVo update = TemplateUpdateVo.of(TemplateDocumentType.PORTFOLIO, "새 제목", gridStructureUpdate());

        this.assertRejectedUpdate(this.createGrid(), update, "documentType");
    }

    /** 저장된 문서 유형에 맞지 않는 구조를 교체하지 않는다. */
    @Test
    public void rejectsIncompatibleStructure() {
        TemplateUpdateVo update = TemplateUpdateVo.of(TemplateDocumentType.RESUME, "새 제목", paragraphStructureUpdate(4, List.of(1)));

        this.assertRejectedUpdate(this.createGrid(), update, "structure");
    }

    /** 알려지지 않은 공통 수정 구조 구현체를 거절한다. */
    @Test
    public void rejectsUnsupportedStructure() {
        TemplateStructureUpdateVo unsupportedStructure = new TemplateStructureUpdateVo() {};
        TemplateUpdateVo update = TemplateUpdateVo.of(TemplateDocumentType.RESUME, "새 제목", unsupportedStructure);

        this.assertRejectedUpdate(this.createGrid(), update, "structure");
    }

    /** 등록과 같은 제목 규칙으로 공백만 있는 제목을 거절한다. */
    @Test
    public void rejectsBlankTitle() {
        TemplateUpdateVo update = TemplateUpdateVo.of(TemplateDocumentType.RESUME, "   ", gridStructureUpdate());

        this.assertRejectedUpdate(this.createGrid(), update, "title");
    }

    /** 등록과 같은 배치 규칙으로 같은 페이지의 블록 겹침을 거절한다. */
    @Test
    public void rejectsOverlappingGridBlocks() {
        GridTemplateStructureUpdateVo structure = GridTemplateStructureUpdateVo.of(List.of(
                GridTemplatePageUpdateVo.of(TemplatePageOrientation.LANDSCAPE,
                        List.of(gridBlockUpdate(8, 1, 2), gridBlockUpdate(9, 2, 2)))));
        TemplateUpdateVo update = TemplateUpdateVo.of(TemplateDocumentType.RESUME, "새 제목", structure);

        this.assertRejectedUpdate(this.createGrid(), update, "blocks");
    }

    /** 등록과 같은 문단 순서 규칙으로 중간 번호가 빠진 목록을 거절한다. */
    @Test
    public void rejectsInvalidParagraphOrder() {
        ParagraphTemplateStructureUpdateVo structure = paragraphStructureUpdate(3, List.of(1, 3));
        TemplateUpdateVo update = TemplateUpdateVo.of(TemplateDocumentType.COVER_LETTER, "새 제목", structure);

        this.assertRejectedUpdate(this.createParagraph(), update, "paragraphIds");
    }

    /** 같은 트랜잭션에서 DB에 반영된 제목과 편집 구조를 함께 되돌린다. */
    @Test
    public void rollsBackTitleAndStructureTogether() {
        long templateId = this.createParagraph();
        TemplateVo before = this.templateService.getTemplate(templateId);
        ParagraphTemplateStructureUpdateVo replacement = paragraphStructureUpdate(7, List.of(1, 2));
        TemplateUpdateVo update = TemplateUpdateVo.of(TemplateDocumentType.COVER_LETTER, "롤백할 제목", replacement);

        new TransactionTemplate(this.transactionManager).executeWithoutResult(transaction -> {
            this.templateService.updateTemplate(templateId, update);
            this.entityManager.flush();
            this.entityManager.clear();
            TemplateVo stored = this.templateService.getTemplate(templateId);
            assertThat(stored.getTitle()).isEqualTo("롤백할 제목");
            assertThat(stored.toStoredStructure()).isEqualTo(Map.of("pages",
                    List.of(Map.of("headingId", 7, "paragraphIds", List.of(1, 2)))));
            transaction.setRollbackOnly();
        });

        this.assertStoredTemplate(before);
    }

    /**
     * 검증 오류의 항목을 확인하고 저장값을 새 트랜잭션에서 다시 조회한다.
     *
     * @param templateId 기존 템플릿 식별자
     * @param update 거절될 교체 입력
     * @param errorField 검증 오류의 필드명
     */
    private void assertRejectedUpdate(long templateId, TemplateUpdateVo update, String errorField) {
        TemplateVo before = this.templateService.getTemplate(templateId);
        assertThatThrownBy(() -> this.templateService.updateTemplate(templateId, update))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(exception.getFieldErrors()).containsOnlyKeys(errorField);
                });
        this.assertStoredTemplate(before);
    }

    /**
     * 이전에 읽은 템플릿의 제목과 구조가 DB에서 그대로 조회되는지 확인한다.
     *
     * @param before 수정 전 조회 결과
     */
    private void assertStoredTemplate(TemplateVo before) {
        TemplateVo stored = this.templateService.getTemplate(before.getTemplateId());
        assertMetadata(stored, before);
        assertThat(stored.getTitle()).isEqualTo(before.getTitle());
        assertThat(stored.toStoredStructure()).isEqualTo(before.toStoredStructure());
    }

    /**
     * 기존 메타데이터를 보존했는지 확인한다.
     *
     * @param stored 수정 시도 후 조회 결과
     * @param before 수정 전 조회 결과
     */
    private static void assertMetadata(TemplateVo stored, TemplateVo before) {
        assertThat(stored.getTemplateId()).isEqualTo(before.getTemplateId());
        assertThat(stored.getDocumentType()).isEqualTo(before.getDocumentType());
        assertThat(stored.getCreatedAt()).isNotNull().isEqualTo(before.getCreatedAt());
    }

    /**
     * 교체 전 그리드형 템플릿을 등록한다.
     *
     * @return 등록한 템플릿 식별자
     */
    private long createGrid() {
        long templateId = this.templateService.createGrid(TemplateDocumentType.RESUME, "기존 이력서", gridStructure());
        this.templateIdList.add(templateId);
        return templateId;
    }

    /**
     * 교체 전 문단형 템플릿을 등록한다.
     *
     * @return 등록한 템플릿 식별자
     */
    private long createParagraph() {
        long templateId = this.templateService.createParagraph(
                TemplateDocumentType.COVER_LETTER, "기존 자기소개서", paragraphStructure());
        this.templateIdList.add(templateId);
        return templateId;
    }

    /**
     * 기존 그리드 구조로 사용할 두 페이지를 만든다.
     *
     * @return 기존 그리드형 편집 구조
     */
    private static GridTemplateStructureVo gridStructure() {
        return GridTemplateStructureVo.of(List.of(
                GridTemplatePageVo.of(TemplatePageOrientation.PORTRAIT, List.of(gridBlock(1, 1, 1))),
                GridTemplatePageVo.of(TemplatePageOrientation.LANDSCAPE, List.of(gridBlock(2, 2, 2)))));
    }

    /**
     * 첫 번째 열에서 가로 두 칸을 차지하는 블록을 만든다.
     *
     * @param id 블록 식별자
     * @param row 시작 행
     * @param rowSpan 블록 높이
     * @return 검증에 사용할 블록
     */
    private static GridTemplateBlockVo gridBlock(int id, int row, int rowSpan) {
        return GridTemplateBlockVo.of(id, TemplateBlockType.TEXT, "블록 " + id,
                GridTemplateBlockPlacementVo.of(row, 1, 2, rowSpan));
    }

    /**
     * 그리드형의 교체용 페이지를 만든다.
     *
     * @return 교체할 그리드형 구조
     */
    private static GridTemplateStructureUpdateVo gridStructureUpdate() {
        return GridTemplateStructureUpdateVo.of(List.of(
                GridTemplatePageUpdateVo.of(TemplatePageOrientation.PORTRAIT, List.of(gridBlockUpdate(3, 1, 1)))));
    }

    /**
     * 첫 번째 열에서 가로 두 칸을 차지하는 교체용 블록을 만든다.
     *
     * @param id 블록 식별자
     * @param row 시작 행
     * @param rowSpan 블록 높이
     * @return 교체할 그리드형 블록
     */
    private static GridTemplateBlockUpdateVo gridBlockUpdate(int id, int row, int rowSpan) {
        return GridTemplateBlockUpdateVo.of(id, TemplateBlockType.TEXT, "블록 " + id,
                GridTemplateBlockPlacementUpdateVo.of(row, 1, 2, rowSpan));
    }

    /**
     * 문단형의 교체용 문항 페이지를 만든다.
     *
     * @param headingId 소제목 식별자
     * @param paragraphIdList 입력 순서의 문단 식별자 목록
     * @return 교체할 문단형 구조
     */
    private static ParagraphTemplateStructureUpdateVo paragraphStructureUpdate(
            int headingId, List<Integer> paragraphIdList) {
        return ParagraphTemplateStructureUpdateVo.of(
                List.of(ParagraphTemplatePageUpdateVo.of(headingId, paragraphIdList)));
    }

    /**
     * 기존 문단 구조로 사용할 한 문항을 만든다.
     *
     * @return 기존 문단형 편집 구조
     */
    private static ParagraphTemplateStructureVo paragraphStructure() {
        return ParagraphTemplateStructureVo.of(List.of(ParagraphTemplatePageVo.of(1, List.of(1))));
    }
}

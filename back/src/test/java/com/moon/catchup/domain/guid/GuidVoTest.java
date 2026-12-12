package com.moon.catchup.domain.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.domain.guid.GuidEntity.GuidStatus;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.ParagraphTemplatePageVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateBlockType;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import com.moon.catchup.repository.guid.GuidRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

/** 가이드 VO의 값 보호, 저장 변환과 PostgreSQL 복원을 검증한다. */
@SpringBootTest
@Transactional
public class GuidVoTest {
    private static final UUID ATTACHMENT_ID = UUID.fromString("04083450-3609-493c-baf0-b3c003d162d2");

    @Autowired private GuidRepository guidRepository;
    @Autowired private EntityManager entityManager;

    /** 그리드형 JSONB에서 블록 설정과 소스 및 첨부 식별자를 복원한다. */
    @Test
    public void restoresGridContentFromJsonb() {
        GridTemplateBlockVo block = GridTemplateBlockVo.of(3, TemplateBlockType.TEXT, null,
                GridTemplateBlockPlacementVo.of(1, 1, 12, 1));
        GridTemplatePageVo templatePage = GridTemplatePageVo.of(TemplatePageOrientation.PORTRAIT, List.of(block));
        GuidSourceSnapshotVo material = GuidSourceSnapshotVo.of(105L, SourceType.EXPERIENCE, "경험",
                Map.of("contribution", "정산 개선"), List.of(ATTACHMENT_ID));
        GuidSourceSnapshotVo style = GuidSourceSnapshotVo.of(305L, SourceType.WRITING_STYLE, "간결한 문체",
                Map.of("content", "결과 먼저"), List.of());
        GuidBlockVo settings = GuidBlockVo.of(3, GuidMaterialsVo.of(List.of(material), "직접 입력"),
                GuidWritingStyleVo.of(style, null), "작성 예시");
        GridGuidContentVo content = GridGuidContentVo.of(GridTemplateStructureVo.of(List.of(templatePage)),
                List.of(GridGuidPageVo.of(1, List.of(settings))));
        GuidVo draft = GuidVo.of(GuidType.RESUME, 42L, "이력서 가이드", content);

        assertThat(draft.getGuidId()).isNull();
        assertThat(draft.getCreatedAt()).isNull();
        GuidEntity saved = this.guidRepository.saveAndFlush(draft.convertToGuidEntity());
        this.entityManager.clear();

        GuidEntity stored = this.guidRepository.findById(saved.getGuidId()).orElseThrow();
        GuidVo restored = GuidVo.from(stored, GridGuidContentVo.from(stored.getContent()));
        assertThat(restored.getGuidId()).isEqualTo(saved.getGuidId());
        assertThat(restored.getTemplateId()).isEqualTo(42L);
        assertThat(restored.getStatus()).isEqualTo(GuidStatus.DRAFT);
        assertThat(restored.getStructureVersion()).isEqualTo(1);
        assertThat(restored.getCreatedAt()).isNotNull();
        assertThat(restored.getUpdatedAt()).isEqualTo(restored.getCreatedAt());
        assertThat(restored.getContent().toStoredFields()).isEqualTo(content.toStoredFields());
        GridGuidContentVo restoredContent = (GridGuidContentVo) restored.getContent();
        assertThat(restoredContent.getPages().getFirst().getBlocks().getFirst()
                .getMaterials().getSources().getFirst().getAttachmentReferences()).containsExactly(ATTACHMENT_ID);
        assertThatThrownBy(restored::convertToGuidEntity).isInstanceOf(IllegalStateException.class);
    }

    /** 자기소개서의 문단 순서와 지침의 빈 문자열을 복원한다. */
    @Test
    public void restoresCoverLetterContentFromJsonb() {
        ParagraphTemplateStructureVo template = ParagraphTemplateStructureVo.of(
                List.of(ParagraphTemplatePageVo.of(21, List.of(12, 11))));
        GuidSourceSnapshotVo company = GuidSourceSnapshotVo.of(4_000_000_000L, SourceType.TARGET_COMPANY,
                "지원 회사", Map.of("companyName", "Catchup"), List.of());
        CoverLetterPageVo page = CoverLetterPageVo.of(1, "지원 동기를 작성하세요.",
                GuidMaterialsVo.of(List.of(company), null), "700자 이내",
                List.of(CoverLetterParagraphVo.of(12, ""), CoverLetterParagraphVo.of(11, "경험을 구체적으로 설명한다.")));
        CoverLetterGuidContentVo content = CoverLetterGuidContentVo.of(template, List.of(page));
        GuidEntity saved = this.guidRepository.saveAndFlush(
                GuidVo.of(GuidType.COVER_LETTER, 57L, "자기소개서 가이드", content).convertToGuidEntity());
        this.entityManager.clear();

        GuidEntity stored = this.guidRepository.findById(saved.getGuidId()).orElseThrow();
        GuidVo restored = GuidVo.from(stored, CoverLetterGuidContentVo.from(stored.getContent()));
        assertThat(restored.getContent().toStoredFields()).isEqualTo(content.toStoredFields());
        CoverLetterPageVo restoredPage = ((CoverLetterGuidContentVo) restored.getContent()).getPages().getFirst();
        assertThat(restoredPage.getParagraphs()).extracting(CoverLetterParagraphVo::getParagraphId)
                .containsExactly(12, 11);
        assertThat(restoredPage.getParagraphs().getFirst().getGuidelines()).isEmpty();
        assertThat(restoredPage.getMaterials().getDirectInput()).isNull();
    }

    /** 호출자가 만든 중첩 컬렉션을 수정하더라도 가이드 복사본을 유지한다. */
    @Test
    public void protectsMutableInputs() {
        List<String> nestedDetails = new ArrayList<>(List.of("원래 값"));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("nested", nestedDetails);
        details.put("nullable", null);
        List<UUID> attachments = new ArrayList<>(List.of(ATTACHMENT_ID));
        GuidSourceSnapshotVo source = GuidSourceSnapshotVo.of(105L, SourceType.EXPERIENCE, "경험",
                details, attachments);
        List<Integer> paragraphIdList = new ArrayList<>(List.of(12));
        ParagraphTemplateStructureVo template = ParagraphTemplateStructureVo.of(
                List.of(ParagraphTemplatePageVo.of(21, paragraphIdList)));
        CoverLetterGuidContentVo content = CoverLetterGuidContentVo.of(template, List.of());

        nestedDetails.clear();
        details.clear();
        attachments.clear();
        paragraphIdList.clear();

        assertThat(source.getDetails()).containsEntry("nested", List.of("원래 값")).containsEntry("nullable", null);
        assertThat(source.getAttachmentReferences()).containsExactly(ATTACHMENT_ID);
        assertThat(content.getTemplateStructure().getPages().getFirst().getParagraphIds()).containsExactly(12);
        assertThatThrownBy(() -> source.getDetails().put("new", "value"))
                .isInstanceOf(UnsupportedOperationException.class);
        List<?> storedList = (List<?>) source.getDetails().get("nested");
        assertThatThrownBy(storedList::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    /** 저장 필드에서 선택값 생략을 유지하고 소수 식별자를 거부한다. */
    @Test
    public void preservesMissingOptionalFieldsAndRejectsFractionalIds() {
        assertThat(GuidBlockVo.from(Map.of("blockId", 3)).toStoredFields()).containsOnlyKeys("blockId");
        assertThatThrownBy(() -> GuidSourceSnapshotVo.from(Map.of("sourceId", 3.5,
                "sourceType", "EXPERIENCE", "name", "경험", "details", Map.of(), "attachmentReferences", List.of())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sourceId");
    }
}

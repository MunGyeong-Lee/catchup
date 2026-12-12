package com.moon.catchup.domain.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.moon.catchup.domain.guid.GuidEntity.GuidStatus;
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
    @Autowired private GuidRepository guidRepository;
    @Autowired private EntityManager entityManager;

    /** 그리드형 JSONB에서 블록 설정과 소재·문체 식별자를 복원한다. */
    @Test
    public void restoresGridContentFromJsonb() {
        GridTemplateBlockVo block = GridTemplateBlockVo.of(3, TemplateBlockType.TEXT, null,
                GridTemplateBlockPlacementVo.of(1, 1, 12, 1));
        GridTemplatePageVo templatePage = GridTemplatePageVo.of(TemplatePageOrientation.PORTRAIT, List.of(block));
        GuidBlockVo settings = GuidBlockVo.of(3, GuidMaterialsVo.of(List.of(105L), "직접 입력"),
                GuidWritingStyleVo.of(305L, null), "작성 예시");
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
                .getMaterials().getSourceIdList()).containsExactly(105L);
        assertThatThrownBy(restored::convertToGuidEntity).isInstanceOf(IllegalStateException.class);
    }

    /** 자기소개서의 문단 순서와 지침의 빈 문자열을 복원한다. */
    @Test
    public void restoresCoverLetterContentFromJsonb() {
        ParagraphTemplateStructureVo template = ParagraphTemplateStructureVo.of(
                List.of(ParagraphTemplatePageVo.of(21, List.of(12, 11))));
        CoverLetterPageVo page = CoverLetterPageVo.of(1, "지원 동기를 작성하세요.",
                GuidMaterialsVo.of(List.of(4_000_000_000L), null), "700자 이내",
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
        List<Long> sourceIdList = new ArrayList<>(List.of(105L));
        GuidMaterialsVo materials = GuidMaterialsVo.of(sourceIdList, null);
        List<Integer> paragraphIdList = new ArrayList<>(List.of(12));
        ParagraphTemplateStructureVo template = ParagraphTemplateStructureVo.of(
                List.of(ParagraphTemplatePageVo.of(21, paragraphIdList)));
        CoverLetterGuidContentVo content = CoverLetterGuidContentVo.of(template, List.of());

        sourceIdList.clear();
        paragraphIdList.clear();

        assertThat(materials.getSourceIdList()).containsExactly(105L);
        assertThat(content.getTemplateStructure().getPages().getFirst().getParagraphIds()).containsExactly(12);
        assertThatThrownBy(() -> materials.getSourceIdList().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    /** 저장 필드에서 선택값 생략을 유지하고 소수 식별자를 거부한다. */
    @Test
    public void preservesMissingOptionalFieldsAndRejectsFractionalIds() {
        assertThat(GuidBlockVo.from(Map.of("blockId", 3)).toStoredFields()).containsOnlyKeys("blockId");
        assertThatThrownBy(() -> GuidMaterialsVo.from(Map.of("sourceIds", List.of(3.5))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sourceId");
        assertThatThrownBy(() -> GuidWritingStyleVo.from(Map.of("sourceId", 3.5)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sourceId");
    }

    /** 기존 소재·문체 저장 객체에서 식별자만 복원하고 새 필드로 출력한다. */
    @Test
    public void readsIdsFromLegacySourceObjects() {
        Map<String, Object> legacySource = Map.of("sourceId", 4_000_000_000L, "name", "선택한 자료",
                "details", Map.of("content", "이전 본문"), "attachmentReferences", List.of("이전 첨부 ID"));
        GuidMaterialsVo materials = GuidMaterialsVo.from(Map.of("sources", List.of(legacySource), "directInput", "소재"));
        GuidWritingStyleVo style = GuidWritingStyleVo.from(Map.of("source", legacySource, "directInput", "문체"));

        assertThat(materials.toStoredFields()).isEqualTo(Map.of("sourceIds", List.of(4_000_000_000L), "directInput", "소재"));
        assertThat(style.toStoredFields()).isEqualTo(Map.of("sourceId", 4_000_000_000L, "directInput", "문체"));
    }
}

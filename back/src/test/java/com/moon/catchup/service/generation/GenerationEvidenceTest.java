package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;

import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 이전 스냅샷과 제공자 응답을 같은 대상의 사실로만 제한하는지 검증한다. */
public class GenerationEvidenceTest {
    /** @return 참고 자료가 소재에 섞였던 이전 형식의 블록 */
    private GenerationTargetInputVo target() {
        return JsonMapper.shared().readValue("""
                {"materialList":[
                  {"sourceId":1,"sourceType":"REFERENCE","name":"이미지",
                   "details":{"analysis":{"style":"정보처리기사 ADsP SQLD 2024.09.20"}}},
                  {"sourceId":2,"sourceType":"CERTIFICATION","name":"자격증",
                   "details":{"name":"SQLD","issuedOn":"2024-06-21"}},
                  {"sourceId":3,"sourceType":"TARGET_COMPANY","name":"공고",
                   "details":{"jobDescription":"외부회사 React 80%"}}],
                 "example":"타사 매출 30%","directMaterial":"타사"}
                """, GenerationTargetInputVo.class);
    }

    /** 같은 자격증은 한 번만 출력하고 잘못된 날짜와 다른 출처를 생략한다. */
    @Test
    public void resolvesOnlySelectedCertificateWithItsOwnDate() {
        GenerationTargetInputVo target = this.target();
        assertThat(target.getMaterialList()).hasSize(1);
        assertThat(target.getReferenceList()).hasSize(2);
        GenerationEvidence evidence = new GenerationEvidence(target);
        assertThat(evidence.resolve("1:certificate|2:certificate|2:certificate|SQLD 2024.09.20|3:career|99:experience"))
                .isEqualTo("SQLD 2024.06.21");
        assertThat(evidence.result().getSourceIds()).containsExactly(2L);
        assertThat(evidence.result().isOmitted()).isTrue();
    }

    /** 올바른 값에 참고 자료나 임의의 주장을 붙여도 전체 값을 거부한다. */
    @Test
    public void omitsUnsupportedClaimsAndMissingEvidence() {
        GenerationEvidence evidence = new GenerationEvidence(this.target());
        assertThat(evidence.resolve("SQLD 2024.06.21 외부회사 React 80%|정보처리기사|ADsP|?|타사 매출 30%")).isEmpty();
        assertThat(evidence.result().getSourceIds()).isEmpty();
        assertThat(evidence.result().isOmitted()).isTrue();
    }

    /** 문장에 붙은 키가 유효해도 회사·기술·자격증·날짜·수치·성과를 임의로 추가할 수 없다. */
    @Test
    public void verifiesClaimsIndependentlyOfTheirCitations() {
        GenerationTargetInputVo target = JsonMapper.shared().readValue("""
                {"materialList":[{"sourceId":8,"sourceType":"EXPERIENCE","name":"주문",
                "details":{"title":"주문 처리","contribution":"중복 조회 제거","outcome":"응답 시간 30% 단축"}},
                {"sourceId":9,"sourceType":"REFERENCE","name":"참고",
                "details":{"content":"한빛전자 React 정보처리기사 2024.09.20 매출 80% 증가"}}]}
                """, GenerationTargetInputVo.class);
        GenerationEvidence evidence = new GenerationEvidence(target);
        assertThat(GenerationEvidence.writingContext(target).toString()).doesNotContain("한빛전자", "React");
        assertThat(evidence.resolve("[8:experience]저는 중복 조회를 없앴습니다.|[8:experience]한빛전자에서 중복 조회를 제거했습니다."
                + "|[8:experience]React로 중복 조회를 제거했습니다.|[8:experience]정보처리기사를 취득했습니다."
                + "|[8:experience]2024.09.20 중복 조회를 제거했습니다.|[8:experience]응답 시간을 80% 줄였습니다."
                + "|[8:experience]매출을 30% 늘렸습니다.|[8:experience]응답 시간을 30% 늘렸습니다."
                + "|[9:experience]중복 조회를 제거했습니다.|[8:experience.outcome]그 결과 응답 시간을 30% 줄였습니다."))
                .isEqualTo("저는 중복 조회를 없앴습니다. 그 결과 응답 시간을 30% 줄였습니다.");
        assertThat(evidence.result().getSourceIds()).containsExactly(8L);
        assertThat(evidence.result().isOmitted()).isTrue();
        assertThat(new GenerationEvidence(target).resolve("중복 조회 제거|8:experience")).isEmpty();
    }

    /** 단위를 바꾸거나 전후 수치를 뒤집는 응답은 같은 값들을 포함해도 거부한다. */
    @Test
    public void rejectsReversedMeasurementsAndUnsupportedUnits() {
        String fact = "응답 시간 820ms에서 230ms로 단축";
        assertThat(GenerationClaimVerifier.supports("응답 시간을 820ms에서 230ms로 줄였습니다.", fact)).isTrue();
        assertThat(GenerationClaimVerifier.supports("응답 시간을 230ms에서 820ms로 줄였습니다.", fact)).isFalse();
        assertThat(GenerationClaimVerifier.supports("응답 시간을 820초에서 230초로 줄였습니다.", fact)).isFalse();
    }

    /** 입력된 값과 진행 중인 이력의 종료일은 묻지 않으며 이전 작업의 입력도 그대로 둔다. */
    @Test
    public void asksOnlyMissingUsableFacts() {
        GenerationTargetInputVo target = JsonMapper.shared().readValue("""
                {"materialList":[{"sourceId":1,"sourceUpdatedAt":"2026-01-01T00:00:00Z",
                "sourceType":"CAREER_HISTORY","name":"개발","details":{"ongoing":true,"role":"개발자"}},
                {"sourceId":2,"sourceUpdatedAt":"2026-01-01T00:00:00Z","sourceType":"EXPERIENCE",
                "name":"검색","details":{"contribution":"검색 구현","endMonth":"2024-06"}},
                {"sourceId":3,"sourceUpdatedAt":"2026-01-01T00:00:00Z","sourceType":"CERTIFICATION",
                "name":"자격","details":{"name":"SQLD","issuedOn":"2024-06-21","issuer":"데이터원"}}]}
                """, GenerationTargetInputVo.class);
        assertThat(target.getMaterialList().getFirst().getMissingFields()).containsExactly("description");
        assertThat(target.getMaterialList().get(1).getMissingFields()).containsExactly("startMonth", "outcome", "technologies");
        assertThat(target.getMaterialList().getLast().getMissingFields()).isEmpty();
        assertThat(this.target().getMaterialList().getFirst().getMissingFields()).isEmpty();
        assertThat(new GenerationEvidence(target).resolve("[3:certificate.issuer]데이터원")).isEqualTo("데이터원");
    }
}

package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;

import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** 작업 대상에 쓰인 명사와 미달성·향후 계획을 구별하는지 검증한다. */
public class GenerationClaimVerifierTest {
    /** 정산 실패는 알림과 재처리의 대상이고 별도 성과의 근거를 무효화하지 않는다. */
    @Test
    public void retainsCompletedSettlementWorkAndIndependentOutcome() {
        GenerationTargetInputVo target = JsonMapper.shared().readValue("""
                {"materialList":[{"sourceId":7,"sourceType":"EXPERIENCE","name":"정산",
                  "details":{"title":"정산 처리","contribution":"AWS CloudWatch와 Amazon SNS를 연결해 정산 실패 알림 구성 및 실패 거래 재처리",
                  "outcome":"응답 시간 30% 단축"}}]}
                """, GenerationTargetInputVo.class);
        GenerationEvidence evidence = new GenerationEvidence(target);
        String first = "저는 AWS CloudWatch와 Amazon SNS를 연결해 정산 실패 알림을 구성했습니다.";
        String second = "이후 실패 거래를 재처리했습니다.";
        String third = "그 결과 응답 시간을 30% 줄였습니다.";
        assertThat(evidence.resolve("[7:experience]" + first + "|[7:experience]" + second + "|[7:experience]" + third))
                .isEqualTo(first + " " + second + " " + third);
        assertThat(evidence.result().isOmitted()).isFalse();
        assertThat(evidence.result().getSourceIds()).containsExactly(7L);
    }

    /** 계획 수립은 완료했어도 그 계획에 담긴 시스템을 구축한 것은 아니다. */
    @Test
    public void distinguishesPlanningFromDelivery() {
        String fact = "정산 시스템 구축 계획 수립";
        assertThat(GenerationClaimVerifier.supports("정산 시스템 구축 계획을 세웠습니다.", fact)).isTrue();
        assertThat(GenerationClaimVerifier.supports("정산 시스템을 구축했습니다.", fact)).isFalse();
    }

    /** 다른 항목의 미달성 기록은 실제로 달성한 독립 성과를 막지 않는다. */
    @Test
    public void scopesFailedOutcomeToItsOwnField() {
        String fact = "자동화 구축에 실패했습니다. 응답 시간 30% 단축 · 대시보드 구축 예정";
        assertThat(GenerationClaimVerifier.supports("응답 시간을 30% 줄였습니다.", fact)).isTrue();
        assertThat(GenerationClaimVerifier.supports("자동화를 구축했습니다.", fact)).isFalse();
        assertThat(GenerationClaimVerifier.supports("대시보드를 구축했습니다.", fact)).isFalse();
    }

    /**
     * 부정과 향후 계획을 삭제해 성공으로 바꾸는 문장을 거부한다.
     * @param fact 미달성 또는 예정인 원문
     * @param sentence 완료했다고 바꾼 문장
     */
    @ParameterizedTest
    @CsvSource({
            "매출 30% 증가 목표 달성하지 못했습니다,매출을 30% 늘렸습니다.",
            "매출 30% 증가 목표 달성 실패,매출을 30% 늘렸습니다.",
            "응답 시간 30% 단축 미달,응답 시간을 30% 줄였습니다.",
            "정산 시스템 구축 예정,정산 시스템을 구축했습니다.",
            "정산 시스템 구축 계획,정산 시스템을 구축했습니다.",
            "정산 시스템을 구축할 계획입니다,정산 시스템을 구축했습니다.",
            "정산 시스템 구축 완료 예정,정산 시스템 구축을 완료했습니다.",
            "정산 시스템 구축을 완료하지 않았습니다,정산 시스템을 구축했습니다."
    })
    public void rejectsUnsupportedCompletion(String fact, String sentence) {
        assertThat(GenerationClaimVerifier.supports(sentence, fact)).isFalse();
    }
}

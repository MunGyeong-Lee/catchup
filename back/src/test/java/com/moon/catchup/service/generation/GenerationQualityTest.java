package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;

import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 추가 호출 한도와 원본 변경 시 동작을 검증한다. */
public class GenerationQualityTest {
    /** 서로 다른 위치에서 한 번씩 보정하면 다음 요청은 실행하지 않는다. */
    @Test
    public void sharesCorrectionLimitAcrossTargets() {
        GenerationQuality quality = new GenerationQuality(() -> true);
        for (int index = 1; index <= 3; index++) {
            GenerationQuality.Check check = quality.check(GenerationTargetVo.ofBlock(1, index));
            check.reject("잘림");
            assertThat(check.retry()).isEqualTo(index <= 2);
        }
        assertThat(quality.reports()).hasSize(3);
    }

    /** 버전 충돌을 발견한 경우 추가 호출 없이 원인과 중단 이유를 남긴다. */
    @Test
    public void stopsBeforeCallingWhenDocumentChanged() {
        GenerationQuality quality = new GenerationQuality(() -> false);
        GenerationQuality.Check check = quality.check(GenerationTargetVo.ofParagraph(1, 1));
        check.reject("누락");
        assertThat(check.retry()).isFalse();
        assertThat(check.result().getAttempts()).isZero();
        assertThat(check.result().getRemaining()).containsExactly("누락", "문서가 변경되어 보정을 중단했어요.");
    }

    /** 같은 문항에서 기여와 성과는 별개 문장으로 유지한다. */
    @Test
    public void preservesDistinctClaims() {
        GenerationQuality quality = new GenerationQuality(() -> true);
        GenerationQuality.Check first = quality.check(GenerationTargetVo.ofParagraph(1, 1));
        GenerationTargetInputVo target = JsonMapper.shared().readValue("""
                {"materialList":[{"sourceId":1,"sourceType":"EXPERIENCE","name":"조회 개선",
                  "details":{"contribution":"중복 조회 제거","outcome":"응답 시간 30% 단축"}}]}
                """, GenerationTargetInputVo.class);
        GenerationEvidence contribution = new GenerationEvidence(target);
        String action = contribution.resolve("[1:experience.contribution]중복 조회를 제거했습니다.");
        first.inspect(contribution, action, false, 0);
        assertThat(first.accept(action)).isTrue();
        GenerationQuality.Check second = quality.check(GenerationTargetVo.ofParagraph(1, 2));
        GenerationEvidence outcome = new GenerationEvidence(target);
        String result = outcome.resolve("[1:experience.outcome]그 결과 응답 시간을 30% 줄였습니다.");
        second.inspect(outcome, result, true, 0);
        assertThat(second.accept(result)).isTrue();
        assertThat(quality.reports()).isEmpty();
    }
}

package com.moon.catchup.service.generation;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import com.moon.catchup.domain.ai.AiGeneratedParagraphVo;
import com.moon.catchup.service.generation.GenerationJobExecutor.DraftGenerated;
import org.junit.jupiter.api.Test;

/** 내부 생성 이벤트의 대상 식별자와 문단 길이 계약을 검증한다. */
public class DraftGeneratedTest {
    private final UUID jobId = UUID.randomUUID();

    /** 개수만 같은 다른 작업의 결과와 중복·순서 변경을 포함해 대상 불일치를 거부한다. */
    @Test
    public void rejectsMismatchedTargets() {
        AiGeneratedParagraphVo first = this.paragraph(0, "첫째");
        AiGeneratedParagraphVo second = this.paragraph(1, "둘째");
        AiGeneratedParagraphVo foreign = AiGeneratedParagraphVo.of(UUID.randomUUID(), "다른 작업");
        assertThat(new DraftGenerated(this.jobId, List.of(first, second)).matchesTargets(2)).isTrue();
        assertThat(new DraftGenerated(this.jobId, List.of(first)).matchesTargets(2)).isFalse();
        assertThat(new DraftGenerated(this.jobId, List.of(first, second, foreign)).matchesTargets(2)).isFalse();
        assertThat(new DraftGenerated(this.jobId, List.of(first, first)).matchesTargets(2)).isFalse();
        assertThat(new DraftGenerated(this.jobId, List.of(first, foreign)).matchesTargets(2)).isFalse();
        assertThat(new DraftGenerated(this.jobId, List.of(second, first)).matchesTargets(2)).isFalse();
    }

    /** 보조 평면 문자도 한 자로 세고 내부 공백을 길이에 포함한다. */
    @Test
    public void countsStrippedCodePointsPerTarget() {
        String limit = "가".repeat(1998) + " 𐐀";
        AiGeneratedParagraphVo first = this.paragraph(0, " " + limit + " ");
        assertThat(new DraftGenerated(this.jobId, List.of(first, this.paragraph(1, limit)))
                .matchesTargets(2)).isTrue();
        assertThat(new DraftGenerated(this.jobId, List.of(first, this.paragraph(1, limit + "나")))
                .matchesTargets(2)).isFalse();
    }

    private AiGeneratedParagraphVo paragraph(int index, String text) {
        UUID targetId = UUID.nameUUIDFromBytes((this.jobId + ":" + index).getBytes(StandardCharsets.UTF_8));
        return AiGeneratedParagraphVo.of(targetId, text);
    }
}

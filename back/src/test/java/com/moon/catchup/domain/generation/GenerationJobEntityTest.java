package com.moon.catchup.domain.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidVo;
import org.junit.jupiter.api.Test;

/** 생성 작업의 대상과 상태별 결과 저장 규칙을 검증한다. */
public class GenerationJobEntityTest {

    /** 자기소개서 문단 위치와 빈 문자열 본문을 반영 결과에 보존한다. */
    @Test
    public void recordsAppliedParagraphDraftInTargetOrder() {
        GenerationTargetVo target = GenerationTargetVo.ofParagraph(2, 7);
        GenerationJobEntity job = this.createJob(List.of(target));
        job.markRunning();
        List<String> draftContentList = new ArrayList<>(List.of(""));
        job.markSucceeded(GenerationJobApplicationStatus.APPLIED, draftContentList);
        draftContentList.set(0, "이후 수정");

        assertThat(job.getInput().getTargetList()).singleElement()
                .satisfies(input -> assertThat(input.getCurrent().getPosition()).isEqualTo(target));
        assertThat(job.getApplicationStatus()).isEqualTo(GenerationJobApplicationStatus.APPLIED);
        assertThat(job.getDraftContentList()).containsExactly("");
        assertThat(job.getStatus()).isEqualTo(GenerationJobStatus.SUCCEEDED);
        assertThatThrownBy(() -> job.markFailed(GenerationJobFailureReason.GENERATION_FAILED))
                .isInstanceOf(IllegalStateException.class);
    }

    /** 새 작업은 이벤트 번호 0부터 시작하며 같은 번호나 역순 갱신을 거부한다. */
    @Test
    public void requiresIncreasingEventIds() {
        GenerationJobEntity job = this.createJob(List.of(GenerationTargetVo.ofParagraph(1, 2)));
        assertThat(job.getEventId()).isZero();
        job.assignEventId(15);
        assertThatThrownBy(() -> job.assignEventId(15)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> job.assignEventId(14)).isInstanceOf(IllegalArgumentException.class);
        assertThat(job.getEventId()).isEqualTo(15);
        assertThat(job.getGuidTitle()).isEqualTo("자기소개서");
    }

    /** 대상 누락·중복이나 유형 불일치가 있는 작업을 거부한다. */
    @Test
    public void rejectsEmptyDuplicateOrInvalidTargets() {
        GenerationTargetVo paragraph = GenerationTargetVo.ofParagraph(1, 2);
        assertThatThrownBy(() -> this.createJob(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> this.createJob(List.of(paragraph, paragraph)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> this.createJob(List.of(GenerationTargetVo.ofBlock(1, 2))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> this.createJob(List.of(GenerationTargetVo.ofParagraph(0, 2))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** 잘못된 상태 또는 누락된 초안을 기록하려 해도 현재 상태를 보존한다. */
    @Test
    public void rejectsInvalidResultsWithoutChangingStatus() {
        GenerationJobEntity job = this.createJob(List.of(GenerationTargetVo.ofParagraph(1, 2)));
        assertThatThrownBy(() -> job.markSucceeded(GenerationJobApplicationStatus.APPLIED, List.of("초안")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(job.getStatus()).isEqualTo(GenerationJobStatus.QUEUED);

        job.markRunning();
        assertThatThrownBy(() -> job.markSucceeded(GenerationJobApplicationStatus.EDIT_CONFLICT, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(job.getStatus()).isEqualTo(GenerationJobStatus.RUNNING);
        assertThat(job.getApplicationStatus()).isNull();
        assertThat(job.getDraftContentList()).isEmpty();
    }

    private GenerationJobEntity createJob(List<GenerationTargetVo> targetList) {
        GuidVo guid = mock(GuidVo.class);
        when(guid.getGuidId()).thenReturn(1L);
        when(guid.getGuidType()).thenReturn(GuidType.COVER_LETTER);
        when(guid.getTitle()).thenReturn("자기소개서");
        when(guid.getUpdatedAt()).thenReturn(Instant.parse("2026-12-13T10:11:12.123456Z"));
        List<GenerationTargetInputVo> targetInputList = targetList.stream()
                .map(target -> GenerationTargetInputVo.of(GenerationContextVo.of(target, "문항", 1, null),
                        List.of(), "", null, "", null, "문항 지침", "문단 지침")).toList();
        return new GenerationJobEntity(UUID.randomUUID(), UUID.randomUUID(),
                GenerationInputVo.of(guid, targetInputList, List.of()));
    }
}

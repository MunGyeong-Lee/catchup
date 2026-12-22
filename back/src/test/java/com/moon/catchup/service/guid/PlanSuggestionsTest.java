package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.generation.GenerationContextVo;
import com.moon.catchup.domain.generation.GenerationSourceInputVo;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.guid.WritingPlanVo;
import com.moon.catchup.service.generation.GenerationEvidence;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 제공자 출력의 위치, 근거와 허용된 표현을 검증한다. */
public class PlanSuggestionsTest {
    private static final String OUTPUT = """
            {"flow":"지원 동기 → 문제 해결 → 성장","sections":[
              {"key":"2:p1","sourceIds":[],"direction":"지원 동기 연결","tone":"간결한 개조식","length":"한 줄","missing":""}]}
            """;
    private final GenerationTargetInputVo target = GenerationTargetInputVo.of(
            GenerationContextVo.ofParagraph(GenerationTargetVo.ofParagraph(2, 1), "동기", 1, null, ""),
            List.of(), null, null, null, null, null, null).withPreferences(Map.of("tone", "직접 설정"));

    @Test
    public void keepsExplicitToneAndReportsMissingEvidence() {
        WritingPlanVo plan = PlanSuggestions.read(OUTPUT, Instant.EPOCH, List.of(this.target), Map.of());
        assertThat(plan.getSections().get("2:p1")).containsEntry("tone", "직접 설정")
                .containsEntry("sourceIds", List.of());
        assertThat(plan.getSections().get("2:p1").get("missing").toString()).contains("소재");
    }

    @Test
    public void rejectsWrongLocationEvidenceAndFreeText() {
        for (String invalid : List.of(OUTPUT.replace("2:p1", "1:p1"), OUTPUT.replace("[]", "[99]"),
                OUTPUT.replace("지원 동기 연결", "타인의 경력"), OUTPUT.replace("\"missing\"", "\"body\""),
                OUTPUT + "{}", "", "{}")) {
            assertThatThrownBy(() -> PlanSuggestions.read(invalid, Instant.EPOCH, List.of(this.target), Map.of()))
                    .isInstanceOf(ApiException.class);
        }
    }

    /** 문항 안에서 행동과 결과를 한 번씩만 배정하며 다른 문항에는 재사용하지 않는다. */
    @Test
    public void allowsOnlyComplementaryFactsWithinOneQuestion() {
        GenerationSourceInputVo source = this.experience("응답 시간 단축");
        List<GenerationTargetInputVo> targetList = List.of(this.paragraph(1, 1, source), this.paragraph(1, 2, source),
                this.paragraph(1, 3, source), this.paragraph(2, 1, source));
        WritingPlanVo plan = this.suggest(targetList, List.of("담당 역할 구체화", "해결 과정 설명", "성과와 근거 제시", "성과와 근거 제시"));
        assertThat(plan.getSections().get("1:p1")).containsEntry("sourceIds", List.of(9L));
        assertThat(plan.getSections().get("1:p2")).containsEntry("sourceIds", List.of());
        assertThat(plan.getSections().get("1:p3")).containsEntry("sourceIds", List.of(9L));
        assertThat(plan.getSections().get("2:p1")).containsEntry("sourceIds", List.of());
        Map<String, Object> saved = Map.of("flow", plan.getFlow(), "sections", plan.getSections());
        assertThat(new GenerationEvidence(targetList.getFirst().withPlan(saved)).instructions())
                .contains("9:experience.contribution").doesNotContain("9:experience.outcome", "응답 시간 단축");
        assertThat(new GenerationEvidence(targetList.get(2).withPlan(saved)).instructions())
                .contains("9:experience.outcome").doesNotContain("9:experience.contribution", "중복 조회 제거");
    }

    @Test
    public void rejectsMissingRepeatedAndCrossQuestionFacts() {
        for (String outcome : List.of("", "중복 조회 제거.", "  ")) {
            GenerationSourceInputVo source = this.experience(outcome);
            WritingPlanVo plan = this.suggest(List.of(this.paragraph(1, 1, source), this.paragraph(1, 2, source)),
                    List.of("해결 과정 설명", "성과와 근거 제시"));
            assertThat(plan.getSections().get("1:p2")).containsEntry("sourceIds", List.of());
        }
        GenerationSourceInputVo source = this.experience("응답 시간 단축");
        WritingPlanVo plan = this.suggest(List.of(this.paragraph(1, 1, source), this.paragraph(2, 1, source)),
                List.of("해결 과정 설명", "성과와 근거 제시"));
        assertThat(plan.getSections().get("2:p1")).containsEntry("sourceIds", List.of());
    }

    private GenerationSourceInputVo experience(String outcome) {
        return JsonMapper.shared().convertValue(Map.of("sourceId", 9, "sourceType", "EXPERIENCE", "name", "개선",
                "details", Map.of("contribution", "중복 조회 제거", "outcome", outcome)), GenerationSourceInputVo.class);
    }

    private GenerationTargetInputVo paragraph(int page, int id, GenerationSourceInputVo source) {
        return GenerationTargetInputVo.of(GenerationContextVo.ofParagraph(GenerationTargetVo.ofParagraph(page, id),
                "질문", id, null, ""), List.of(source), null, null, null, null, null, null);
    }

    private WritingPlanVo suggest(List<GenerationTargetInputVo> targetList, List<String> directionList) {
        List<Map<String, Object>> sectionList = new ArrayList<>();
        for (GenerationTargetInputVo target : targetList) {
            sectionList.add(Map.of("key", target.planKey(), "sourceIds", List.of(9),
                    "direction", directionList.get(sectionList.size()), "tone", "간결한 개조식", "length", "한 줄", "missing", ""));
        }
        String output = JsonMapper.shared().writeValueAsString(Map.of("flow", "지원 동기 → 문제 해결 → 성장", "sections", sectionList));
        return PlanSuggestions.read(output, Instant.EPOCH, targetList, Map.of());
    }
}

package com.moon.catchup.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.moon.catchup.domain.ai.AiGeneratedParagraphVo;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.domain.generation.GenerationContextVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.repository.ai.LocalAiConnectionCredentialRepository;
import com.moon.catchup.service.generation.CoverLetterGenerator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * 합성 소재를 동일하게 주고 문단별 독립 생성과 문항 단위 생성의 실제 결과를 비교한다.
 *
 * <p>{@code CATCHUP_RUN_LIVE_SIWC=true ./gradlew test --tests '*CoverLetterLiveEvaluationTest'}로
 * 승인된 로컬 계정에서 총 12회 생성한다. 테스트 보고서의 전후 본문에서 경험과 수치의 일치,
 * 문단 연결, 상투어와 반복, 교정 예시 혼입, 지정 문체 준수 여부를 직접 검토한다.
 */
@EnabledIfEnvironmentVariable(named = "CATCHUP_RUN_LIVE_SIWC", matches = "true")
public class CoverLetterLiveEvaluationTest {
    private static final String QUESTION = "문제를 발견하고 개선한 경험 한 가지를 설명해 주세요.";
    private static final List<String> PARAGRAPH_GUIDE_LIST = List.of("문제 상황", "내가 한 행동", "그 결과");

    private static Stream<Arguments> samples() {
        return Stream.of(
                Arguments.of("여러 소재", "한 가지 경험에 집중하세요.",
                        "도서관에서 예약 도서의 반납이 늦어져 제가 반납 안내 문자를 제안했습니다. 팀이 시행한 뒤 연체가 월 12건에서 5건으로 줄었습니다. "
                        + "별도로 카페에서는 주문이 자주 누락돼 제가 주문표 색을 구분했고 누락이 주 4건에서 1건으로 줄었습니다."),
                Arguments.of("소재 부족", "아는 사실만 간결하게 쓰세요.",
                        "동아리에서 회의 날짜를 혼동하는 일이 있어 제가 공용 달력을 만들었습니다."),
                Arguments.of("지정 문체", "각 문단을 해요체로 작성해 주세요.",
                        "박물관에서 관람객이 입구를 찾기 어려워해 제가 바닥에 화살표를 붙였습니다. 이후 길을 묻는 사람이 줄었습니다."));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("samples")
    public void comparesGenerationMethods(String title, String guidelines, String material) {
        LocalAiConnectionCredentialRepository repository = new LocalAiConnectionCredentialRepository();
        AiInstallationConnectionVo installation = repository.loadInstallation()
                .filter(saved -> saved.getConnectionId() != null)
                .orElseThrow(() -> new IllegalStateException("Connect a ChatGPT account in Catchup first."));
        OpenAiConnectionSettings settings = new OpenAiConnectionSettings("com/moon/catchup/ai", Duration.ofMinutes(5));
        OpenAiParagraphGenerationProvider provider = new OpenAiParagraphGenerationProvider(
                new AiAccountConnectionService(new OpenAiAccountConnector(), settings, repository));

        GuidVo guid = mock(GuidVo.class);
        when(guid.getGuidType()).thenReturn(GuidType.COVER_LETTER);
        when(guid.getTitle()).thenReturn(title);
        GenerationJobEntity job = mock(GenerationJobEntity.class);
        when(job.getJobId()).thenReturn(UUID.randomUUID());
        when(job.getRequesterId()).thenReturn(installation.getLocalUserId());
        when(job.getConnectionId()).thenReturn(installation.getConnectionId());

        List<GenerationTargetInputVo> targetList = new ArrayList<>();
        for (String paragraphGuide : PARAGRAPH_GUIDE_LIST) {
            int paragraphId = targetList.size() + 1;
            GenerationContextVo context = GenerationContextVo.of(
                    GenerationTargetVo.ofParagraph(1, paragraphId), QUESTION, paragraphId, null);
            GenerationTargetInputVo target = GenerationTargetInputVo.of(context, List.of(), material, null, null,
                    null, guidelines, paragraphGuide);
            targetList.add(target);
        }
        GenerationInputVo input = GenerationInputVo.of(guid, targetList, List.of());
        assertAll(
                () -> generatePreviousAnswers(provider, job, input),
                () -> generateCurrentAnswer(provider, job, input));
    }

    private static void generatePreviousAnswers(OpenAiParagraphGenerationProvider provider, GenerationJobEntity job,
                                                GenerationInputVo input) {
        for (GenerationTargetInputVo target : input.getTargetList()) {
            String previousPrompt = """
                    저장된 대상의 작성 지침과 소재에 맞춰 공백 포함 2000자 이내의 한 문단으로 작성하세요.
                    참고 문맥은 대상 본문 작성에만 사용하고 결과 문단만 반환하세요.
                    가이드 제목: %s
                    가이드 유형: COVER_LETTER
                    대상 입력: %s
                    참고 문맥: []
                    """.formatted(input.getTitle(), JsonMapper.shared().writeValueAsString(target));
            AiGeneratedParagraphVo previous = provider.generate(job.getRequesterId(), job.getConnectionId(),
                    UUID.randomUUID(), previousPrompt);
            System.out.printf("[%s] 변경 전 %d. %s%n", input.getTitle(),
                    target.getCurrent().getOrderInPage(), previous.getParagraph());
        }

    }

    private static void generateCurrentAnswer(OpenAiParagraphGenerationProvider provider, GenerationJobEntity job,
                                              GenerationInputVo input) {
        List<AiGeneratedParagraphVo> answerList = new CoverLetterGenerator(provider).generate(job, input);
        assertThat(answerList).hasSize(input.getTargetList().size());
        for (int index = 0; index < answerList.size(); index++) {
            System.out.printf("[%s] 변경 후 %d. %s%n", input.getTitle(), index + 1,
                    answerList.get(index).getParagraph());
        }
    }
}

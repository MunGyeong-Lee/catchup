package com.moon.catchup.service.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.ai.OpenAiParagraphGenerationProvider;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class DocumentChatServiceTest {
    private final OpenAiParagraphGenerationProvider provider = mock(OpenAiParagraphGenerationProvider.class);
    private final SourceRepository sourceRepository = mock(SourceRepository.class);
    private final DocumentChatService service = new DocumentChatServiceImpl(this.provider, this.sourceRepository);

    @Test
    public void rejectsMissingSourcesAndOnlyUsesReferenceAnalysis() {
        Map<String, Object> input = Map.of("context", Map.of("sourceIds", List.of(42)));
        assertThatThrownBy(() -> this.service.stream(input, (type, data) -> {}))
                .isInstanceOf(ApiException.class).hasMessage("SOURCE_NOT_FOUND");
        SourceEntity reference = mock(SourceEntity.class);
        when(reference.getId()).thenReturn(42L);
        when(reference.getType()).thenReturn(SourceType.REFERENCE);
        when(reference.getDetails()).thenReturn(Map.of("content", "private original"));
        when(reference.getAnalysisEdit()).thenReturn(Map.of("style", "short sentences"));
        when(this.sourceRepository.findOwnedSources(Set.of(42L))).thenReturn(List.of(reference));
        when(this.provider.streamDocumentChat(anyString(), anyString(), any())).thenAnswer(call -> {
            String prompt = call.getArgument(0);
            assertThat(prompt).contains("short sentences").doesNotContain("private original");
            return """
                    {"type":"question","question":"기간은?","options":[]}
                    """;
        });
        this.service.stream(input, (type, data) -> assertThat(data).containsEntry("allowFreeInput", true));
    }

    @Test
    public void requiresExplicitGuideChoiceAndChecksVersionBeforeEditing() {
        SourceEntity guide = mock(SourceEntity.class);
        SourceType guideType = mock(SourceType.class);
        when(guideType.name()).thenReturn("GUIDE");
        when(guide.getType()).thenReturn(guideType);
        when(guide.getId()).thenReturn(42L);
        when(guide.getDetails()).thenReturn(Map.of("content", "간결하게"));
        when(guide.getUpdatedAt()).thenReturn(Instant.EPOCH);
        when(this.sourceRepository.findOwnedSources(Set.of(42L))).thenReturn(List.of(guide));
        String edit = """
                {"type":"document_operation","operation":{"type":"UPDATE_ANSWER","answer":"간결한 답변"}}
                """;
        String conflict = """
                {"type":"guide_review","conflict":true,"reason":"자세히 쓰라는 요청과 다릅니다."}
                """;
        when(this.provider.streamDocumentChat(anyString(), anyString(), any()))
                .thenReturn(conflict + edit, edit, edit, conflict, """
                        {"type":"guide_review","conflict":false}
                        """ + edit);
        Map<String, Object> input = new HashMap<>();
        input.put("context", Map.of("sourceIds", List.of(42L)));
        input.put("message", "자세히 작성");
        List<Map<String, Object>> questionList = new ArrayList<>();
        this.service.stream(input, (type, data) -> {
            assertThat(type).isEqualTo("question");
            questionList.add(data);
        });
        assertThat(questionList).hasSize(1);
        input.put("history", List.of(Map.of("events", questionList)));
        input.put("message", "다른 입력");
        this.service.stream(input, (type, data) -> assertThat(type).isEqualTo("question"));
        input.put("message", "대화 유지");
        this.service.stream(input, (type, data) -> assertThat(type).isEqualTo("message_delta"));
        input.put("message", "가이드 적용");
        List<String> eventList = new ArrayList<>();
        this.service.stream(input, (type, data) -> eventList.add(type));
        assertThat(eventList).containsExactly("edit_started", "document_operation");
        when(guide.getUpdatedAt()).thenReturn(Instant.EPOCH.plusSeconds(1));
        assertThatThrownBy(() -> this.service.stream(input, (type, data) -> eventList.add(type)))
                .isInstanceOf(ApiException.class).hasMessage("AI_GENERATION_INVALID_RESPONSE");
        this.service.stream(input, (type, data) -> assertThat(type).isEqualTo("question"));
        this.service.stream(input, (type, data) -> eventList.add(type));
        assertThat(eventList).containsExactly("edit_started", "document_operation", "edit_started", "document_operation");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "broken", "{\"type\":\"completed\"}", "{\"type\":\"question\",\"question\":1}"})
    public void rejectsInvalidOutput(String output) {
        when(this.provider.streamDocumentChat(anyString(), anyString(), any())).thenReturn(output);
        assertThatThrownBy(() -> this.service.stream(Map.of(), (type, data) -> {}))
                .isInstanceOf(ApiException.class).hasMessage("AI_GENERATION_INVALID_RESPONSE");
    }

    @Test
    public void rejectsRewrittenFinalAfterPartialEdits() {
        List<String> eventList = new ArrayList<>();
        when(this.provider.streamDocumentChat(anyString(), anyString(), any())).thenAnswer(call -> {
            Consumer<String> emit = call.getArgument(2);
            emit.accept("""
                    {"type":"document_operation","operation":{"type":"UPDATE_ANSWER"}}
                    """.repeat(2));
            return "changed";
        });
        assertThatThrownBy(() -> this.service.stream(Map.of(), (type, data) -> eventList.add(type)))
                .isInstanceOf(ApiException.class);
        assertThat(eventList).containsExactly("edit_started", "document_operation", "document_operation");
    }
}

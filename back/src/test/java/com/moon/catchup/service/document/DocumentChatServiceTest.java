package com.moon.catchup.service.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.source.SourceAttachmentEntity;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.repository.source.SourceAttachmentRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public class DocumentChatServiceTest {
    private final AiParagraphGenerationProvider provider = mock(AiParagraphGenerationProvider.class);
    private final SourceRepository sourceRepository = mock(SourceRepository.class);
    private final SourceAttachmentRepository attachments = mock(SourceAttachmentRepository.class);
    private final SourceAttachmentStorage storage = mock(SourceAttachmentStorage.class);
    private final DocumentChatService service = new DocumentChatServiceImpl(this.provider, this.sourceRepository,
            this.attachments, this.storage);

    @Test
    public void rejectsMissingSourcesAndPrefersEditedReferenceAnalysis() {
        Map<String, Object> input = Map.of("context", Map.of("sourceIds", List.of(42)));
        assertThatThrownBy(() -> this.service.stream(input, (type, data) -> {}))
                .isInstanceOf(ApiException.class).hasMessage("SOURCE_NOT_FOUND");
        SourceEntity reference = mock(SourceEntity.class);
        when(reference.getId()).thenReturn(42L);
        when(reference.getType()).thenReturn(SourceType.REFERENCE);
        when(reference.getDetails()).thenReturn(Map.of("content", "private original"));
        when(reference.getAnalysisResult()).thenReturn(Map.of("style", "stale analysis"));
        when(reference.getAnalysisEdit()).thenReturn(Map.of("style", "short sentences"));
        when(this.sourceRepository.findOwnedSources(Set.of(42L))).thenReturn(List.of(reference));
        when(this.provider.streamDocumentChat(anyString(), anyString(), any())).thenAnswer(call -> {
            String prompt = call.getArgument(0);
            assertThat(prompt).contains("short sentences", "private original").doesNotContain("stale analysis");
            return """
                    {"type":"question","question":"기간은?","options":[]}
                    """;
        });
        this.service.stream(input, (type, data) -> assertThat(data).containsEntry("allowFreeInput", true));
    }

    /** 조회 결과가 뒤섞여도 선택 순서, 개별 범위와 첨부 이미지 번호가 일치해야 한다. */
    @Test
    public void preservesSelectedOrderScopesAndEditsAcrossReferences() throws Exception {
        SourceEntity layout = reference(73L, "layout-reference", "LAYOUT");
        SourceEntity text = reference(42L, "text-reference", "WRITING_STYLE");
        SourceEntity color = reference(19L, "color-reference", "VISUAL_STYLE");
        when(layout.getAnalysisEdit()).thenReturn(Map.of("layout", "edited layout"));
        when(layout.getAnalysisResult()).thenReturn(Map.of("layout", "discarded layout"));
        when(color.getAnalysisEdit()).thenReturn(null);
        when(color.getAnalysisResult()).thenReturn(Map.of("color", "saved color"));
        when(this.sourceRepository.findOwnedSources(Set.of(19L, 42L, 73L))).thenReturn(List.of(color, layout, text));
        this.attachPng(73L, 31);
        this.attachPng(19L, 59);
        when(this.provider.streamDocumentChat(anyString(), anyString(), any(), any())).thenAnswer(call -> {
            String prompt = call.getArgument(0);
            JsonNode input = JsonMapper.shared().readTree(prompt);
            JsonNode sources = input.path("sources");
            assertThat(input.at("/visual/phase").asString()).isEqualTo("initial");
            assertThat(sources.size()).isEqualTo(3);
            assertThat(sources.at("/0/name").asString()).isEqualTo("layout-reference");
            assertThat(sources.at("/0/details/referenceScopes/0").asString()).isEqualTo("LAYOUT");
            assertThat(sources.at("/0/analysis/layout").asString()).isEqualTo("edited layout");
            assertThat(sources.at("/0/imageNumbers").toString()).isEqualTo("[1]");
            assertThat(sources.at("/1/details/referenceScopes/0").asString()).isEqualTo("WRITING_STYLE");
            assertThat(sources.at("/1/details/content").asString()).isEqualTo("text-reference content");
            assertThat(sources.at("/1/imageNumbers").toString()).isEqualTo("[]");
            assertThat(sources.at("/2/details/referenceScopes/0").asString()).isEqualTo("VISUAL_STYLE");
            assertThat(sources.at("/2/analysis/color").asString()).isEqualTo("saved color");
            assertThat(sources.at("/2/imageNumbers").toString()).isEqualTo("[2]");
            assertThat(prompt).doesNotContain("discarded layout", "storage-key", "base64");
            List<String> imageList = call.getArgument(2);
            assertThat(imageList).hasSize(3);
            List<Integer> widthList = new ArrayList<>();
            for (String image : imageList) {
                byte[] bytes = Base64.getDecoder().decode(image.split(",")[1]);
                widthList.add(ImageIO.read(new ByteArrayInputStream(bytes)).getWidth());
            }
            assertThat(widthList).containsExactly(31, 59, 16);
            return "{\"type\":\"message_delta\",\"text\":\"완료\"}";
        });
        this.service.stream(visualRequest(16, "initial", List.of(73, 42, 19)), (type, data) -> {});
        verify(this.provider, never()).analyzeReference(anyString(), any());
    }

    @Test
    public void usesOnlyCurrentPageForTextOnlyInitialReference() throws Exception {
        SourceEntity text = reference(42L, "text-only", "AUTO");
        when(this.sourceRepository.findOwnedSources(Set.of(42L))).thenReturn(List.of(text));
        when(this.provider.streamDocumentChat(anyString(), anyString(), any(), any())).thenAnswer(call -> {
            String prompt = call.getArgument(0);
            String instructions = call.getArgument(1);
            List<String> imageList = call.getArgument(2);
            assertThat(prompt).contains("text-only content", "AUTO").doesNotContain("base64");
            assertThat(instructions).contains("initial", "분석이 없으면");
            assertThat(imageList).hasSize(1);
            return "{\"type\":\"message_delta\",\"text\":\"완료\"}";
        });
        this.service.stream(visualRequest(16, "initial", List.of(42)), (type, data) -> {});
        verifyNoInteractions(this.storage);
        verify(this.provider, never()).analyzeReference(anyString(), any());
    }

    private static SourceEntity reference(long id, String name, String scope) {
        SourceEntity reference = mock(SourceEntity.class);
        when(reference.getId()).thenReturn(id);
        when(reference.getType()).thenReturn(SourceType.REFERENCE);
        when(reference.getName()).thenReturn(name);
        when(reference.getDetails()).thenReturn(Map.of("content", name + " content", "referenceScopes", List.of(scope)));
        return reference;
    }

    private void attachPng(long sourceId, int width) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, 12, BufferedImage.TYPE_INT_RGB), "png", output);
        SourceAttachmentEntity file = mock(SourceAttachmentEntity.class);
        String key = "storage-key-" + sourceId;
        when(file.getContentType()).thenReturn("image/png");
        when(file.getObjectKey()).thenReturn(key);
        when(file.getSize()).thenReturn((long) output.size());
        when(this.attachments.getAttachments(sourceId)).thenReturn(List.of(file));
        when(this.storage.read(key, null)).thenReturn(new ByteArrayInputStream(output.toByteArray()));
    }

    @Test
    public void sendsPdfBeforeCurrentPageWithoutSeparateReviewAnalysis() throws Exception {
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage());
            document.addPage(new PDPage());
            document.save(pdf);
        }
        SourceEntity reference = mock(SourceEntity.class);
        when(reference.getId()).thenReturn(42L);
        when(reference.getType()).thenReturn(SourceType.REFERENCE);
        when(reference.getDetails()).thenReturn(Map.of("referenceScopes", List.of("LAYOUT")));
        when(this.sourceRepository.findOwnedSources(Set.of(42L))).thenReturn(List.of(reference));
        SourceAttachmentEntity file = mock(SourceAttachmentEntity.class);
        when(file.getSize()).thenReturn((long) pdf.size());
        when(file.getContentType()).thenReturn("application/pdf");
        when(file.getObjectKey()).thenReturn("private-key");
        when(this.attachments.getAttachments(42L)).thenReturn(List.of(file));
        when(this.storage.read("private-key", null)).thenReturn(new ByteArrayInputStream(pdf.toByteArray()));
        when(this.provider.streamDocumentChat(anyString(), anyString(), any(), any())).thenAnswer(call -> {
            String prompt = call.getArgument(0);
            List<String> images = call.getArgument(2);
            assertThat(images).hasSize(3).allMatch(image -> image.startsWith("data:image/jpeg;base64,"));
            byte[] page = Base64.getDecoder().decode(images.getLast().split(",")[1]);
            assertThat(ImageIO.read(new ByteArrayInputStream(page)).getWidth()).isEqualTo(16);
            JsonNode input = JsonMapper.shared().readTree(prompt);
            assertThat(input.at("/visual/phase").asString()).isEqualTo("review");
            assertThat(input.at("/visual/diagnostics/0").asString()).isEqualTo("overflow");
            assertThat(input.path("context").has("visual")).isFalse();
            assertThat(prompt).contains("[1,2]")
                    .doesNotContain("private-key", "base64", "pageImage");
            return "{\"type\":\"message_delta\",\"text\":\"완료\"}";
        });
        List<String> events = new ArrayList<>();
        this.service.stream(visualRequest(16), (type, data) -> events.add(type));
        assertThat(events).containsExactly("message_delta");
        verify(this.provider, never()).analyzeReference(anyString(), any());
    }

    @Test
    public void rejectsOversizedPageBeforeReadingSources() throws Exception {
        Map<String, Object> input = visualRequest(1281);
        assertThatThrownBy(() -> this.service.stream(input, (type, data) -> {}))
                .isInstanceOf(ApiException.class).hasMessage("INVALID_REQUEST");
    }

    @Test
    public void rejectsInvalidDiagnosticsAndImageBeforeLookup() throws Exception {
        Map<String, Object> valid = visualRequest(32);
        Map<?, ?> context = (Map<?, ?>) valid.get("context");
        Map<Object, Object> visual = new HashMap<>((Map<?, ?>) context.get("visual"));
        Map<String, Object> input = new HashMap<>(valid);
        input.put("context", Map.of("sourceIds", List.of(42), "visual", visual));
        for (Object diagnostics : List.of(List.of("a".repeat(161)), Collections.nCopies(21, "x"), List.of(1))) {
            visual.put("diagnostics", diagnostics);
            assertThatThrownBy(() -> this.service.stream(input, (type, data) -> {}))
                    .isInstanceOf(ApiException.class).hasMessage("INVALID_REQUEST");
        }
        visual.put("diagnostics", List.of());
        for (String image : List.of("https://example.invalid", "data:image/jpeg;base64,AAAA",
                "data:image/jpeg;base64," + "A".repeat(700000))) {
            visual.put("pageImage", image);
            assertThatThrownBy(() -> this.service.stream(input, (type, data) -> {}))
                    .isInstanceOf(ApiException.class).hasMessage("INVALID_REQUEST");
        }
        verifyNoInteractions(this.sourceRepository, this.attachments, this.storage, this.provider);
    }

    @ParameterizedTest
    @CsvSource({"image/svg+xml, 100", "image/png, 20971521", "application/pdf, 20971521"})
    public void rejectsUnsupportedOrOversizedAttachmentsBeforeStorage(String contentType, long size) throws Exception {
        SourceEntity reference = mock(SourceEntity.class);
        when(reference.getId()).thenReturn(42L);
        when(reference.getType()).thenReturn(SourceType.REFERENCE);
        when(this.sourceRepository.findOwnedSources(Set.of(42L))).thenReturn(List.of(reference));
        SourceAttachmentEntity file = mock(SourceAttachmentEntity.class);
        when(file.getContentType()).thenReturn(contentType);
        when(file.getSize()).thenReturn(size);
        when(this.attachments.getAttachments(42L)).thenReturn(List.of(file));
        Map<String, Object> input = visualRequest(32);
        assertThatThrownBy(() -> this.service.stream(input, (type, data) -> {}))
                .isInstanceOf(ApiException.class).hasMessage("INVALID_REQUEST");
        verifyNoInteractions(this.storage, this.provider);
    }

    private static Map<String, Object> visualRequest(int width) throws Exception {
        return visualRequest(width, "review", List.of(42));
    }

    private static Map<String, Object> visualRequest(int width, String phase, List<Integer> sourceIdList) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, 10, BufferedImage.TYPE_INT_RGB), "jpeg", output);
        String pageId = UUID.randomUUID().toString();
        String image = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(output.toByteArray());
        return Map.of("selection", Map.of("pageId", pageId), "content", Map.of("pages", List.of(Map.of("pageId", pageId))),
                "context", Map.of("sourceIds", sourceIdList, "visual", Map.of("pageId", pageId, "phase", phase,
                        "diagnostics", List.of("overflow"), "pageImage", image)));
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

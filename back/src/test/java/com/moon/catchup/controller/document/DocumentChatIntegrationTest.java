package com.moon.catchup.controller.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.common.security.SessionToken;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.service.ai.OpenAiParagraphGenerationProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 실제 HTTP와 SSE에서 세션 검증과 AI 추론만 대역으로 교체한다. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"catchup.test.legacy=false", "catchup.documents.enabled=true"})
public class DocumentChatIntegrationTest {
    @LocalServerPort private int port;
    @MockitoBean private SessionToken sessionToken;
    @MockitoBean private OpenAiParagraphGenerationProvider provider;

    @Test
    public void streamsUnsavedDocumentAndRejectsMissingSession(CapturedOutput logs) throws Exception {
        UUID owner = UUID.randomUUID();
        UUID session = UUID.randomUUID();
        when(this.sessionToken.verify("valid")).thenReturn(UserSessionVo.of(owner, "test@example.org",
                UUID.randomUUID(), Instant.now().plusSeconds(600)));
        when(this.provider.streamDocumentChat(anyString(), anyString(), any())).thenAnswer(call -> {
            assertThat(CurrentUser.id()).isEqualTo(owner);
            Consumer<String> accept = call.getArgument(2);
            String output = """
                    {"type":"message_delta","text":"작성 중"}
                    {"type":"document_operation","operation":{"type":"UPDATE_ANSWER","answer":"기획"}}
                    {"type":"question","question":"기간은?","options":["1년","2년"]}
                    """;
            accept.accept(output.substring(0, 8));
            accept.accept(output.substring(8));
            return output;
        }).thenThrow(new ApiException(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED));
        String body = """
                {"sessionId":"%s","requestId":"%s","message":"private-chat-256",
                 "documentType":"COVER_LETTER","content":{"schemaVersion":1,"questions":[]}}
                """.formatted(session, UUID.randomUUID());
        assertThat(this.post(body, false).statusCode()).isEqualTo(401);
        assertThat(this.post("{}", true).statusCode()).isEqualTo(400);
        HttpResponse<String> response = this.post(body, true);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("content-type").orElseThrow()).startsWith("text/event-stream");
        assertThat(response.body()).containsSubsequence("event:started", session.toString(), "event:message_delta",
                "작성 중", "event:edit_started", "event:document_operation", "event:question", "기간은?", "event:completed");
        assertThat(this.post(body, true).body()).contains("event:error", "AI_GENERATION_PLAN_ACCESS_REQUIRED")
                .doesNotContain("event:completed");
        assertThat(logs.getAll()).doesNotContain("private-chat-256");
    }

    private HttpResponse<String> post(String body, boolean authenticated) throws Exception {
        String origin = "http://127.0.0.1:" + this.port;
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(origin + "/api/documents/chat"))
                .timeout(Duration.ofSeconds(10)).header("Origin", origin).header("X-Catchup-Request", "1")
                .header("Content-Type", "application/json").header("Accept", "text/event-stream, application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (authenticated) request.header("Cookie", SessionToken.COOKIE + "=valid");
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}

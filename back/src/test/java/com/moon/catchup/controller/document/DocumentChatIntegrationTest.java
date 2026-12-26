package com.moon.catchup.controller.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.common.security.SessionToken;
import com.moon.catchup.domain.auth.SessionEntity;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.repository.auth.SessionRepository;
import com.moon.catchup.service.ai.OpenAiParagraphGenerationProvider;
import com.moon.catchup.service.auth.AuthService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 격리 DB와 실제 인증 쿠키로 HTTP 스트림을 검증하고 AI 추론은 대역으로 교체한다. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"catchup.test.legacy=false", "catchup.documents.enabled=true"})
public class DocumentChatIntegrationTest {
    @LocalServerPort private int port;
    @Autowired private SessionToken sessionToken;
    @Autowired private AuthService authService;
    @Autowired private SessionRepository sessionRepository;
    @MockitoBean private OpenAiParagraphGenerationProvider provider;

    @Test
    public void streamsUnsavedDocumentAndRejectsMissingSession(CapturedOutput logs) throws Exception {
        UUID owner = this.createOwner();
        UUID session = UUID.randomUUID();
        String token = this.createToken(owner, 600);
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
        assertThat(this.post(body, null).statusCode()).isEqualTo(401);
        assertThat(this.post("{}", token).statusCode()).isEqualTo(400);
        HttpResponse<String> response = this.post(body, token);
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("content-type").orElseThrow()).startsWith("text/event-stream");
        assertThat(response.body()).containsSubsequence("event:started", session.toString(), "event:message_delta",
                "작성 중", "event:edit_started", "event:document_operation", "event:question", "기간은?", "event:completed");
        assertThat(this.post(body, token).body()).contains("event:error", "AI_GENERATION_PLAN_ACCESS_REQUIRED")
                .doesNotContain("event:completed");
        assertThat(logs.getAll()).doesNotContain("private-chat-256");
    }

    @Test
    public void logoutStopsOnlyTheRevokedLogin() throws Exception {
        this.verifySessionEnd(true);
    }

    @Test
    public void expiryStopsAnIdleStreamWithoutAnotherDelta() throws Exception {
        this.verifySessionEnd(false);
    }

    private void verifySessionEnd(boolean logout) throws Exception {
        UUID owner = this.createOwner();
        String otherToken = this.createToken(owner, 600);
        CountDownLatch waiting = new CountDownLatch(2);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch releaseOther = new CountDownLatch(1);
        when(this.provider.streamDocumentChat(anyString(), anyString(), any())).thenAnswer(call -> {
            Consumer<String> accept = call.getArgument(2);
            String first = "{\"type\":\"message_delta\",\"text\":\"first\"}\n";
            accept.accept(first);
            waiting.countDown();
            try {
                if (!releaseOther.await(12, TimeUnit.SECONDS)) throw new IllegalStateException();
            } catch (InterruptedException cancelled) {
                interrupted.countDown();
            }
            String late = "{\"type\":\"message_delta\",\"text\":\"late\"}\n";
            accept.accept(late);
            return first + late;
        });
        UUID editor = UUID.randomUUID();
        String body = """
                {"sessionId":"%s","requestId":"%s","message":"test",
                 "documentType":"COVER_LETTER","content":{"schemaVersion":1,"questions":[]}}
                """;
        try (HttpClient client = HttpClient.newHttpClient()) {
            String token = this.createToken(owner, logout ? 600 : 4);
            CompletableFuture<HttpResponse<String>> target = client.sendAsync(
                    this.request(body.formatted(editor, UUID.randomUUID()), token), HttpResponse.BodyHandlers.ofString());
            CompletableFuture<HttpResponse<String>> other = client.sendAsync(
                    this.request(body.formatted(editor, UUID.randomUUID()), otherToken), HttpResponse.BodyHandlers.ofString());
            try {
                assertThat(waiting.await(5, TimeUnit.SECONDS)).isTrue();
                if (logout) {
                    String origin = "http://127.0.0.1:" + this.port;
                    HttpRequest signOut = HttpRequest.newBuilder(URI.create(origin + "/api/auth/logout"))
                            .timeout(Duration.ofSeconds(5)).header("Origin", origin).header("X-Catchup-Request", "1")
                            .header("Cookie", SessionToken.COOKIE + "=" + token)
                            .POST(HttpRequest.BodyPublishers.noBody()).build();
                    assertThat(client.send(signOut, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
                }
                assertThat(interrupted.await(6, TimeUnit.SECONDS)).isTrue();
                HttpResponse<String> stopped = target.get(2, TimeUnit.SECONDS);
                assertThat(stopped.statusCode()).isEqualTo(200);
                assertThat(stopped.body()).contains("event:started", "first")
                        .doesNotContain("late", "event:completed", "event:error");
                assertThat(other.isDone()).isFalse();
            } finally {
                releaseOther.countDown();
            }
            assertThat(other.get(3, TimeUnit.SECONDS).body()).containsSubsequence("first", "late", "event:completed");
            assertThat(this.post(body.formatted(editor, UUID.randomUUID()), token).statusCode()).isEqualTo(401);
        }
    }

    private UUID createOwner() {
        return this.authService.signup(UUID.randomUUID() + "@example.test", UUID.randomUUID().toString(), null).getUserId();
    }

    private String createToken(UUID owner, long lifetimeSeconds) {
        Instant expiry = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(lifetimeSeconds);
        UUID sessionId = UUID.randomUUID();
        this.sessionRepository.save(SessionEntity.builder().sessionId(sessionId).userId(owner).expiresAt(expiry).build());
        return this.sessionToken.issue(UserSessionVo.of(owner, null, sessionId, expiry));
    }

    private HttpRequest request(String body, String token) {
        String origin = "http://127.0.0.1:" + this.port;
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(origin + "/api/documents/chat"))
                .timeout(Duration.ofSeconds(10)).header("Origin", origin).header("X-Catchup-Request", "1")
                .header("Content-Type", "application/json").header("Accept", "text/event-stream, application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) request.header("Cookie", SessionToken.COOKIE + "=" + token);
        return request.build();
    }

    private HttpResponse<String> post(String body, String token) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(this.request(body, token), HttpResponse.BodyHandlers.ofString());
        }
    }
}

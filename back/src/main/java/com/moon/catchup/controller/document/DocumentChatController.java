package com.moon.catchup.controller.document;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.document.dto.DocumentChatRequest;
import com.moon.catchup.service.document.DocumentChatService;
import jakarta.validation.Valid;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 요청자의 인증 범위를 유지하며 한 턴의 문서 대화를 SSE로 전송한다. */
@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(name = "catchup.documents.enabled", havingValue = "true")
public class DocumentChatController implements DocumentChatDocs {
    private final DocumentChatService documentChatService;

    /** 문서 AI 대화. {@inheritDoc} */
    @Override
    @PostMapping(value = "/api/documents/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@Valid @RequestBody DocumentChatRequest request) {
        UUID userId = CurrentUser.id();
        if (userId == null) throw new ApiException(ErrorCode.UNAUTHENTICATED);
        Map<String, Object> input = new HashMap<>();
        input.put("documentType", request.getDocumentType());
        input.put("message", request.getMessage());
        input.put("content", request.getContent());
        input.put("context", request.getContext());
        input.put("selection", request.getSelection());
        input.put("history", request.getHistory());

        SseEmitter emitter = new SseEmitter(250_000L);
        Thread worker = Thread.ofVirtual().unstarted(() -> CurrentUser.runAs(userId,
                () -> this.stream(request, input, emitter)));
        emitter.onTimeout(worker::interrupt);
        emitter.onError(error -> worker.interrupt());
        emitter.onCompletion(worker::interrupt);
        worker.start();
        return emitter;
    }

    private void stream(DocumentChatRequest request, Map<String, Object> input, SseEmitter emitter) {
        try {
            send(emitter, request, "started", Map.of());
            try {
                this.documentChatService.stream(input, (type, data) -> send(emitter, request, type, data));
            } catch (RuntimeException failure) {
                if (failure instanceof UncheckedIOException || Thread.currentThread().isInterrupted()) return;
                ErrorCode code = failure instanceof ApiException api ? api.getCode() : ErrorCode.AI_GENERATION_UNAVAILABLE;
                send(emitter, request, "error", Map.of("code", code.name()));
                return;
            }
            send(emitter, request, "completed", Map.of());
        } catch (UncheckedIOException | IllegalStateException disconnected) {
            // 서블릿 컨테이너가 끊어진 연결을 정리한다.
        } finally {
            emitter.complete();
        }
    }

    private static void send(SseEmitter emitter, DocumentChatRequest request, String type, Map<String, Object> data) {
        Map<String, Object> payload = new HashMap<>(data);
        payload.put("sessionId", request.getSessionId());
        payload.put("requestId", request.getRequestId());
        try {
            emitter.send(SseEmitter.event().name(type).data(payload, MediaType.APPLICATION_JSON));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}

package com.moon.catchup.controller.document;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.document.dto.DocumentChatRequest;
import com.moon.catchup.domain.auth.SessionRevoked;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.service.auth.AuthService;
import com.moon.catchup.service.document.DocumentChatService;
import jakarta.validation.Valid;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.transaction.event.TransactionalEventListener;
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
    private final AuthService authService;
    private final Set<ChatStream> activeStreams = ConcurrentHashMap.newKeySet();

    /**
     * 세션 폐기가 커밋되면 해당 로그인으로 시작한 요청만 종료한다.
     * @param event 폐기된 인증 세션
     */
    @TransactionalEventListener
    public void onSessionRevoked(SessionRevoked event) {
        for (ChatStream stream : this.activeStreams) {
            if (event.sessionId().equals(stream.session.getSessionId())) stream.close();
        }
    }

    /** 문서 AI 대화. {@inheritDoc} */
    @Override
    @PostMapping(value = "/api/documents/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@Valid @RequestBody DocumentChatRequest request) {
        UserSessionVo session = CurrentUser.session();
        if (session == null || session.getSessionId() == null || session.getExpiresAt() == null) {
            throw new ApiException(ErrorCode.UNAUTHENTICATED);
        }
        Map<String, Object> input = new HashMap<>();
        input.put("documentType", request.getDocumentType());
        input.put("message", request.getMessage());
        input.put("content", request.getContent());
        input.put("context", request.getContext());
        input.put("selection", request.getSelection());
        input.put("history", request.getHistory());

        ChatStream stream = new ChatStream(session, request, input);
        this.activeStreams.add(stream);
        try {
            // 쿠키 검증과 구독 등록 사이에 폐기된 세션도 거절한다.
            if (!this.authService.isActive(session.getSessionId(), session.getUserId())
                    || !Instant.now().isBefore(session.getExpiresAt())) {
                throw new ApiException(ErrorCode.UNAUTHENTICATED);
            }
            stream.start();
            return stream.emitter;
        } catch (RuntimeException failure) {
            stream.close();
            throw failure;
        }
    }

    /** 편집 세션과 별개로 요청 당시 로그인과 작업 스레드의 수명을 관리한다. */
    private final class ChatStream {
        private final UserSessionVo session;
        private final DocumentChatRequest request;
        private final SseEmitter emitter = new SseEmitter(250_000L);
        private volatile boolean closed;
        private final Thread expiry = Thread.ofVirtual().unstarted(this::awaitExpiry);
        private final Thread worker;

        /**
         * 인증 세션과 대화 요청을 작업 시작 전에 고정한다.
         * @param session 요청 당시 인증 세션
         * @param request 응답에 포함할 편집 세션과 요청 식별자의 출처
         * @param input 대화 서비스 입력
         */
        private ChatStream(UserSessionVo session, DocumentChatRequest request, Map<String, Object> input) {
            this.session = session;
            this.request = request;
            this.worker = Thread.ofVirtual().unstarted(() -> CurrentUser.runAs(this.session.getUserId(),
                    () -> this.stream(input)));
        }

        /** 취소 콜백을 먼저 연결하고 응답이 없는 동안에도 만료를 감시한다. */
        private synchronized void start() {
            if (this.closed) return;
            this.emitter.onTimeout(this::close);
            this.emitter.onError(error -> this.close());
            this.emitter.onCompletion(this::close);
            this.expiry.start();
            this.worker.start();
        }

        /** AI 응답이 없어도 인증 만료 시점에 스트림을 닫는다. */
        private void awaitExpiry() {
            try {
                while (Instant.now().isBefore(this.session.getExpiresAt())) {
                    Thread.sleep(Duration.between(Instant.now(), this.session.getExpiresAt()));
                }
                this.close();
            } catch (InterruptedException finished) {
                Thread.currentThread().interrupt();
            }
        }

        /** 종료를 먼저 표시해 인터럽트를 무시한 AI 콜백도 차단한다. */
        private void close() {
            synchronized (this) {
                if (this.closed) return;
                this.closed = true;
            }
            DocumentChatController.this.activeStreams.remove(this);
            if (this.worker != Thread.currentThread()) this.worker.interrupt();
            if (this.expiry != Thread.currentThread()) this.expiry.interrupt();
            this.emitter.complete();
        }

        /**
         * 스트림이 유효한 동안만 대화 결과와 종료 이벤트를 전달한다.
         * @param input 요청 당시 문서와 대화 입력
         */
        private void stream(Map<String, Object> input) {
            try {
                this.send("started", Map.of());
                try {
                    DocumentChatController.this.documentChatService.stream(input, this::send);
                } catch (RuntimeException failure) {
                    if (failure instanceof UncheckedIOException || failure instanceof CancellationException
                            || Thread.currentThread().isInterrupted()) return;
                    ErrorCode code = failure instanceof ApiException api ? api.getCode() : ErrorCode.AI_GENERATION_UNAVAILABLE;
                    this.send("error", Map.of("code", code.name()));
                    return;
                }
                this.send("completed", Map.of());
            } catch (UncheckedIOException | IllegalStateException disconnected) {
                // 연결 종료 또는 세션 만료 후에는 오류 이벤트도 보내지 않는다.
            } finally {
                this.close();
            }
        }

        /**
         * 매 이벤트 전송 직전에 종료 상태와 만료 시각을 확인한다.
         * @param type SSE 이벤트 이름
         * @param data 이벤트별 데이터
         * @throws CancellationException 요청이 종료되었거나 인증이 만료된 경우
         * @throws UncheckedIOException 응답 쓰기에 실패한 경우
         */
        private void send(String type, Map<String, Object> data) {
            Map<String, Object> payload = new HashMap<>(data);
            payload.put("sessionId", this.request.getSessionId());
            payload.put("requestId", this.request.getRequestId());
            if (this.closed || !Instant.now().isBefore(this.session.getExpiresAt())) {
                throw new CancellationException();
            }
            try {
                this.emitter.send(SseEmitter.event().name(type).data(payload, MediaType.APPLICATION_JSON));
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
        }
    }
}

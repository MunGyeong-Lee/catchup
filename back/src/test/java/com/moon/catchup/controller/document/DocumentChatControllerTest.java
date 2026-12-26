package com.moon.catchup.controller.document;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.document.dto.DocumentChatRequest;
import com.moon.catchup.domain.auth.SessionRevoked;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.service.auth.AuthService;
import com.moon.catchup.service.document.DocumentChatService;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

/** 요청 인증과 구독 등록 사이의 폐기 및 작업 스레드 밖의 지연 콜백을 검증한다. */
public class DocumentChatControllerTest {
    private final AuthService authService = mock(AuthService.class);
    private final UserSessionVo session = UserSessionVo.of(UUID.randomUUID(), null,
            UUID.randomUUID(), Instant.now().plusSeconds(60));

    @AfterEach
    public void clearSession() {
        SecurityContextHolder.clearContext();
    }

    @Test
    public void rejectsSessionRevokedBeforeRegistration() {
        CurrentUser.authenticate(this.session);
        DocumentChatService service = mock(DocumentChatService.class);
        DocumentChatController controller = new DocumentChatController(service, this.authService);
        assertThatThrownBy(() -> controller.chat(new DocumentChatRequest()))
                .isInstanceOf(ApiException.class).extracting("code").isEqualTo(ErrorCode.UNAUTHENTICATED);
        verifyNoInteractions(service);
    }

    @Test
    public void rejectsLateCallbackEvenFromAnUninterruptedThread() throws Exception {
        CurrentUser.authenticate(this.session);
        when(this.authService.isActive(this.session.getSessionId(), this.session.getUserId())).thenReturn(true);
        CompletableFuture<BiConsumer<String, Map<String, Object>>> callback = new CompletableFuture<>();
        CountDownLatch release = new CountDownLatch(1);
        DocumentChatController controller = new DocumentChatController((input, emit) -> {
            callback.complete(emit);
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
            }
        }, this.authService);
        try {
            controller.chat(new DocumentChatRequest());
            BiConsumer<String, Map<String, Object>> emit = callback.get(3, TimeUnit.SECONDS);
            controller.onSessionRevoked(new SessionRevoked(this.session.getSessionId()));
            assertThatThrownBy(() -> emit.accept("message_delta", Map.of("text", "late")))
                    .isInstanceOf(CancellationException.class);
        } finally {
            release.countDown();
        }
    }
}

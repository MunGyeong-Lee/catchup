package com.moon.catchup.service.ai;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import lombok.Getter;

/**
 * 브라우저 인증 한 건의 콜백과 취소를 조율한다.
 *
 * <p>제공자 응답과 사용자 취소 중 먼저 완료된 결과만 사용한다. 취소가 이기면
 * 리스너와 설치 잠금을 정리한 뒤에만 다음 요청을 받을 수 있다.
 */
public final class AiSignInAttempt {
    @Getter
    private final UUID id = UUID.randomUUID();
    @Getter
    private final long expiresAt;
    @Getter
    private final CompletableFuture<Map<String, String>> callback = new CompletableFuture<>();
    private final CountDownLatch released = new CountDownLatch(1);

    /**
     * 인증 접수 시점에 만료 시각을 고정한다.
     * @param timeout 브라우저 응답 대기 한도
     */
    public AiSignInAttempt(Duration timeout) {
        this.expiresAt = System.currentTimeMillis() + timeout.toMillis();
    }

    /**
     * 아직 응답하지 않은 인증만 취소하고 설치 잠금 해제를 기다린다.
     * @throws InterruptedException 정리 대기가 중단된 경우
     * @throws IllegalStateException 정리 완료를 확인하지 못한 경우
     */
    public void cancel() throws InterruptedException {
        if (this.callback.completeExceptionally(new AiSignInCanceledException())
                && !this.released.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Sign-in cleanup timed out.");
        }
    }

    /** 설치 잠금 해제를 취소 요청에 알린다. */
    public void release() {
        this.released.countDown();
    }
}

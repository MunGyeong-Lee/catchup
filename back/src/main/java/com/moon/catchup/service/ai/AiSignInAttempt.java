package com.moon.catchup.service.ai;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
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
    @Getter
    private final UUID sessionId;
    private final BooleanSupplier sessionActive;
    private final CountDownLatch released = new CountDownLatch(1);

    /**
     * 인증 접수 시점에 만료 시각을 고정한다.
     * @param timeout 브라우저 응답 대기 한도
     */
    public AiSignInAttempt(Duration timeout) {
        this(timeout, null, () -> true);
    }

    /**
     * 로그인 작업을 시작한 세션의 수명 안에서만 자격을 교체한다.
     * @param timeout 콜백 대기 시간과 계정 세션의 잔여 시간 중 짧은 값
     * @param sessionId 작업을 시작한 세션 식별자
     * @param sessionActive 로그아웃 또는 세션 만료 여부를 확인하는 함수
     */
    public AiSignInAttempt(Duration timeout, UUID sessionId, BooleanSupplier sessionActive) {
        this.expiresAt = System.currentTimeMillis() + timeout.toMillis();
        this.sessionId = sessionId;
        this.sessionActive = sessionActive;
    }

    /**
     * 로그아웃 후 늦게 도착한 인증 결과는 저장하지 않는다.
     * @throws AiSignInCanceledException 작업을 시작한 세션이 유효하지 않은 경우
     */
    public void checkSession() {
        if (!this.sessionActive.getAsBoolean()) throw new AiSignInCanceledException();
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

package com.moon.catchup.controller.generation;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.generation.dto.GenerationJobSummaryResponse;
import com.moon.catchup.domain.auth.SessionRevoked;
import com.moon.catchup.domain.generation.GenerationJobChanged;
import com.moon.catchup.domain.generation.GenerationJobSummaryVo;
import com.moon.catchup.service.auth.AuthService;
import com.moon.catchup.service.generation.GenerationJobQueryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 로그인 사용자별 생성 작업의 커밋 알림을 SSE 연결에 전달한다.
 *
 * <p>작업을 커밋하는 스레드는 변경 신호만 남긴다. 연결별 가상 스레드 하나가 재전송과 실시간 전송을
 * 직렬화한다. 여러 신호가 쌓이면 한 번의 조회로 합치며 대기 중에는 DB를 조회하지 않는다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class GenerationJobEventStream {
    private static final long CONNECTION_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(30);
    private static final long HEARTBEAT_SECONDS = 15;
    private final GenerationJobQueryService generationJobQueryService;
    private final AuthService authService;
    private final Set<Subscription> subscriptions = ConcurrentHashMap.newKeySet();
    /** 새 구독마다 독립적으로 전송하며 종료 시 구독을 닫고 대기 중인 가상 스레드를 중단한다. */
    private final ExecutorService streamExecutor = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("generation-events-", 1).factory());

    /**
     * 처음에는 현재 순번을 기준으로 삼고 재연결 시에는 수신한 순번 이후의 변경을 먼저 보낸다.
     * 기준 조회와 전송 사이의 커밋도 복구하도록 신호 수신을 등록한 뒤 변경분을 다시 확인한다.
     * @param after 마지막 수신 순번 또는 첫 연결이면 null
     * @return 구독이 활성화된 응답
     */
    public SseEmitter subscribe(Long after) {
        UUID requesterId = this.generationJobQueryService.getRequesterId().orElse(null);
        long current = requesterId == null ? 0 : this.generationJobQueryService.getLastEventId(requesterId);
        long cursor = after == null ? current : Math.min(current, after);
        Subscription subscription = new Subscription(requesterId, cursor);
        this.subscriptions.add(subscription);
        this.streamExecutor.execute(CurrentUser.id() == null ? subscription::send
                : () -> CurrentUser.runAs(requesterId, subscription::send));
        return subscription.emitter;
    }

    /**
     * 롤백한 작업은 생략하고 같은 사용자의 모든 탭에 조회 신호를 남긴다.
     * @param event 상태가 커밋된 작업의 요청자
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onChange(GenerationJobChanged event) {
        for (Subscription subscription : this.subscriptions) {
            if (event.requesterId().equals(subscription.requesterId)) subscription.signal.offer(true);
        }
    }

    /**
     * 로그아웃한 한 세션에서 연 모든 탭을 종료하고 다른 로그인 세션의 연결은 유지한다.
     * @param event 서버에서 폐기한 세션
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onLogout(SessionRevoked event) {
        for (Subscription subscription : this.subscriptions) {
            if (event.sessionId().equals(subscription.sessionId)) subscription.finish();
        }
    }

    /** 서버가 활성 요청의 종료를 기다리기 전에 구독 응답과 전송 대기를 해제한다. */
    @EventListener(ContextClosedEvent.class)
    public void shutdown() {
        for (Subscription subscription : this.subscriptions) subscription.finish();
        this.streamExecutor.shutdownNow();
    }

    /** 하나의 SSE 응답에서 전송을 완료한 순번과 다음 변경 신호를 관리한다. */
    private final class Subscription {
        private final UUID requesterId;
        private final UUID sessionId = CurrentUser.sessionId();
        private final Instant expiresAt = CurrentUser.expiresAt();
        private final SseEmitter emitter = new SseEmitter(CONNECTION_TIMEOUT_MILLIS);
        private final ArrayBlockingQueue<Boolean> signal = new ArrayBlockingQueue<>(1);
        private long cursor;
        private volatile boolean closed;

        /**
         * 브라우저 종료와 타임아웃, 오류에 동일한 정리 동작을 등록한다.
         * @param requesterId 본인 확인이 끝난 로그인 사용자 또는 최초 방문이면 null
         * @param cursor 최초로 읽을 변경 순번의 하한
         */
        private Subscription(UUID requesterId, long cursor) {
            this.requesterId = requesterId;
            this.cursor = cursor;
            this.emitter.onCompletion(this::close);
            this.emitter.onTimeout(this::close);
            this.emitter.onError(error -> this.close());
        }

        /** 이전 변경분을 전달한 뒤 준비 완료를 알리고, 변경 신호가 없으면 연결 확인용 주석만 보낸다. */
        private void send() {
            try {
                this.sendChanges();
                if (this.ended()) return;
                this.emitter.send(SseEmitter.event().name("ready").id(Long.toString(this.cursor))
                        .data(Long.toString(this.cursor)));
                while (!this.ended()) {
                    long waitMillis = TimeUnit.SECONDS.toMillis(HEARTBEAT_SECONDS);
                    if (this.expiresAt != null) {
                        waitMillis = Math.min(waitMillis, Duration.between(Instant.now(), this.expiresAt).toMillis());
                    }
                    Boolean changed = this.signal.poll(waitMillis, TimeUnit.MILLISECONDS);
                    if (this.ended()) break;
                    if (changed == null) this.emitter.send(SseEmitter.event().comment("heartbeat"));
                    else this.sendChanges();
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } catch (IOException exception) {
                // 클라이언트 연결을 잃으면 서블릿 컨테이너가 비동기 요청을 종료한다.
                log.debug("Generation event stream disconnected");
            } catch (RuntimeException exception) {
                if (!this.closed) {
                    log.warn("Generation event stream ended exceptionType={}", exception.getClass().getSimpleName());
                    this.emitter.complete();
                }
            } finally {
                this.close();
            }
        }

        /**
         * 마지막으로 전송에 성공한 순번 이후만 읽으며 각 조회 트랜잭션을 종료하고 네트워크에 쓴다.
         * @throws IOException 브라우저 연결을 잃거나 전송할 수 없는 경우
         */
        private void sendChanges() throws IOException {
            if (this.requesterId == null) return;
            while (!this.ended()) {
                if (this.sessionId != null
                        && !GenerationJobEventStream.this.authService.isActive(this.sessionId, this.requesterId)) {
                    this.finish();
                    return;
                }
                List<GenerationJobSummaryVo> jobList = GenerationJobEventStream.this.generationJobQueryService
                        .getChanges(this.requesterId, this.cursor);
                for (GenerationJobSummaryVo job : jobList) {
                    if (this.ended()) return;
                    this.emitter.send(SseEmitter.event().id(Long.toString(job.getEventId())).name("job")
                            .data(GenerationJobSummaryResponse.from(job), MediaType.APPLICATION_JSON));
                    this.cursor = job.getEventId();
                }
                if (jobList.size() < GenerationJobQueryService.EVENT_BATCH_SIZE) return;
            }
        }

        /** @return 종료된 응답이거나 세션이 만료되어 전송을 중지해야 하는지 여부 */
        private boolean ended() {
            if (!this.closed && this.expiresAt != null && !Instant.now().isBefore(this.expiresAt)) this.finish();
            return this.closed;
        }

        /** 보안 세션의 수명이 끝나면 대기와 HTTP 응답을 모두 종료한다. */
        private void finish() {
            this.close();
            this.emitter.complete();
        }

        /** 더 이상 변경 신호를 받지 않고 전송 스레드의 대기를 해제한다. */
        private void close() {
            this.closed = true;
            GenerationJobEventStream.this.subscriptions.remove(this);
            this.signal.offer(false);
        }
    }
}

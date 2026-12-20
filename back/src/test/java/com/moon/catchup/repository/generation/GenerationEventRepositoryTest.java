package com.moon.catchup.repository.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 동시에 끝나는 작업의 이벤트 번호가 요청자별 커밋 순서를 따르는지 검증한다. */
@SpringBootTest
public class GenerationEventRepositoryTest {
    @Autowired private GenerationEventRepository generationEventRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    /**
     * 첫 트랜잭션의 커밋 전에는 다른 요청자만 순번을 받아 전송할 수 있다.
     * @throws Exception 테스트 작업 대기 중 인터럽트되거나 DB 호출이 실패한 경우
     */
    @Test
    public void serializesOnlyOneRequesterUntilCommit() throws Exception {
        UUID owner = UUID.randomUUID();
        TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);
        AtomicLong first = new AtomicLong();
        CountDownLatch started = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Long> following = transaction.execute(status -> {
                first.set(this.generationEventRepository.nextEventId(owner));
                Future<Long> sameOwner = executor.submit(() -> transaction.execute(other -> {
                    started.countDown();
                    return this.generationEventRepository.nextEventId(owner);
                }));
                Future<Long> otherOwner = executor.submit(() -> transaction.execute(other ->
                        this.generationEventRepository.nextEventId(UUID.randomUUID())));
                try {
                    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                    assertThat(otherOwner.get(5, TimeUnit.SECONDS)).isGreaterThan(first.get());
                    assertThatThrownBy(() -> sameOwner.get(150, TimeUnit.MILLISECONDS))
                            .isInstanceOf(TimeoutException.class);
                } catch (Exception exception) {
                    throw new AssertionError(exception);
                }
                return sameOwner;
            });
            assertThat(following.get(5, TimeUnit.SECONDS)).isGreaterThan(first.get());
        }
    }
}

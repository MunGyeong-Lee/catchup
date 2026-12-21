package com.moon.catchup.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo;
import com.moon.catchup.domain.ai.AiConnectionManagementVo;
import com.moon.catchup.domain.ai.AiConnectionOperationStatus;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.domain.auth.SessionRevoked;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository.LockedInstallation;
import com.moon.catchup.repository.ai.LocalAiConnectionCredentialRepository;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import com.moon.catchup.service.auth.AuthService;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.security.core.context.SecurityContextHolder;

/** 같은 OS 계정에서 실행해도 인증 파일과 비동기 로그인 진행 상태는 Catchup 사용자별로 분리된다. */
public class AiUserIsolationTest {
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    @TempDir private Path temporaryDirectory;

    /** 다른 테스트의 설치 사용자에 영향을 주지 않도록 인증 주체를 비운다. */
    @AfterEach
    public void clearUser() {
        SecurityContextHolder.clearContext();
    }

    /**
     * 탈퇴한 사용자의 인증 파일만 지우고 반복 정리할 수 있다.
     * @throws IOException 임시 디렉터리 정리 실패
     */
    @Test
    public void deletesOnlyWithdrawnCredentials() throws IOException {
        LocalAiConnectionCredentialRepository repository =
                new LocalAiConnectionCredentialRepository(this.temporaryDirectory.resolve("connections"));
        this.login(this.first);
        try (LockedInstallation lock = repository.tryLockInstallation().orElseThrow()) {
            lock.getOrCreate();
            assertThat(repository.isManaging(this.first)).isTrue();
        }
        this.login(this.second);
        try (LockedInstallation lock = repository.tryLockInstallation().orElseThrow()) {
            lock.getOrCreate();
        }
        repository.deleteCredentials(this.first);
        repository.deleteCredentials(this.first);
        assertThat(repository.loadInstallation()).isPresent();
        this.login(this.first);
        assertThat(repository.loadInstallation()).isEmpty();
    }

    /** 이전 설치를 승계하지 않고 다른 사용자와 같은 UUID의 연결을 사용해도 각자의 자격만 읽는다. */
    @Test
    public void separatesFilesAndInstallationLocks() throws InterruptedException {
        LocalAiConnectionCredentialRepository repository =
                new LocalAiConnectionCredentialRepository(this.temporaryDirectory.resolve("connections"));
        UUID connectionId = UUID.randomUUID();
        try (LockedInstallation legacy = repository.tryLockInstallation().orElseThrow()) {
            legacy.save(AiInstallationConnectionVo.of(legacy.getOrCreate().getLocalUserId(), connectionId));
        }
        this.login(this.first);
        assertThat(repository.loadInstallation()).isEmpty();
        try (LockedInstallation firstLock = repository.tryLockInstallation().orElseThrow()) {
            assertThat(firstLock.getOrCreate().getLocalUserId()).isEqualTo(this.first);
            firstLock.save(AiInstallationConnectionVo.of(this.first, connectionId));
            assertThat(repository.tryLockInstallation()).isEmpty();
            AiAccountIdentityVo identity = AiAccountIdentityVo.of(connectionId, this.first, "issuer", "subject", "client");
            AiConnectionCredentialsVo saved = AiConnectionCredentialsVo.withoutTokens(identity,
                    AiConnectionCredentialsVo.State.REVOKED);
            repository.withLock(connectionId, connection -> {
                connection.save(saved);
                return null;
            });
            this.login(this.second);
            assertThat(repository.loadInstallation()).isEmpty();
            assertThat(repository.loadConnection(connectionId)).isEmpty();
            try (LockedInstallation secondLock = repository.tryLockInstallation().orElseThrow()) {
                assertThat(secondLock.getOrCreate().getLocalUserId()).isEqualTo(this.second);
                assertThatThrownBy(() -> secondLock.save(AiInstallationConnectionVo.of(this.first, connectionId)))
                        .isInstanceOf(IllegalStateException.class);
                assertThatThrownBy(() -> repository.withLock(connectionId, connection -> {
                    connection.save(saved);
                    return null;
                })).isInstanceOf(IllegalStateException.class);
            }
        }
        this.login(this.first);
        assertThat(repository.loadInstallation().orElseThrow().getConnectionId()).isEqualTo(connectionId);
        assertThat(repository.loadConnection(connectionId).orElseThrow().getIdentity().getLocalUserId()).isEqualTo(this.first);
    }

    /** 비동기 로그인 창과 취소는 같은 사용자에게만 보이며 로그아웃은 시작 세션에만 적용된다. */
    @Test
    public void separatesConcurrentSignInsAndCancelsOnlyRevokedSession() throws InterruptedException {
        LocalAiConnectionCredentialRepository repository =
                new LocalAiConnectionCredentialRepository(this.temporaryDirectory.resolve("connections"));
        AiAccountConnectionService connector = mock(AiAccountConnectionService.class);
        ArrayBlockingQueue<UUID> started = new ArrayBlockingQueue<>(2);
        when(connector.signIn(any(), any(), any())).thenAnswer(invocation -> {
            started.add(CurrentUser.id());
            AiSignInAttempt attempt = invocation.getArgument(2);
            try {
                attempt.getCallback().get(10, TimeUnit.SECONDS);
            } catch (ExecutionException exception) {
                throw exception.getCause();
            }
            throw new IllegalStateException("Unexpected approval");
        });
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
        AiConnectionManagementServiceImpl management = new AiConnectionManagementServiceImpl(connector, repository,
                mock(GenerationJobRepository.class), mock(AiConnectionBrowser.class),
                new OpenAiConnectionSettings("isolated", Duration.ofSeconds(30)), factory.getBeanProvider(AuthService.class));
        try {
            UUID firstSession = this.login(this.first);
            AiConnectionManagementVo one = management.startSignIn();
            assertThat(started.poll(3, TimeUnit.SECONDS)).isEqualTo(this.first);
            this.login(this.second);
            assertThat(management.cancelSignIn(one.getSignInId()).getOperationStatus())
                    .isEqualTo(AiConnectionOperationStatus.IDLE);
            AiConnectionManagementVo two = management.startSignIn();
            assertThat(started.poll(3, TimeUnit.SECONDS)).isEqualTo(this.second);
            management.onLogout(new SessionRevoked(firstSession));
            assertThat(management.getStatus().getSignInId()).isEqualTo(two.getSignInId());
            management.cancelSignIn(two.getSignInId());
            this.login(this.first);
            Awaitility.await().pollInSameThread().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
                    assertThat(management.getStatus().getOperationStatus()).isEqualTo(AiConnectionOperationStatus.CANCELED));
        } finally {
            management.stopSignInExecutor();
        }
    }

    /** 운영 저장소는 현재 인증 주체가 없을 때 설치 파일을 읽거나 새로 만들지 않는다. */
    @Test
    public void neverFallsBackToLocalFilesWithoutUser() {
        LocalAiConnectionCredentialRepository repository = new LocalAiConnectionCredentialRepository();
        assertThat(repository.loadInstallation()).isEmpty();
        assertThat(repository.loadConnection(UUID.randomUUID())).isEmpty();
        assertThatThrownBy(repository::tryLockInstallation).isInstanceOf(IllegalStateException.class);
    }

    /**
     * 테스트 스레드에 지정한 계정의 세션을 설정한다.
     * @param userId 계정 식별자
     * @return 세션 식별자
     */
    private UUID login(UUID userId) {
        UUID sessionId = UUID.randomUUID();
        CurrentUser.authenticate(UserSessionVo.of(userId, "test@example.org", sessionId, Instant.now().plusSeconds(60)));
        return sessionId;
    }
}

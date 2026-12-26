package com.moon.catchup.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.common.security.SessionToken;
import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo;
import com.moon.catchup.domain.ai.AiConnectionManagementVo;
import com.moon.catchup.domain.ai.AiConnectionOperationStatus;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.domain.auth.SessionRevoked;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository.LockedInstallation;
import com.moon.catchup.repository.ai.LocalAiConnectionCredentialRepository;
import com.moon.catchup.service.auth.AuthService;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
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

    /** 격리 서버의 인증 필터와 로그인 커밋을 거쳐 계정 교체를 검증한다. */
    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "catchup.test.legacy=false")
    public class AccountSwitch {
        @Autowired private AuthService authService;
        @Autowired private SessionToken sessionToken;
        @Autowired private AiAccountConnectionService aiAccountConnectionService;
        @Autowired private AiConnectionCredentialRepository aiConnectionCredentialRepository;
        @Autowired private JdbcTemplate jdbcTemplate;
        @LocalServerPort private int port;
        private final String password = UUID.randomUUID().toString();

        /** 같은 계정 로그인은 안내를 유지하고 로그아웃 없이 다른 계정으로 전환 후 복귀하면 해제한다. */
        @Test
        public void clearsLimitOnlyOnAccountChange() throws Exception {
            String firstEmail = UUID.randomUUID() + "@example.test";
            String secondEmail = UUID.randomUUID() + "@example.test";
            try {
                this.authService.signup(firstEmail, this.password, null);
                this.authService.signup(secondEmail, this.password, null);
                UserSessionVo session = this.authService.login(firstEmail, this.password);
                UUID userId = session.getUserId();
                UUID connectionId = UUID.randomUUID();
                CurrentUser.authenticate(session);
                AiAccountIdentityVo identity = AiAccountIdentityVo.of(connectionId, userId, "issuer", "subject", "client");
                this.aiConnectionCredentialRepository.withLock(connectionId, connection -> {
                    connection.save(AiConnectionCredentialsVo.of(identity, "access", "refresh", "id",
                            Instant.now().plusSeconds(600), Set.of("chatgpt.tokens.use.direct")));
                    return null;
                });
                assertThatThrownBy(() -> this.aiAccountConnectionService.withPlanAccess(userId, connectionId, token -> {
                    throw new ApiException(ErrorCode.AI_GENERATION_USAGE_LIMIT);
                })).hasMessage(ErrorCode.AI_GENERATION_USAGE_LIMIT.name());
                SecurityContextHolder.clearContext();
                String cookie = this.loginWithCookie(firstEmail, SessionToken.COOKIE + "=" + this.sessionToken.issue(session));
                assertThat(this.aiAccountConnectionService.isUsageLimitReached(userId, connectionId)).isTrue();
                String secondCookie = this.loginWithCookie(secondEmail, cookie);
                assertThat(this.aiAccountConnectionService.isUsageLimitReached(userId, connectionId)).isFalse();
                this.loginWithCookie(firstEmail, secondCookie);
                assertThat(this.aiAccountConnectionService.isUsageLimitReached(userId, connectionId)).isFalse();
            } finally {
                this.jdbcTemplate.update("DELETE FROM catchup_users WHERE email IN (?, ?)", firstEmail, secondEmail);
            }
        }

        /** 기존 세션 쿠키를 보내 로그인하고 응답에서 교체된 쿠키를 읽는다. */
        private String loginWithCookie(String email, String cookie) throws IOException, InterruptedException {
            String origin = "http://127.0.0.1:" + this.port;
            String body = "{\"email\":\"" + email + "\",\"password\":\"" + this.password + "\"}";
            HttpRequest request = HttpRequest.newBuilder(URI.create(origin + "/api/auth/login"))
                    .header("Origin", origin).header("X-Catchup-Request", "1").header("Cookie", cookie)
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
            try (HttpClient client = HttpClient.newHttpClient()) {
                HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
                assertThat(response.statusCode()).isEqualTo(200);
                return response.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
            }
        }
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
                mock(AiConnectionBrowser.class),
                new OpenAiConnectionSettings("isolated", Duration.ofSeconds(30)), factory.getBeanProvider(AuthService.class));
        try {
            UUID firstSession = this.login(this.first);
            AiConnectionManagementVo one = management.startSignIn();
            assertThat(started.poll(3, TimeUnit.SECONDS)).isEqualTo(this.first);
            UUID secondSession = this.login(this.second);
            assertThat(management.cancelSignIn(one.getSignInId()).getOperationStatus())
                    .isEqualTo(AiConnectionOperationStatus.IDLE);
            AiConnectionManagementVo two = management.startSignIn();
            assertThat(started.poll(3, TimeUnit.SECONDS)).isEqualTo(this.second);
            management.onLogout(new SessionRevoked(firstSession));
            assertThat(management.getStatus().getSignInId()).isEqualTo(two.getSignInId());
            management.cancelSignIn(two.getSignInId());
            management.onLogout(new SessionRevoked(secondSession));
            verify(connector).clearUsageLimits(this.second);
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

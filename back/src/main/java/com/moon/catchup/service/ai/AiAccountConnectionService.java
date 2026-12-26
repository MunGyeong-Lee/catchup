package com.moon.catchup.service.ai;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.ai.AiAccountConnectionStatus;
import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo.State;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository.LockedConnection;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository.LockedInstallation;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/**
 * 로컬 사용자의 AI 계정 연결 시도를 시작하고 검증된 외부 신원을 반환한다.
 *
 * <p>콜백은 관리 API와 독립적으로 IPv4 루프백에서만 수신한다. 인증을 시작한
 * 호출자가 시스템 브라우저를 열고 같은 호출에서 검증된 신원을 받는다.
 * 검증 후에는 연결 ID별로 자격을 보호 저장소에 보관한다. 최초 로그인과
 * 재로그인의 브라우저 URI 및 조회 결과에는 토큰을 포함하지 않는다.
 * 설치 식별자는 운영체제 사용자 설정에 저장해 백엔드 재시작 후에도 재사용한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@EnableConfigurationProperties(OpenAiConnectionSettings.class)
public class AiAccountConnectionService {
    private static final String HOST_ID_KEY = "ext_agent_host_id";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long REFRESH_LEEWAY_SECONDS = 30;

    private final OpenAiAccountConnector openAiAccountConnector;
    private final OpenAiConnectionSettings openAiConnectionSettings;
    private final AiConnectionCredentialRepository aiConnectionCredentialRepository;

    /**
     * 계정과 연결별 한도 안내를 이 프로세스에만 보관한다. 재기동하거나 다른 프로세스에서 조회하면
     * 이전 안내를 복원하지 않는다. 연결 잠금 안에서 요청과 결과 반영을 직렬화하며 로그아웃으로
     * 분리된 상태 객체는 늦게 완료된 요청이 변경해도 새 세션에 노출되지 않는다.
     */
    private final Map<UUID, Set<UUID>> limitedConnectionsByUser = new ConcurrentHashMap<>();

    /**
     * 인증이나 원격 요청 없이 현재 연결의 한도 안내를 읽는다.
     * @param userId 연결 소유자
     * @param connectionId 현재 연결
     * @return 명시적인 한도 오류 이후 같은 연결의 AI 요청이 아직 성공하지 않았는지 여부
     */
    protected boolean isUsageLimitReached(UUID userId, UUID connectionId) {
        return this.limitedConnectionsByUser.getOrDefault(userId, Set.of()).contains(connectionId);
    }

    /**
     * 계정 전환 시 이전 사용자의 진행 중 요청과 한도 안내를 분리한다.
     * @param userId 로그아웃하거나 다른 계정으로 전환하기 전의 사용자
     */
    protected void clearUsageLimits(UUID userId) {
        this.limitedConnectionsByUser.remove(userId);
    }

    /**
     * 보호된 설치 파일에서 현재 연결을 한 번 읽고 소유자와 저장된 플랜 권한을 확인한다.
     * 갱신 가능한 자격은 실행 시 고정된 연결의 잠금 안에서 갱신한다.
     * @return 작업에 고정할 설치 사용자와 연결 식별자
     * @throws ApiException 연결을 사용할 권한이 없거나 보호 저장소를 읽을 수 없는 경우
     */
    public AiInstallationConnectionVo getGenerationConnection() {
        try {
            AiInstallationConnectionVo installation = this.aiConnectionCredentialRepository.loadInstallation()
                    .filter(saved -> saved.getConnectionId() != null)
                    .filter(saved -> CurrentUser.id() == null || CurrentUser.id().equals(saved.getLocalUserId()))
                    .orElseThrow(() -> new ApiException(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED));
            AiConnectionCredentialsVo credentials = this.aiConnectionCredentialRepository
                    .loadConnection(installation.getConnectionId())
                    .filter(saved -> installation.getLocalUserId().equals(saved.getIdentity().getLocalUserId()))
                    .filter(saved -> installation.getConnectionId().equals(saved.getIdentity().getConnectionId()))
                    .orElseThrow(() -> new ApiException(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED));
            if (credentials.getState() == State.ACTIVE) {
                validateTokens(credentials);
            }
            AiAccountConnectionStatus status = getStatus(credentials);
            if (status != AiAccountConnectionStatus.READY && status != AiAccountConnectionStatus.REFRESH_REQUIRED) {
                throw new ApiException(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED);
            }
            return installation;
        } catch (IllegalStateException exception) {
            log.error("Generation acceptance failed stage=loadConnection");
            throw new ApiException(ErrorCode.AI_CONNECTION_UNAVAILABLE);
        }
    }

    /**
     * 새 연결 ID를 발급하고 시스템 브라우저에서 첫 로그인을 시작한다.
     *
     * <p>호출자는 신뢰할 수 있는 현재 사용자 ID를 전달하고, 브라우저 실행 콜백은
     * 사용자 입력을 기다리지 않고 반환해야 한다. 루프백의 GET /auth/callback은
     * state가 일치하는 첫 콜백만 소비한다. 콜백 본문에는 고정된 안내 문구를 반환한다.
     * 설치 식별자 조회와 콜백 대기에는 {@link OpenAiConnectionSettings}를 사용한다.
     * 취소, 시간 초과, 교환 실패 시 리스너를 닫으며 재시도는 새로운 시도로 시작한다.
     *
     * @param localUserId 로컬에서 인증된 현재 사용자 식별자
     * @param openBrowser 시스템 브라우저에서 인가 URI를 여는 호출자
     * @return 보호 저장소에 저장된 연결 ID와 검증 신원
     * @throws IllegalStateException 사용자가 취소하거나 인증을 완료할 수 없는 경우
     * @throws InterruptedException 호출자가 작업을 중단한 경우
     */
    public AiAccountIdentityVo signIn(UUID localUserId, Consumer<URI> openBrowser) throws InterruptedException {
        return this.signIn(localUserId, openBrowser, new AiSignInAttempt(this.openAiConnectionSettings.getCallbackTimeout()));
    }

    /**
     * 지정된 인증 시도로 새 연결을 등록한다.
     * @param localUserId 현재 설치 사용자
     * @param openBrowser 브라우저 실행 함수
     * @param attempt 취소와 콜백을 공유하는 인증 시도
     * @return 검증 후 저장한 신원
     * @throws InterruptedException 작업이 중단된 경우
     */
    public AiAccountIdentityVo signIn(UUID localUserId, Consumer<URI> openBrowser, AiSignInAttempt attempt)
            throws InterruptedException {
        UUID connectionId = UUID.randomUUID();
        AiConnectionCredentialsVo credentials = this.authorize(connectionId, localUserId, null, openBrowser, attempt);
        validateRegistration(credentials, localUserId, connectionId);
        return this.aiConnectionCredentialRepository.withLock(connectionId, connection -> {
            if (connection.load().isPresent()) {
                throw new IllegalStateException("ChatGPT connection ID already exists.");
            }
            attempt.checkSession();
            connection.save(credentials);
            return credentials.getIdentity();
        });
    }

    /**
     * 저장된 발급 클라이언트 ID로 명시적인 재로그인을 수행한다.
     *
     * <p>시도 중 같은 연결의 갱신과 해제를 잠근다. 검증된 계정이 일치할 때만 자격을
     * 교체한다. ID 토큰을 브라우저에 전달하지 않으므로 제공자가 계정 선택을 요청할 수 있다.
     *
     * @param localUserId 신뢰할 수 있는 현재 로컬 사용자
     * @param connectionId 재로그인할 등록
     * @param openBrowser 시스템 브라우저에서 인가 URI를 여는 호출자
     * @return 기존 연결 ID와 다시 검증된 신원
     * @throws IllegalStateException 등록을 사용할 수 없거나 신원이 일치하지 않는 경우
     * @throws InterruptedException 호출자가 작업을 중단한 경우
     */
    public AiAccountIdentityVo signInAgain(UUID localUserId, UUID connectionId, Consumer<URI> openBrowser)
            throws InterruptedException {
        return this.signInAgain(localUserId, connectionId, openBrowser,
                new AiSignInAttempt(this.openAiConnectionSettings.getCallbackTimeout()));
    }

    /**
     * 지정된 인증 시도로 기존 연결을 재인증한다. 취소하면 자격을 교체하지 않는다.
     * @param localUserId 현재 설치 사용자
     * @param connectionId 기존 연결
     * @param openBrowser 브라우저 실행 함수
     * @param attempt 취소와 콜백을 공유하는 인증 시도
     * @return 검증 후 저장한 신원
     * @throws InterruptedException 작업이 중단된 경우
     */
    public AiAccountIdentityVo signInAgain(UUID localUserId, UUID connectionId, Consumer<URI> openBrowser,
            AiSignInAttempt attempt) throws InterruptedException {
        return this.aiConnectionCredentialRepository.withLock(connectionId, connection -> {
            AiAccountIdentityVo expectedIdentity = loadForUser(connection, localUserId).getIdentity();
            AiConnectionCredentialsVo credentials = this.authorize(connectionId, localUserId,
                    expectedIdentity.getClientId(), openBrowser, attempt);
            validateRegistration(credentials, localUserId, connectionId);
            AiAccountIdentityVo identity = credentials.getIdentity();
            if (!expectedIdentity.getIssuer().equals(identity.getIssuer())
                    || !expectedIdentity.getSubject().equals(identity.getSubject())) {
                throw new IllegalStateException("ChatGPT sign-in returned a different account.");
            }
            attempt.checkSession();
            connection.save(credentials);
            return identity;
        });
    }

    /**
     * 제공자 요청 없이 저장된 연결의 현재 생성 가능 상태를 확인한다.
     *
     * @param localUserId 신뢰할 수 있는 현재 로컬 사용자
     * @param connectionId 조회할 등록
     * @return 로컬 자격과 플랜 사용 권한으로 판단한 {@link AiAccountConnectionStatus 연결 상태}
     * @throws IllegalStateException 등록 또는 보호 저장소를 사용할 수 없는 경우
     * @throws InterruptedException 호출자가 작업을 중단한 경우
     */
    public AiAccountConnectionStatus getStatus(UUID localUserId, UUID connectionId) throws InterruptedException {
        return this.aiConnectionCredentialRepository.withLock(connectionId,
                connection -> getStatus(loadForUser(connection, localUserId)));
    }

    /**
     * 다른 작업의 원격 응답을 기다리지 않고 최근에 확정된 연결 상태를 읽는다.
     *
     * @param localUserId 신뢰할 수 있는 현재 로컬 사용자
     * @param connectionId 조회할 등록
     * @return 현재 생성 가능 상태
     * @throws IllegalStateException 등록을 읽을 수 없거나 등록 소유자가 다른 경우
     */
    protected AiAccountConnectionStatus getSavedStatus(UUID localUserId, UUID connectionId) {
        return getStatus(loadForUser(this.aiConnectionCredentialRepository.loadConnection(connectionId), localUserId));
    }

    /**
     * 플랜 권한이 있는 연결의 토큰이 만료에 가까우면 갱신한다.
     *
     * <p>잠금 안에서 최신 자격을 조회하고 회전 결과를 한 번에 저장한다. 갱신 토큰을
     * 영구 거부하면 재로그인 상태를 저장한다. 일시 장애나 응답 검증 실패에는 저장된
     * 자격을 유지하고 오류를 반환한다.
     *
     * @param localUserId 신뢰할 수 있는 현재 로컬 사용자
     * @param connectionId 갱신할 등록
     * @return 갱신 여부를 반영한 현재 {@link AiAccountConnectionStatus 연결 상태}
     * @throws IllegalStateException 등록·보호 저장소를 사용할 수 없거나 갱신에 실패한 경우
     * @throws InterruptedException 호출자가 작업을 중단한 경우
     */
    public AiAccountConnectionStatus refresh(UUID localUserId, UUID connectionId) throws InterruptedException {
        return this.aiConnectionCredentialRepository.withLock(connectionId,
                connection -> getStatus(this.refreshCredentials(connection, localUserId, connectionId)));
    }

    /**
     * 보호된 현재 설치 연결에서 플랜 권한을 확인한 뒤 내부 제공자 작업을 실행한다.
     *
     * <p>설치 잠금과 연결 잠금을 순서대로 유지해 실행 중 계정 전환과 해제를 막는다.
     * 작업은 토큰을 반환하거나 기록하지 않고 제공자 요청에만 사용해야 한다.
     *
     * @param operation 검증된 액세스 토큰으로 실행할 내부 제공자 작업
     * @param <T> 제공자 작업 결과의 타입
     * @return 제공자 작업 결과
     * @throws ApiException 현재 연결이 없거나 사용 권한 또는 자격을 확보할 수 없는 경우
     * @throws InterruptedException 잠금 대기 또는 토큰 갱신이 중단된 경우
     */
    protected <T> T withCurrentPlanAccess(Function<String, T> operation) throws InterruptedException {
        try (LockedInstallation ignored = this.aiConnectionCredentialRepository.tryLockInstallation()
                .orElseThrow(() -> new ApiException(ErrorCode.AI_CONNECTION_BUSY))) {
            AiInstallationConnectionVo installation = this.aiConnectionCredentialRepository.loadInstallation()
                    .filter(saved -> saved.getConnectionId() != null)
                    .filter(saved -> CurrentUser.id() == null || CurrentUser.id().equals(saved.getLocalUserId()))
                    .orElseThrow(() -> new ApiException(ErrorCode.AI_CONNECTION_NOT_REGISTERED));
            UUID connectionId = installation.getConnectionId();
            UUID localUserId = installation.getLocalUserId();
            return this.withPlanAccess(localUserId, connectionId, operation);
        } catch (IllegalStateException e) {
            throw new ApiException(ErrorCode.AI_CONNECTION_UNAVAILABLE);
        }
    }

    /**
     * 신뢰된 요청자의 고정 연결로 플랜 권한을 확인한 뒤 내부 제공자 작업을 실행한다.
     *
     * <p>연결 잠금 안에서 소유자와 자격을 확인하고 필요한 갱신을 수행한다.
     * 제공자 작업이 끝날 때까지 해제와 충돌하지 않도록 같은 잠금을 유지한다.
     * 한도 안내 중에도 재시도할 수 있고 일반 오류와 인증 갱신은 안내를 변경하지 않는다.
     *
     * @param requesterId 서버에서 결정한 연결 소유자 UUID
     * @param connectionId 작업에 고정한 연결 UUID
     * @param operation 검증한 액세스 토큰을 제공자 요청에만 사용하는 작업
     * @param <T> 제공자 작업 결과의 타입
     * @return 제공자 작업 결과
     * @throws ApiException 연결 소유권, 실제 플랜 범위 또는 유효한 자격이 없는 경우
     * @throws InterruptedException 잠금 대기 또는 토큰 갱신이 중단된 경우
     */
    protected <T> T withPlanAccess(UUID requesterId, UUID connectionId, Function<String, T> operation)
            throws InterruptedException {
        // 잠금 대기 중 로그아웃해도 이전 요청은 분리된 집합에만 결과를 반영한다.
        Set<UUID> limitedConnections = this.limitedConnectionsByUser.computeIfAbsent(requesterId,
                ignored -> ConcurrentHashMap.newKeySet());
        try {
            return this.aiConnectionCredentialRepository.withLock(connectionId, connection -> {
                AiConnectionCredentialsVo credentials = this.refreshCredentials(connection, requesterId, connectionId);
                if (getStatus(credentials) != AiAccountConnectionStatus.READY) {
                    throw new ApiException(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED);
                }
                validateRegistration(credentials, requesterId, connectionId);
                try {
                    T result = operation.apply(credentials.getAccessToken());
                    limitedConnections.remove(connectionId);
                    return result;
                } catch (ApiException exception) {
                    if (exception.getCode() == ErrorCode.AI_GENERATION_USAGE_LIMIT) {
                        limitedConnections.add(connectionId);
                    }
                    throw exception;
                }
            });
        } catch (IllegalStateException e) {
            throw new ApiException(ErrorCode.AI_CONNECTION_UNAVAILABLE);
        }
    }

    private AiConnectionCredentialsVo refreshCredentials(LockedConnection connection, UUID localUserId,
            UUID connectionId) throws InterruptedException {
        AiConnectionCredentialsVo current = loadForUser(connection, localUserId);
        if (!connectionId.equals(current.getIdentity().getConnectionId())) {
            throw new IllegalStateException("ChatGPT connection is unavailable.");
        }
        if (current.getState() != State.ACTIVE || !current.hasDirectScope() || current.getRefreshToken() == null
                || current.getExpiresAt().isAfter(Instant.now().plusSeconds(REFRESH_LEEWAY_SECONDS))) {
            return current;
        }

        AiConnectionCredentialsVo refreshed = this.openAiAccountConnector.refresh(current);
        if (refreshed == null) {
            refreshed = AiConnectionCredentialsVo.withoutTokens(current.getIdentity(), State.SIGN_IN_REQUIRED);
        } else {
            validateRegistration(refreshed, localUserId, connectionId);
        }
        connection.save(refreshed);
        return refreshed;
    }

    /**
     * 연결의 로컬 자격을 제거하고 제공자에게 재사용 가능한 세션의 폐기를 요청한다.
     *
     * <p>원격 호출 전에 토큰이 없는 미확인 상태를 원자적으로 기록한다. 프로세스 중단
     * 이후에도 연결은 사용 중단 상태로 복원된다. 폐기 요청에는 잠금 범위에서 읽은
     * 갱신 토큰을 사용한다. 제공자가 폐기를 확인하면 상태를 갱신한다.
     *
     * @param localUserId 신뢰할 수 있는 현재 로컬 사용자
     * @param connectionId 해제할 등록
     * @return 원격 폐기 결과에 따른 {@link AiAccountConnectionStatus#REVOKED} 또는
     *         {@link AiAccountConnectionStatus#REVOCATION_UNCONFIRMED}
     * @throws IllegalStateException 등록 또는 보호 저장소를 사용할 수 없는 경우
     * @throws InterruptedException 호출자가 작업을 중단한 경우
     */
    public AiAccountConnectionStatus disconnect(UUID localUserId, UUID connectionId) throws InterruptedException {
        return this.aiConnectionCredentialRepository.withLock(connectionId, connection -> {
            AiConnectionCredentialsVo current = loadForUser(connection, localUserId);
            if (current.getState() == State.REVOKED || current.getState() == State.REVOCATION_UNCONFIRMED) {
                return getStatus(current);
            }
            connection.save(AiConnectionCredentialsVo.withoutTokens(current.getIdentity(), State.REVOCATION_UNCONFIRMED));
            Set<UUID> limitedConnections = this.limitedConnectionsByUser.get(localUserId);
            if (limitedConnections != null) {
                limitedConnections.remove(connectionId);
            }
            if (current.getRefreshToken() != null && this.openAiAccountConnector.revoke(current)) {
                connection.save(AiConnectionCredentialsVo.withoutTokens(current.getIdentity(), State.REVOKED));
                return AiAccountConnectionStatus.REVOKED;
            }
            return AiAccountConnectionStatus.REVOCATION_UNCONFIRMED;
        });
    }

    private static AiConnectionCredentialsVo loadForUser(LockedConnection connection, UUID localUserId) {
        return loadForUser(connection.load(), localUserId);
    }

    private static AiConnectionCredentialsVo loadForUser(Optional<AiConnectionCredentialsVo> credentials, UUID localUserId) {
        AiConnectionCredentialsVo current = credentials.filter(saved -> saved.getIdentity().getLocalUserId().equals(localUserId))
                .orElseThrow(() -> new IllegalStateException("ChatGPT connection is unavailable."));
        if (current.getState() == State.ACTIVE) {
            validateTokens(current);
        }
        return current;
    }

    private static void validateRegistration(AiConnectionCredentialsVo credentials, UUID localUserId, UUID connectionId) {
        AiAccountIdentityVo identity = credentials.getIdentity();
        if (credentials.getState() != State.ACTIVE || !localUserId.equals(identity.getLocalUserId())
                || !connectionId.equals(identity.getConnectionId())) {
            throw new IllegalStateException("ChatGPT credential registration is invalid.");
        }
        validateTokens(credentials);
    }

    private static void validateTokens(AiConnectionCredentialsVo credentials) {
        String accessToken = credentials.getAccessToken();
        String refreshToken = credentials.getRefreshToken();
        String idToken = credentials.getIdToken();
        if (accessToken == null || accessToken.isBlank() || idToken == null || idToken.isBlank()
                || (refreshToken != null && refreshToken.isBlank()) || credentials.getExpiresAt() == null) {
            throw new IllegalStateException("ChatGPT credential tokens are incomplete.");
        }
    }

    private static AiAccountConnectionStatus getStatus(AiConnectionCredentialsVo credentials) {
        return switch (credentials.getState()) {
            case ACTIVE -> {
                if (!credentials.hasDirectScope()) {
                    yield AiAccountConnectionStatus.PLAN_USAGE_DISABLED;
                }
                if (credentials.getExpiresAt().isAfter(Instant.now())) {
                    yield AiAccountConnectionStatus.READY;
                }
                yield credentials.getRefreshToken() == null
                        ? AiAccountConnectionStatus.SIGN_IN_REQUIRED : AiAccountConnectionStatus.REFRESH_REQUIRED;
            }
            case SIGN_IN_REQUIRED -> AiAccountConnectionStatus.SIGN_IN_REQUIRED;
            case REVOCATION_UNCONFIRMED -> AiAccountConnectionStatus.REVOCATION_UNCONFIRMED;
            case REVOKED -> AiAccountConnectionStatus.REVOKED;
        };
    }

    private AiConnectionCredentialsVo authorize(UUID connectionId, UUID localUserId, String expectedClientId,
            Consumer<URI> openBrowser, AiSignInAttempt attempt) throws InterruptedException {
        Objects.requireNonNull(localUserId, "A local user is required.");
        Objects.requireNonNull(openBrowser, "A browser launcher is required.");
        if (CurrentUser.id() != null && !CurrentUser.id().equals(localUserId)) {
            throw new IllegalStateException("ChatGPT connection belongs to another user.");
        }
        attempt.checkSession();
        String hostId = this.getHostId();
        String state = randomValue();
        String nonce = randomValue();
        String verifier = randomValue();
        CompletableFuture<Map<String, String>> callback = attempt.getCallback();

        HttpServer listener;
        try {
            listener = HttpServer.create(new InetSocketAddress(OpenAiAccountConnector.LOOPBACK_HOST, 0), 8);
        } catch (IOException e) {
            throw new IllegalStateException("ChatGPT loopback listener could not start.");
        }

        try {
            listener.createContext(OpenAiAccountConnector.CALLBACK_PATH, request -> this.openAiAccountConnector.handleCallback(request, state, expectedClientId, callback));
            listener.start();
            URI redirectUri = URI.create("http://" + OpenAiAccountConnector.LOOPBACK_HOST + ":" + listener.getAddress().getPort() + OpenAiAccountConnector.CALLBACK_PATH);
            URI authorizationUri = this.openAiAccountConnector.authorizationUri(expectedClientId, hostId, redirectUri, state, nonce, challenge(verifier));
            try {
                if (!callback.isDone()) {
                    openBrowser.accept(authorizationUri);
                }
            } catch (RuntimeException e) {
                throw new IllegalStateException("The ChatGPT sign-in browser could not open.");
            }

            Map<String, String> parameters = callback.get(
                    Math.max(0L, attempt.getExpiresAt() - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
            attempt.checkSession();
            return this.openAiAccountConnector.exchange(connectionId, localUserId, parameters.get("client_id"),
                    parameters.get("code"), verifier, redirectUri, nonce);
        } catch (TimeoutException e) {
            throw new IllegalStateException("ChatGPT sign-in expired.");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof AiSignInCanceledException cancellation) {
                throw cancellation;
            }
            throw new IllegalStateException(e.getCause().getMessage());
        } finally {
            listener.stop(0);
        }
    }

    /**
     * 설치 식별자를 조회하고 없으면 같은 사용자 설정 노드에 저장한다.
     *
     * @return 현재 설치의 식별자
     * @throws IllegalStateException 운영체제 사용자 설정과 동기화할 수 없는 경우
     */
    private String getHostId() {
        synchronized (AiAccountConnectionService.class) {
            try {
                Preferences hostPreferences = this.getHostPreferences();
                hostPreferences.sync();
                String hostId = hostPreferences.get(HOST_ID_KEY, null);
                if (hostId == null) {
                    hostId = "urn:uuid:" + UUID.randomUUID();
                    hostPreferences.put(HOST_ID_KEY, hostId);
                    hostPreferences.flush();
                }
                return hostId;
            } catch (BackingStoreException e) {
                throw new IllegalStateException("ChatGPT installation ID could not be saved.");
            }
        }
    }

    /**
     * 설정된 경로의 운영체제 사용자 설정 노드를 가져온다.
     *
     * @return 설치 식별자를 보관하는 노드
     */
    private Preferences getHostPreferences() {
        Preferences host = Preferences.userRoot().node(this.openAiConnectionSettings.getPreferencesPath());
        UUID userId = CurrentUser.id();
        return userId == null ? host : host.node("users").node(userId.toString());
    }

    private static String randomValue() {
        byte[] value = new byte[32];
        RANDOM.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static String challenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("PKCE SHA-256 is unavailable.");
        }
    }
}

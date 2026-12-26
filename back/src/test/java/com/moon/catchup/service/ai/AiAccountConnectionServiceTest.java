package com.moon.catchup.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ApiExceptionHandler;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.ai.AiConnectionController;
import com.moon.catchup.controller.ai.AiConnectionRequestGuard;
import com.moon.catchup.domain.ai.AiAccountConnectionStatus;
import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.ai.LocalAiConnectionCredentialRepository;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.prefs.Preferences;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 실제 루프백 HTTP 요청과 테스트용 OpenAI 서버로 등록과 신원 검증을 확인한다. */
public class AiAccountConnectionServiceTest {
    private static final String CLIENT_ID = "oaiapp_test";
    private static final String DIRECT_SCOPE = "chatgpt.tokens.use.direct";
    private static final String INITIAL_ACCESS_TOKEN = "initial-access";
    private static final String INITIAL_REFRESH_TOKEN = "initial-refresh";
    private static final String ROTATED_ACCESS_TOKEN = "rotated-access";
    private static final String ROTATED_REFRESH_TOKEN = "rotated-refresh";
    private static final String SUBJECT = "test-subject";
    private static final String CONNECTION_PATH = "/api/ai/connection";
    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static RSAKey signingKey;
    private static RSAKey otherKey;

    private final HttpClient browser = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final AtomicReference<Map<String, String>> exchangedParameters = new AtomicReference<>();
    private final AtomicReference<String> returnedToken = new AtomicReference<>();
    private final AtomicInteger exchangeCount = new AtomicInteger();
    private final AtomicReference<Map<String, String>> revokedParameters = new AtomicReference<>();
    private final AtomicReference<String> grantedScope = new AtomicReference<>(DIRECT_SCOPE + " openid");
    private final AtomicReference<String> refreshResponse = new AtomicReference<>(
            "{\"access_token\":\"" + ROTATED_ACCESS_TOKEN + "\",\"refresh_token\":\"" + ROTATED_REFRESH_TOKEN
                    + "\",\"token_type\":\"Bearer\",\"expires_in\":3600,\"scope\":\"" + DIRECT_SCOPE + "\"}");
    private final AtomicInteger refreshStatus = new AtomicInteger(200);
    private final AtomicInteger revokeStatus = new AtomicInteger(200);
    private final AtomicInteger revokeCount = new AtomicInteger();
    private final AtomicInteger initialExpiresIn = new AtomicInteger(3600);
    private final AtomicInteger initialTokenStatus = new AtomicInteger(200);
    private final AtomicReference<Consumer<HttpExchange>> beforeRefresh = new AtomicReference<>(request -> { });
    private final AtomicReference<Consumer<HttpExchange>> beforeRevoke = new AtomicReference<>(request -> { });
    @TempDir
    private Path temporaryDirectory;
    private Path credentialsDirectory;
    private HttpServer providerServer;
    private OpenAiAccountConnector provider;
    private Preferences preferences;

    @BeforeAll
    public static void generateSigningKeys() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("test-key").generate();
        otherKey = new RSAKeyGenerator(2048).keyID("test-key").generate();
    }

    @BeforeEach
    public void startProvider() throws IOException {
        this.credentialsDirectory = this.temporaryDirectory.resolve("connections");
        this.preferences = Preferences.userRoot().node("com/moon/catchup/test/" + UUID.randomUUID());
        this.providerServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.providerServer.createContext("/token", request -> {
            try (request) {
                this.exchangeCount.incrementAndGet();
                Map<String, String> form = parseForm(new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                this.exchangedParameters.set(form);
                if ("refresh_token".equals(form.get("grant_type"))) {
                    this.beforeRefresh.get().accept(request);
                    writeJson(request, this.refreshStatus.get(), this.refreshResponse.get());
                } else {
                    String scope = this.grantedScope.get();
                    String grants = scope == null ? ""
                            : ",\"refresh_token\":\"" + INITIAL_REFRESH_TOKEN + "\",\"scope\":\"" + scope + "\"";
                    writeJson(request, this.initialTokenStatus.get(),
                            "{\"id_token\":\"" + this.returnedToken.get() + "\",\"access_token\":\""
                            + INITIAL_ACCESS_TOKEN + "\",\"token_type\":\"Bearer\",\"expires_in\":" + this.initialExpiresIn.get()
                            + grants + "}");
                }
            }
        });
        this.providerServer.createContext("/metadata", request -> {
            try (request) {
                writeJson(request, "{\"issuer\":\"" + OpenAiAccountConnector.ISSUER
                        + "\",\"revocation_endpoint\":\"http://127.0.0.1:" + this.providerServer.getAddress().getPort() + "/revoke\"}");
            }
        });
        this.providerServer.createContext("/revoke", request -> {
            try (request) {
                this.revokeCount.incrementAndGet();
                this.revokedParameters.set(parseForm(new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                this.beforeRevoke.get().accept(request);
                request.sendResponseHeaders(this.revokeStatus.get(), -1);
            }
        });
        this.providerServer.createContext("/jwks", request -> {
            try (request) {
                writeJson(request, new JWKSet(signingKey.toPublicJWK()).toString());
            }
        });
        this.providerServer.start();
        String origin = "http://127.0.0.1:" + this.providerServer.getAddress().getPort();
        this.provider = new OpenAiAccountConnector(URI.create(origin + "/token"), URI.create(origin + "/jwks"), URI.create(origin + "/metadata"));
    }

    @AfterEach
    public void closeProvider() throws Exception {
        this.providerServer.stop(0);
        this.preferences.removeNode();
        this.preferences.flush();
    }

    /** 다른 시도의 state와 재사용 콜백을 거부하고 올바른 시도만 한 번 교환한다. */
    @Test
    public void approvesOnlyMatchingAttemptAndExchangesCodeOnce() throws Exception {
        UUID localUserId = UUID.randomUUID();
        AtomicReference<Map<String, String>> authorizationParameters = new AtomicReference<>();
        AiAccountIdentityVo result = this.service().signIn(localUserId, uri -> {
            assertThat(uri.getScheme()).isEqualTo("https");
            assertThat(uri.getHost()).isEqualTo("auth.openai.com");
            assertThat(uri.getPath()).isEqualTo("/api/accounts/authorize");
            Map<String, String> parameters = parseForm(uri.getRawQuery());
            authorizationParameters.set(parameters);
            assertThat(parameters.get("redirect_uri")).startsWith("http://127.0.0.1:").endsWith("/auth/callback");
            assertThat(parameters).containsEntry("client_id", "dynamic_agent_client")
                    .containsEntry("agent_name_hint", "Catchup")
                    .containsEntry("response_type", "code")
                    .containsEntry("code_challenge_method", "S256")
                    .containsEntry("resource", "https://api.openai.com/v1");
            assertThat(parameters.get("scope").split(" ")).containsExactlyInAnyOrder(
                    "openid", "email", "profile", "offline_access", "resource.invoke", "chatgpt.tokens.use.direct");
            assertThat(parameters.get("ext_agent_host_id")).startsWith("urn:uuid:");
            this.returnedToken.set(sign(validClaims(parameters.get("nonce")), signingKey));
            String payload = "&client_id=" + CLIENT_ID + "&code=" + URLEncoder.encode("example+code", StandardCharsets.UTF_8);
            assertThat(this.callback(parameters, "state=other-attempt" + payload).statusCode()).isEqualTo(400);
            assertThat(this.callback(parameters, "state=other-attempt&error=access_denied").statusCode()).isEqualTo(400);
            String validQuery = "state=" + parameters.get("state") + payload;
            assertThat(this.callback(parameters, validQuery + "&state=other-attempt").statusCode()).isEqualTo(400);
            HttpResponse<String> accepted = this.callback(parameters, validQuery);
            assertThat(accepted.statusCode()).isEqualTo(200);
            assertThat(accepted.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(accepted.body()).doesNotContain("example+code", CLIENT_ID, parameters.get("state"));
            assertThat(this.callback(parameters, validQuery).statusCode()).isEqualTo(409);
        });

        assertThat(result.getConnectionId()).isNotNull();
        assertThat(result.getLocalUserId()).isEqualTo(localUserId);
        assertThat(result.getSubject()).isEqualTo(SUBJECT);
        assertThat(result.getIssuer()).isEqualTo(OpenAiAccountConnector.ISSUER);
        assertThat(result.getClientId()).isEqualTo(CLIENT_ID);
        assertThat(this.exchangeCount.get()).isEqualTo(1);
        Map<String, String> form = this.exchangedParameters.get();
        Map<String, String> authorization = authorizationParameters.get();
        assertThat(form).containsEntry("grant_type", "authorization_code").containsEntry("client_id", CLIENT_ID)
                .containsEntry("code", "example+code").containsEntry("redirect_uri", authorization.get("redirect_uri"))
                .containsEntry("resource", "https://api.openai.com/v1").doesNotContainKeys("client_secret", "nonce", "state");
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(form.get("code_verifier").getBytes(StandardCharsets.US_ASCII));
        assertThat(Base64.getUrlEncoder().withoutPadding().encodeToString(digest)).isEqualTo(authorization.get("code_challenge"));
    }

    /** 취소와 등록 ID 누락은 시도를 소비하고 토큰 교환을 하지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"error=access_denied&code=unused", "code=unused", "code=unused&client_id=dynamic_agent_client"})
    public void stopsAfterCanceledOrIncompleteCallback(String payload) {
        assertThatThrownBy(() -> this.service().signIn(UUID.randomUUID(), uri -> {
            Map<String, String> parameters = parseForm(uri.getRawQuery());
            String query = "state=" + parameters.get("state") + "&" + payload;
            assertThat(this.callback(parameters, query).statusCode()).isEqualTo(400);
            assertThat(this.callback(parameters, query).statusCode()).isEqualTo(409);
        })).isInstanceOf(IllegalStateException.class)
                .hasMessage(payload.startsWith("error=") ? "ChatGPT sign-in was canceled." : "ChatGPT registration callback was incomplete.");
        assertThat(this.exchangeCount.get()).isZero();
    }

    /** 로컬 사용자마다 시도별 값이 달라지고 동일 설치의 식별자는 재사용된다. */
    @Test
    public void reusesHostIdAcrossServiceInstancesWithFreshAttemptValues() {
        AtomicReference<Map<String, String>> first = new AtomicReference<>();
        UUID firstUserId = UUID.randomUUID();
        UUID secondUserId = UUID.randomUUID();
        assertThatThrownBy(() -> this.service().signIn(firstUserId, uri -> {
            Map<String, String> parameters = parseForm(uri.getRawQuery());
            first.set(parameters);
            this.callback(parameters, "state=" + parameters.get("state") + "&error=access_denied");
        })).hasMessage("ChatGPT sign-in was canceled.");
        assertThatThrownBy(() -> this.service().signIn(secondUserId, uri -> {
            Map<String, String> parameters = parseForm(uri.getRawQuery());
            assertThat(parameters.get("ext_agent_host_id")).isEqualTo(first.get().get("ext_agent_host_id"));
            assertThat(parameters.get("state")).isNotEqualTo(first.get().get("state"));
            assertThat(parameters.get("nonce")).isNotEqualTo(first.get().get("nonce"));
            assertThat(parameters.get("code_challenge")).isNotEqualTo(first.get().get("code_challenge"));
            assertThat(this.callback(parameters, "state=" + first.get().get("state") + "&error=access_denied").statusCode())
                    .isEqualTo(400);
            assertThat(this.callback(parameters, "state=" + parameters.get("state") + "&error=access_denied").statusCode())
                    .isEqualTo(400);
        })).hasMessage("ChatGPT sign-in was canceled.");
        assertThat(this.exchangeCount.get()).isZero();
    }

    /** application.yml의 기본 경로와 대기 시간을 생성자에 바인딩한다. */
    @Test
    public void bindsConnectionDefaultsFromApplicationYaml() {
        this.connectionContext(Map.of()).run(context -> {
            assertThat(context).hasSingleBean(AiAccountConnectionService.class);
            OpenAiConnectionSettings settings = context.getBean(OpenAiConnectionSettings.class);
            assertThat(settings.getPreferencesPath()).isEqualTo("com/moon/catchup/ai");
            assertThat(settings.getCallbackTimeout()).isEqualTo(Duration.ofMinutes(5));
        });
    }

    /** 환경변수로 설치 경로를 지정하고 설정된 대기 시간이 지나면 리스너를 닫는다. */
    @Test
    public void expiresAndClosesListener() {
        AtomicReference<Map<String, String>> authorization = new AtomicReference<>();
        this.connectionContext(Map.of("CATCHUP_OPENAI_PREFERENCES_PATH", this.preferences.absolutePath())).withPropertyValues(
                "catchup.ai.openai.callback-timeout=50ms").run(context -> {
                    OpenAiConnectionSettings settings = context.getBean(OpenAiConnectionSettings.class);
                    assertThat(settings.getPreferencesPath()).isEqualTo(this.preferences.absolutePath());
                    assertThat(settings.getCallbackTimeout()).isEqualTo(Duration.ofMillis(50));
                    AiAccountConnectionService service = context.getBean(AiAccountConnectionService.class);
                    assertThatThrownBy(() -> service.signIn(UUID.randomUUID(),
                            uri -> authorization.set(parseForm(uri.getRawQuery()))))
                            .hasMessage("ChatGPT sign-in expired.");
                });
        assertThat(this.preferences.get("ext_agent_host_id", null))
                .isEqualTo(authorization.get().get("ext_agent_host_id"));
        assertThatThrownBy(() -> this.callback(authorization.get(), "state=" + authorization.get().get("state")))
                .isInstanceOf(UncheckedIOException.class);
        assertThat(this.exchangeCount.get()).isZero();
    }

    /** 코드 교환에 성공해도 검증에 실패한 토큰의 신원은 반환하지 않는다. */
    @ParameterizedTest
    @ValueSource(strings = {"signature", "issuer", "audience", "authorizedParty", "expiry", "nonce", "subject", "issueTime"})
    public void rejectsInvalidIdentity(String failure) {
        assertThatThrownBy(() -> this.service().signIn(UUID.randomUUID(), uri -> {
            Map<String, String> parameters = parseForm(uri.getRawQuery());
            JWTClaimsSet.Builder claims = validClaims(parameters.get("nonce"));
            Instant now = Instant.now();
            switch (failure) {
                case "issuer" -> claims.issuer("https://example.invalid");
                case "audience" -> claims.audience("another-client");
                case "authorizedParty" -> claims.audience(List.of(CLIENT_ID, "another-client")).claim("azp", "another-client");
                case "expiry" -> claims.expirationTime(Date.from(now.minusSeconds(1)));
                case "nonce" -> claims.claim("nonce", "another-nonce");
                case "subject" -> claims.subject(" ");
                case "issueTime" -> claims.issueTime(Date.from(now.plusSeconds(60)));
                default -> { }
            }
            this.returnedToken.set(sign(claims, "signature".equals(failure) ? otherKey : signingKey));
            this.callback(parameters, "state=" + parameters.get("state") + "&code=test-code&client_id=" + CLIENT_ID);
        })).isInstanceOf(IllegalStateException.class).hasMessage("ChatGPT identity could not be verified.");
        assertThat(this.exchangeCount.get()).isEqualTo(1);
    }

    /** 재시작한 서비스는 같은 연결을 복원하고 보호 파일 외에는 토큰을 반환하지 않는다. */
    @Test
    public void restoresCredentialsWithOwnerOnlyPermissions() throws Exception {
        UUID localUserId = UUID.randomUUID();
        AiAccountIdentityVo identity = this.signIn(localUserId);
        UUID connectionId = identity.getConnectionId();

        assertThat(this.service().getStatus(localUserId, connectionId)).isEqualTo(AiAccountConnectionStatus.READY);
        AiConnectionCredentialsVo saved = this.saved(connectionId);
        assertThat(saved.getAccessToken()).isEqualTo(INITIAL_ACCESS_TOKEN);
        assertThat(saved.getRefreshToken()).isEqualTo(INITIAL_REFRESH_TOKEN);
        assertThat(saved.getIdToken()).isEqualTo(this.returnedToken.get());
        assertThat(saved.getExpiresAt()).isAfter(Instant.now());
        assertThat(saved.getScopes()).containsExactlyInAnyOrder(DIRECT_SCOPE, "openid");
        assertThat(Files.getPosixFilePermissions(this.credentialsDirectory))
                .isEqualTo(PosixFilePermissions.fromString("rwx------"));
        try (Stream<Path> files = Files.list(this.credentialsDirectory)) {
            for (Path path : files.toList()) {
                assertThat(Files.getPosixFilePermissions(path)).isEqualTo(PosixFilePermissions.fromString("rw-------"));
            }
        }
        assertThat(JsonMapper.builder().build().writeValueAsString(saved))
                .doesNotContain(INITIAL_ACCESS_TOKEN, INITIAL_REFRESH_TOKEN, this.returnedToken.get());
        assertThatThrownBy(() -> this.service().getStatus(UUID.randomUUID(), connectionId))
                .hasMessage("ChatGPT connection is unavailable.");
    }

    /** 보호 권한을 잃은 파일이나 심볼릭 링크로 바뀐 파일은 사용할 수 없다. */
    @Test
    public void rejectsUnsafeCredentialFiles() throws Exception {
        UUID localUserId = UUID.randomUUID();
        UUID connectionId = this.signIn(localUserId).getConnectionId();
        Path file = this.credentialsDirectory.resolve(connectionId + ".properties");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        assertThatThrownBy(() -> this.service().getStatus(localUserId, connectionId))
                .hasMessage("ChatGPT protected credential storage is unavailable.");

        Path target = this.credentialsDirectory.resolve("unsafe-target");
        Files.move(file, target);
        Files.setPosixFilePermissions(target, PosixFilePermissions.fromString("rw-------"));
        Files.createSymbolicLink(file, target);
        assertThatThrownBy(() -> this.service().getStatus(localUserId, connectionId))
                .hasMessage("ChatGPT protected credential storage is unavailable.");
    }

    /** POSIX 0600이어도 macOS ACL이 다른 사용자에게 읽기를 허용하면 거부한다. */
    @Test
    @EnabledOnOs(OS.MAC)
    public void rejectsCredentialWithAdditionalMacReadAccess() throws Exception {
        UUID localUserId = UUID.randomUUID();
        UUID connectionId = this.signIn(localUserId).getConnectionId();
        Path file = this.credentialsDirectory.resolve(connectionId + ".properties");
        Process chmod = new ProcessBuilder("/bin/chmod", "+a", "everyone allow read", file.toString()).start();
        assertThat(chmod.waitFor(5, TimeUnit.SECONDS)).isTrue();
        assertThat(chmod.exitValue()).isZero();
        assertThat(Files.getPosixFilePermissions(file)).isEqualTo(PosixFilePermissions.fromString("rw-------"));
        assertThatThrownBy(() -> this.service().getStatus(localUserId, connectionId))
                .hasMessage("ChatGPT protected credential storage is unavailable.");
    }

    /** 원자 교체 전 중단된 파일의 자격은 다음 실행에서 채택하지 않는다. */
    @Test
    public void discardsInterruptedWriteOnRestart() throws Exception {
        UUID localUserId = UUID.randomUUID();
        UUID connectionId = this.signIn(localUserId).getConnectionId();
        Path pending = this.credentialsDirectory.resolve(connectionId + ".pending");
        Files.createFile(pending, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(pending, "accessToken=never-committed");
        assertThat(this.service().getStatus(localUserId, connectionId)).isEqualTo(AiAccountConnectionStatus.READY);
        assertThat(this.saved(connectionId).getAccessToken()).isEqualTo(INITIAL_ACCESS_TOKEN);
        assertThat(pending).doesNotExist();
    }

    /** 콜백에서 플랜 사용을 주장해도 토큰 응답의 실제 권한만 사용한다. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"openid"})
    public void keepsLoginWithoutGrantedPlanPermission(String scope) throws Exception {
        this.grantedScope.set(scope);
        this.initialExpiresIn.set(10);
        UUID localUserId = UUID.randomUUID();
        UUID connectionId = this.signIn(localUserId).getConnectionId();
        assertThat(this.saved(connectionId).getScopes()).doesNotContain(DIRECT_SCOPE);
        assertThat(this.service().refresh(localUserId, connectionId)).isEqualTo(AiAccountConnectionStatus.PLAN_USAGE_DISABLED);
        assertThat(this.exchangeCount.get()).isEqualTo(1);
    }

    /** 같은 연결의 동시 갱신은 저장된 회전 자격을 공유한다. */
    @Test
    public void serializesConcurrentRefreshes() throws Exception {
        this.initialExpiresIn.set(10);
        UUID localUserId = UUID.randomUUID();
        UUID connectionId = this.signIn(localUserId).getConnectionId();
        CountDownLatch refreshEntered = new CountDownLatch(1);
        CountDownLatch refreshRelease = new CountDownLatch(1);
        this.beforeRefresh.set(request -> {
            refreshEntered.countDown();
            await(refreshRelease);
        });
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<AiAccountConnectionStatus> first = executor.submit(() -> this.service().refresh(localUserId, connectionId));
            try {
                await(refreshEntered);
                Future<AiAccountConnectionStatus> second = executor.submit(() -> this.service().refresh(localUserId, connectionId));
                refreshRelease.countDown();
                assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(AiAccountConnectionStatus.READY);
                assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo(AiAccountConnectionStatus.READY);
            } finally {
                refreshRelease.countDown();
            }
        }
        assertThat(this.exchangeCount.get()).isEqualTo(2);
        assertThat(this.exchangedParameters.get()).containsEntry("client_id", CLIENT_ID)
                .containsEntry("refresh_token", INITIAL_REFRESH_TOKEN)
                .containsEntry("resource", "https://api.openai.com/v1").doesNotContainKey("scope");
        AiConnectionCredentialsVo saved = this.saved(connectionId);
        assertThat(saved.getAccessToken()).isEqualTo(ROTATED_ACCESS_TOKEN);
        assertThat(saved.getRefreshToken()).isEqualTo(ROTATED_REFRESH_TOKEN);
        assertThat(saved.getIdToken()).isEqualTo(this.returnedToken.get());
        assertThat(saved.getScopes()).containsExactly(DIRECT_SCOPE);
    }

    /** 일시 장애에는 자격을 보존하고 영구 실패에는 같은 발급 ID로 다시 로그인한다. */
    @Test
    public void preservesTransientFailureAndClearsPermanentlyInvalidTokens() throws Exception {
        this.initialExpiresIn.set(10);
        UUID localUserId = UUID.randomUUID();
        UUID connectionId = this.signIn(localUserId).getConnectionId();
        this.refreshStatus.set(503);
        this.refreshResponse.set("{\"error\":\"invalid_grant\"}");
        assertThatThrownBy(() -> this.service().refresh(localUserId, connectionId))
                .hasMessage("ChatGPT token refresh is temporarily unavailable.");
        assertThat(this.saved(connectionId).getRefreshToken()).isEqualTo(INITIAL_REFRESH_TOKEN);
        this.refreshStatus.set(400);
        assertThat(this.service().refresh(localUserId, connectionId)).isEqualTo(AiAccountConnectionStatus.SIGN_IN_REQUIRED);
        assertThat(this.saved(connectionId).getRefreshToken()).isNull();
        assertThat(this.saved(connectionId).getIdToken()).isNull();

        this.initialExpiresIn.set(3600);
        this.service().signInAgain(localUserId, connectionId, uri -> {
            assertThat(uri.toString()).doesNotContain(this.returnedToken.get(), INITIAL_REFRESH_TOKEN);
            Map<String, String> parameters = parseForm(uri.getRawQuery());
            assertThat(parameters).containsEntry("client_id", CLIENT_ID).doesNotContainKeys("agent_name_hint", "id_token_hint");
            this.returnedToken.set(sign(validClaims(parameters.get("nonce")), signingKey));
            assertThat(this.callback(parameters, "state=" + parameters.get("state") + "&code=returning").statusCode())
                    .isEqualTo(200);
        });
        assertThat(this.service().getStatus(localUserId, connectionId)).isEqualTo(AiAccountConnectionStatus.READY);
    }

    /** 만료된 자격은 갱신이 필요하며 새 응답에서 회수된 플랜 권한을 다시 활성화하지 않는다. */
    @Test
    public void appliesReducedScopesAfterRefreshingAnExpiredAccessToken() throws Exception {
        UUID localUserId = UUID.randomUUID();
        UUID connectionId = this.signIn(localUserId).getConnectionId();
        this.repository().withLock(connectionId, connection -> {
            AiConnectionCredentialsVo previous = connection.load().orElseThrow();
            connection.save(AiConnectionCredentialsVo.of(previous.getIdentity(), previous.getAccessToken(),
                    previous.getRefreshToken(), previous.getIdToken(), Instant.now().minusSeconds(1), previous.getScopes()));
            return null;
        });
        this.refreshResponse.set(this.refreshResponse.get().replace(DIRECT_SCOPE, "openid"));
        assertThat(this.service().getStatus(localUserId, connectionId)).isEqualTo(AiAccountConnectionStatus.REFRESH_REQUIRED);
        assertThat(this.service().refresh(localUserId, connectionId)).isEqualTo(AiAccountConnectionStatus.PLAN_USAGE_DISABLED);
        assertThat(this.saved(connectionId).getScopes()).containsExactly("openid");
        assertThat(this.saved(connectionId).getRefreshToken()).isEqualTo(ROTATED_REFRESH_TOKEN);
    }

    /** 진행 중인 갱신이 끝나면 회전 토큰을 폐기하며 해제 후 다시 갱신하지 않는다. */
    @Test
    public void disconnectClearsRotatedCredentialsAndPreventsReuse() throws Exception {
        this.initialExpiresIn.set(10);
        UUID localUserId = UUID.randomUUID();
        UUID connectionId = this.signIn(localUserId).getConnectionId();
        CountDownLatch refreshEntered = new CountDownLatch(1);
        CountDownLatch refreshRelease = new CountDownLatch(1);
        this.beforeRefresh.set(request -> {
            refreshEntered.countDown();
            await(refreshRelease);
        });
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<AiAccountConnectionStatus> refresh = executor.submit(() -> this.service().refresh(localUserId, connectionId));
            try {
                await(refreshEntered);
                Future<AiAccountConnectionStatus> disconnect = executor.submit(() -> this.service().disconnect(localUserId, connectionId));
                refreshRelease.countDown();
                assertThat(refresh.get(5, TimeUnit.SECONDS)).isEqualTo(AiAccountConnectionStatus.READY);
                assertThat(disconnect.get(5, TimeUnit.SECONDS)).isEqualTo(AiAccountConnectionStatus.REVOKED);
            } finally {
                refreshRelease.countDown();
            }
        }
        assertThat(this.revokedParameters.get()).containsEntry("token", ROTATED_REFRESH_TOKEN)
                .containsEntry("client_id", CLIENT_ID).containsEntry("token_type_hint", "refresh_token");
        assertThat(this.service().refresh(localUserId, connectionId)).isEqualTo(AiAccountConnectionStatus.REVOKED);
        assertThat(this.exchangeCount.get()).isEqualTo(2);
        assertThat(Files.readString(this.credentialsDirectory.resolve(connectionId + ".properties")))
                .doesNotContain(ROTATED_ACCESS_TOKEN, ROTATED_REFRESH_TOKEN, this.returnedToken.get());
    }

    /** 원격 폐기 장애를 재시도하고 확인하지 못해도 재시작 후 토큰은 사용하지 않는다. */
    @Test
    public void distinguishesUnconfirmedRevocation() throws Exception {
        UUID localUserId = UUID.randomUUID();
        UUID connectionId = this.signIn(localUserId).getConnectionId();
        this.revokeStatus.set(503);
        assertThat(this.service().disconnect(localUserId, connectionId)).isEqualTo(AiAccountConnectionStatus.REVOCATION_UNCONFIRMED);
        assertThat(this.revokeCount.get()).isEqualTo(3);
        assertThat(this.service().refresh(localUserId, connectionId)).isEqualTo(AiAccountConnectionStatus.REVOCATION_UNCONFIRMED);
        assertThat(this.saved(connectionId).getAccessToken()).isNull();
        assertThat(this.saved(connectionId).getRefreshToken()).isNull();
        assertThat(this.saved(connectionId).getIdToken()).isNull();
        assertThat(this.exchangeCount.get()).isEqualTo(1);
    }

    /** 인증 창을 닫은 뒤 대기를 취소하면 기존 자격을 유지하고 즉시 재시도할 수 있다. */
    @Test
    public void cancelsOnlyTheSelectedSignInOverHttp() throws Exception {
        BlockingQueue<URI> browserRequests = new LinkedBlockingQueue<>();
        try (ServletWebServerApplicationContext server = this.startManagementServer(browserRequests)) {
            String origin = this.managementOrigin(server);
            HttpResponse<String> first = this.managementRequest(origin, "POST", "", origin, true);
            this.assertStatus(first, 202, "NOT_REGISTERED", "SIGNING_IN", false);
            Map<String, String> abandoned = this.takeAuthorization(browserRequests);
            JsonNode attempt = JSON_MAPPER.readTree(first.body()).path("response");
            String cancelPath = "/sign-ins/" + attempt.path("signInId").asString();
            this.assertManagementError(this.managementRequest(origin, "DELETE", cancelPath, origin, false),
                    403, "AI_CONNECTION_FORBIDDEN");
            this.assertManagementError(this.managementRequest(origin, "DELETE", cancelPath, "https://foreign.example", true),
                    403, "AI_CONNECTION_FORBIDDEN");
            this.assertStatus(this.managementRequest(origin, "DELETE", cancelPath, origin, true),
                    200, "NOT_REGISTERED", "CANCELED", false);
            assertThatThrownBy(() -> this.callback(abandoned, "state=" + abandoned.get("state")))
                    .isInstanceOf(UncheckedIOException.class);
            assertThat(this.exchangeCount.get()).isZero();

            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true),
                    202, "NOT_REGISTERED", "SIGNING_IN", false);
            Map<String, String> retry = this.takeAuthorization(browserRequests);
            this.assertStatus(this.managementRequest(origin, "DELETE", cancelPath, origin, true),
                    200, "NOT_REGISTERED", "SIGNING_IN", false);
            this.approveManagementLogin(retry, SUBJECT, signingKey);
            this.awaitManagementStatus(origin, "READY", "SUCCEEDED", true);
            UUID connectionId = this.repository().loadInstallation().orElseThrow().getConnectionId();
            HttpResponse<String> reauthentication = this.managementRequest(origin, "POST", "/reauthentication", origin, true);
            this.takeAuthorization(browserRequests);
            JsonNode pending = JSON_MAPPER.readTree(reauthentication.body()).path("response");
            assertThat(JSON_MAPPER.readTree(this.managementRequest(origin, "GET", "", null, false).body())
                    .path("response")).isEqualTo(pending);
            String retryPath = "/sign-ins/" + pending.path("signInId").asString();
            this.assertStatus(this.managementRequest(origin, "DELETE", retryPath, origin, true),
                    200, "READY", "CANCELED", true);
            assertThat(this.repository().loadInstallation().orElseThrow().getConnectionId()).isEqualTo(connectionId);
            assertThat(this.exchangeCount.get()).isEqualTo(1);
            this.assertStatus(this.managementRequest(origin, "POST", "/reauthentication", origin, true),
                    202, "READY", "SIGNING_IN", true);
            this.approveManagementLogin(this.takeAuthorization(browserRequests), SUBJECT, signingKey);
            this.awaitManagementStatus(origin, "READY", "SUCCEEDED", true);
        }
    }

    /** 공용 AI 호출의 일반 오류와 조회는 한도 안내를 유지하고 같은 연결의 재시도 성공만 해제한다. */
    @Test
    public void clearsLimitAfterSuccessfulPlanRequest() throws InterruptedException {
        UUID userId = UUID.randomUUID();
        UUID connectionId = this.signIn(userId).getConnectionId();
        AiAccountConnectionService service = this.service();
        for (ErrorCode code : List.of(ErrorCode.AI_GENERATION_USAGE_LIMIT, ErrorCode.AI_GENERATION_UNAVAILABLE)) {
            assertThatThrownBy(() -> service.withPlanAccess(userId, connectionId, token -> {
                throw new ApiException(code);
            })).hasMessage(code.name());
            assertThat(service.getStatus(userId, connectionId)).isEqualTo(AiAccountConnectionStatus.READY);
            assertThat(service.refresh(userId, connectionId)).isEqualTo(AiAccountConnectionStatus.READY);
            assertThat(service.isUsageLimitReached(userId, connectionId)).isTrue();
        }
        String result = service.withPlanAccess(userId, connectionId, token -> "completed");
        assertThat(result).isEqualTo("completed");
        assertThat(service.isUsageLimitReached(userId, connectionId)).isFalse();
    }

    /** 계정 전환 시 분리된 이전 요청의 늦은 한도 오류는 새 상태를 덮어쓰지 않는다. */
    @Test
    public void ignoresLateLimitAfterLogout() throws InterruptedException {
        UUID userId = UUID.randomUUID();
        UUID connectionId = this.signIn(userId).getConnectionId();
        AiAccountConnectionService service = this.service();
        assertThatThrownBy(() -> service.withPlanAccess(userId, connectionId, token -> {
            service.clearUsageLimits(userId);
            throw new ApiException(ErrorCode.AI_GENERATION_USAGE_LIMIT);
        })).hasMessage(ErrorCode.AI_GENERATION_USAGE_LIMIT.name());
        assertThat(service.isUsageLimitReached(userId, connectionId)).isFalse();
    }

    /** 재인증이 성공해도 같은 연결에서 확인된 생성 한도는 유지된다. */
    @Test
    public void preservesUsageLimitAcrossReauthentication() throws Exception {
        BlockingQueue<URI> browserRequests = new LinkedBlockingQueue<>();
        try (ServletWebServerApplicationContext server = this.startManagementServer(browserRequests)) {
            String origin = this.managementOrigin(server);
            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true),
                    202, "NOT_REGISTERED", "SIGNING_IN", false);
            this.approveManagementLogin(this.takeAuthorization(browserRequests), SUBJECT, signingKey);
            this.awaitManagementStatus(origin, "READY", "SUCCEEDED", true);
            AiInstallationConnectionVo installation = this.repository().loadInstallation().orElseThrow();
            AiAccountConnectionService service = server.getBean(AiAccountConnectionService.class);
            UUID userId = installation.getLocalUserId();
            UUID connectionId = installation.getConnectionId();
            assertThatThrownBy(() -> service.withPlanAccess(userId, connectionId, token -> {
                throw new ApiException(ErrorCode.AI_GENERATION_USAGE_LIMIT);
            })).hasMessage(ErrorCode.AI_GENERATION_USAGE_LIMIT.name());
            assertThat(service.isUsageLimitReached(UUID.randomUUID(), connectionId)).isFalse();
            assertThat(service.isUsageLimitReached(userId, UUID.randomUUID())).isFalse();
            // 같은 자격 파일을 다시 읽는 새 서비스는 재기동 또는 다른 프로세스처럼 한도 안내를 공유하지 않는다.
            AiAccountConnectionService restartedService = this.service();
            assertThat(restartedService.getStatus(userId, connectionId)).isEqualTo(AiAccountConnectionStatus.READY);
            assertThat(restartedService.isUsageLimitReached(userId, connectionId)).isFalse();
            HttpResponse<String> pending = this.managementRequest(origin, "POST", "/reauthentication", origin, true);
            this.assertStatus(pending, 202, "READY", "SIGNING_IN", false);
            this.approveManagementLogin(this.takeAuthorization(browserRequests), SUBJECT, signingKey);
            this.awaitManagementStatus(origin, "READY", "SUCCEEDED", false);
            service.disconnect(userId, connectionId);
            assertThat(service.isUsageLimitReached(userId, connectionId)).isFalse();
        }
    }

    /** 활성·해제·원격 폐기 미확인 연결을 초기화해도 설치 사용자를 보존하고 다음 로그인만 신규 등록한다. */
    @ParameterizedTest
    @ValueSource(strings = {"READY", "REVOKED", "REVOCATION_UNCONFIRMED"})
    public void resetsOnlyCurrentRegistrationOverHttp(String initialStatus) throws Exception {
        BlockingQueue<URI> browserRequests = new LinkedBlockingQueue<>();
        String path = "/registration";
        AiInstallationConnectionVo installation;
        try (ServletWebServerApplicationContext server = this.startManagementServer(browserRequests)) {
            String origin = this.managementOrigin(server);
            this.assertStatus(this.managementRequest(origin, "DELETE", path, origin, true),
                    200, "NOT_REGISTERED", "IDLE", false);
            assertThat(this.repository().loadInstallation()).isEmpty();
            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true),
                    202, "NOT_REGISTERED", "SIGNING_IN", false);
            Map<String, String> login = this.takeAuthorization(browserRequests);
            this.assertManagementError(this.managementRequest(origin, "DELETE", path, origin, true),
                    409, "AI_CONNECTION_BUSY");
            this.approveManagementLogin(login, SUBJECT, signingKey);
            this.awaitManagementStatus(origin, "READY", "SUCCEEDED", true);
            installation = this.repository().loadInstallation().orElseThrow();
            this.assertManagementError(this.managementRequest(origin, "DELETE", path, origin, false),
                    403, "AI_CONNECTION_FORBIDDEN");
            this.assertManagementError(this.managementRequest(origin, "DELETE", path, "https://foreign.example", true),
                    403, "AI_CONNECTION_FORBIDDEN");
            this.assertManagementError(this.managementRequest(origin, "DELETE", path + "?id=1", origin, true),
                    400, "INVALID_REQUEST");
            assertThat(this.saved(installation.getConnectionId()).getAccessToken()).isNotNull();
            if (!"READY".equals(initialStatus)) {
                this.revokeStatus.set("REVOKED".equals(initialStatus) ? 200 : 503);
                this.assertStatus(this.managementRequest(origin, "DELETE", "", origin, true),
                        200, initialStatus, "SUCCEEDED", false);
            }
            this.assertStatus(this.managementRequest(origin, "DELETE", path, origin, true),
                    200, "NOT_REGISTERED", "SUCCEEDED", false);
            this.assertStatus(this.managementRequest(origin, "DELETE", path, origin, true),
                    200, "NOT_REGISTERED", "SUCCEEDED", false);
            assertThat(this.revokeCount.get()).isEqualTo("REVOCATION_UNCONFIRMED".equals(initialStatus) ? 3 : 1);
            assertThat(this.credentialsDirectory.resolve(installation.getConnectionId() + ".properties")).doesNotExist();
            AiInstallationConnectionVo cleared = this.repository().loadInstallation().orElseThrow();
            assertThat(cleared.getConnectionId()).isNull();
            assertThat(cleared.getLocalUserId()).isEqualTo(installation.getLocalUserId());
        }
        try (ServletWebServerApplicationContext server = this.startManagementServer(browserRequests)) {
            String origin = this.managementOrigin(server);
            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true),
                    202, "NOT_REGISTERED", "SIGNING_IN", false);
            Map<String, String> login = this.takeAuthorization(browserRequests);
            assertThat(login).containsEntry("client_id", "dynamic_agent_client").containsEntry("agent_name_hint", "Catchup");
            this.approveManagementLogin(login, SUBJECT, signingKey);
            this.awaitManagementStatus(origin, "READY", "SUCCEEDED", true);
            AiInstallationConnectionVo registered = this.repository().loadInstallation().orElseThrow();
            assertThat(registered.getLocalUserId()).isEqualTo(installation.getLocalUserId());
            assertThat(registered.getConnectionId()).isNotEqualTo(installation.getConnectionId());
        }
    }

    /** 해제 결과와 관계없이 재시작 후 기존 등록을 사용하고 동일 계정만 다시 연결한다. */
    @ParameterizedTest
    @ValueSource(ints = {200, 503})
    public void reconnectsWithSavedClientAfterDisconnect(int revokeStatus) throws Exception {
        BlockingQueue<URI> browserRequests = new LinkedBlockingQueue<>();
        String disconnectedStatus = revokeStatus == 200 ? "REVOKED" : "REVOCATION_UNCONFIRMED";
        UUID connectionId;
        try (ServletWebServerApplicationContext server = this.startManagementServer(browserRequests)) {
            String origin = this.managementOrigin(server);
            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true),
                    202, "NOT_REGISTERED", "SIGNING_IN", false);
            Map<String, String> firstLogin = this.takeAuthorization(browserRequests);
            assertThat(firstLogin).containsEntry("client_id", "dynamic_agent_client");
            this.approveManagementLogin(firstLogin, SUBJECT, signingKey);
            this.awaitManagementStatus(origin, "READY", "SUCCEEDED", true);
            connectionId = this.repository().loadInstallation().orElseThrow().getConnectionId();
            this.revokeStatus.set(revokeStatus);
            this.assertStatus(this.managementRequest(origin, "DELETE", "", origin, true),
                    200, disconnectedStatus, "SUCCEEDED", false);
        }

        try (ServletWebServerApplicationContext server = this.startManagementServer(browserRequests)) {
            String origin = this.managementOrigin(server);
            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true),
                    202, disconnectedStatus, "SIGNING_IN", false);
            Map<String, String> wrongAccount = this.takeAuthorization(browserRequests);
            assertThat(wrongAccount).containsEntry("client_id", CLIENT_ID).doesNotContainKey("agent_name_hint");
            this.approveManagementLogin(wrongAccount, "different-private-subject", signingKey);
            this.awaitManagementStatus(origin, disconnectedStatus, "FAILED", false);
            assertThat(this.saved(connectionId).getAccessToken()).isNull();
            assertThat(browserRequests).isEmpty();

            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true),
                    202, disconnectedStatus, "SIGNING_IN", false);
            Map<String, String> reconnect = this.takeAuthorization(browserRequests);
            assertThat(reconnect).containsEntry("client_id", CLIENT_ID).doesNotContainKey("agent_name_hint");
            this.approveManagementLogin(reconnect, SUBJECT, signingKey);
            this.awaitManagementStatus(origin, "READY", "SUCCEEDED", true);
            assertThat(this.repository().loadInstallation().orElseThrow().getConnectionId()).isEqualTo(connectionId);
            assertThat(this.saved(connectionId).getIdentity().getClientId()).isEqualTo(CLIENT_ID);
        }
    }

    /** 실제 HTTP에서 연결 공유, 재인증, 새 계정 전환과 경합을 확인한다. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    public void managesCurrentConnectionOverLocalHttp(CapturedOutput output) throws Exception {
        BlockingQueue<URI> authorizationUriQueue = new LinkedBlockingQueue<>();
        AiInstallationConnectionVo original;
        AiInstallationConnectionVo replacement;
        try (ServletWebServerApplicationContext server = this.startManagementServer(authorizationUriQueue)) {
            String origin = this.managementOrigin(server);
            HttpResponse<String> contractResponse = this.browser.send(
                    HttpRequest.newBuilder(URI.create(origin + "/v3/api-docs")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(contractResponse.statusCode()).isEqualTo(200);
            JsonNode paths = JSON_MAPPER.readTree(contractResponse.body()).path("paths");
            assertThat(paths.path(CONNECTION_PATH + "/sign-ins/{signInId}").path("delete").path("responses").has("200")).isTrue();
            assertThat(paths.path(CONNECTION_PATH).path("post").path("description").asString())
                    .contains("기존 Client ID", "동일 계정");
            assertThat(paths.path(CONNECTION_PATH).path("post").path("responses").has("202")).isTrue();
            assertThat(paths.path(CONNECTION_PATH).path("get").path("responses").has("403")).isTrue();
            assertThat(paths.path(CONNECTION_PATH).path("delete").path("responses").has("409")).isTrue();
            assertThat(paths.path(CONNECTION_PATH + "/registration").path("delete").path("responses").has("200")).isTrue();
            assertThat(paths.path(CONNECTION_PATH + "/reauthentication").path("post").path("responses").has("404")).isTrue();
            this.assertStatus(this.managementRequest(origin, "GET", "", null, false),
                    200, "NOT_REGISTERED", "IDLE", false);
            assertThat(this.credentialsDirectory).doesNotExist();
            this.assertManagementError(this.managementRequest(origin, "POST", "/reauthentication", origin, true),
                    404, "AI_CONNECTION_NOT_REGISTERED");
            this.assertManagementError(this.managementRequest(origin, "POST", "", null, true), 403, "AI_CONNECTION_FORBIDDEN");
            this.assertManagementError(this.managementRequest(origin, "POST", "", origin, false), 403, "AI_CONNECTION_FORBIDDEN");
            this.assertManagementError(this.managementRequest(origin, "POST", "", "https://foreign.example", true),
                    403, "AI_CONNECTION_FORBIDDEN");
            this.assertManagementError(this.managementRequest(origin, "GET", "", "null", false), 403, "AI_CONNECTION_FORBIDDEN");
            this.assertManagementError(this.managementRequest(origin, "DELETE", "", "https://foreign.example", true),
                    403, "AI_CONNECTION_FORBIDDEN");
            this.assertManagementError(this.managementRequest(origin, "GET", "?connectionId=" + UUID.randomUUID(), null, false),
                    400, "INVALID_REQUEST");
            try (Socket socket = new Socket("127.0.0.1", server.getWebServer().getPort())) {
                socket.setSoTimeout(3000);
                socket.getOutputStream().write(("GET " + CONNECTION_PATH + " HTTP/1.1\r\n"
                        + "Host: rebound.example\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                assertThat(new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8)).startsWith("HTTP/1.1 403");
            }
            assertThat(authorizationUriQueue).isEmpty();
            assertThat(this.exchangeCount.get()).isZero();

            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true), 202, "NOT_REGISTERED", "SIGNING_IN", false);
            Map<String, String> login = this.takeAuthorization(authorizationUriQueue);
            assertThat(login).containsEntry("client_id", "dynamic_agent_client");
            this.assertStatus(this.managementRequest(origin, "GET", "", null, false), 200, "NOT_REGISTERED", "SIGNING_IN", false);
            this.assertManagementError(this.managementRequest(origin, "POST", "", origin, true), 409, "AI_CONNECTION_BUSY");
            this.assertManagementError(this.managementRequest(origin, "DELETE", "", origin, true), 409, "AI_CONNECTION_BUSY");
            this.approveManagementLogin(login, SUBJECT, signingKey);
            this.awaitManagementStatus(origin, "READY", "SUCCEEDED", true);
            original = this.repository().loadInstallation().orElseThrow();
            assertThat(this.saved(original.getConnectionId()).getIdentity().getLocalUserId()).isEqualTo(original.getLocalUserId());
            assertThat(Files.getPosixFilePermissions(this.credentialsDirectory)).isEqualTo(PosixFilePermissions.fromString("rwx------"));
            assertThat(Files.getPosixFilePermissions(this.credentialsDirectory.resolve("installation.properties")))
                    .isEqualTo(PosixFilePermissions.fromString("rw-------"));

            this.assertStatus(this.managementRequest(origin, "POST", "/reauthentication", origin, true),
                    202, "READY", "SIGNING_IN", true);
            Map<String, String> reauthentication = this.takeAuthorization(authorizationUriQueue);
            assertThat(reauthentication).containsEntry("client_id", CLIENT_ID);
            this.assertStatus(this.managementRequest(origin, "GET", "", null, false), 200, "READY", "SIGNING_IN", true);
            this.approveManagementLogin(reauthentication, "different-private-subject", signingKey);
            this.awaitManagementStatus(origin, "READY", "FAILED", true);
            assertThat(this.saved(original.getConnectionId()).getIdentity().getSubject()).isEqualTo(SUBJECT);

            this.assertStatus(this.managementRequest(origin, "POST", "/reauthentication", origin, true),
                    202, "READY", "SIGNING_IN", true);
            reauthentication = this.takeAuthorization(authorizationUriQueue);
            this.approveManagementLogin(reauthentication, SUBJECT, signingKey);
            this.awaitManagementStatus(origin, "READY", "SUCCEEDED", true);
            assertThat(this.repository().loadInstallation().orElseThrow().getConnectionId()).isEqualTo(original.getConnectionId());

            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true), 202, "READY", "SIGNING_IN", true);
            Map<String, String> canceled = this.takeAuthorization(authorizationUriQueue);
            this.callback(canceled, "state=" + canceled.get("state") + "&error=access_denied&error_description=private-provider-error");
            this.awaitManagementStatus(origin, "READY", "CANCELED", true);
            assertThat(this.repository().loadInstallation().orElseThrow().getConnectionId()).isEqualTo(original.getConnectionId());

            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true), 202, "READY", "SIGNING_IN", true);
            this.initialTokenStatus.set(503);
            this.approveManagementLogin(this.takeAuthorization(authorizationUriQueue), SUBJECT, signingKey);
            this.awaitManagementStatus(origin, "READY", "FAILED", true);
            assertThat(this.repository().loadInstallation().orElseThrow().getConnectionId()).isEqualTo(original.getConnectionId());
            this.initialTokenStatus.set(200);

            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true), 202, "READY", "SIGNING_IN", true);
            this.approveManagementLogin(this.takeAuthorization(authorizationUriQueue), "different-private-subject", otherKey);
            this.awaitManagementStatus(origin, "READY", "FAILED", true);
            assertThat(this.repository().loadInstallation().orElseThrow().getConnectionId()).isEqualTo(original.getConnectionId());

            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true), 202, "READY", "SIGNING_IN", true);
            Map<String, String> failedPointerWrite = this.takeAuthorization(authorizationUriQueue);
            Files.createFile(this.credentialsDirectory.resolve("installation.pending"),
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            this.approveManagementLogin(failedPointerWrite, "different-private-subject", signingKey);
            this.awaitManagementStatus(origin, "READY", "FAILED", true);
            assertThat(this.repository().loadInstallation().orElseThrow().getConnectionId()).isEqualTo(original.getConnectionId());

            this.assertStatus(this.managementRequest(origin, "POST", "", origin, true), 202, "READY", "SIGNING_IN", true);
            this.approveManagementLogin(this.takeAuthorization(authorizationUriQueue), "different-private-subject", signingKey);
            this.awaitManagementStatus(origin, "READY", "SUCCEEDED", true);
            replacement = this.repository().loadInstallation().orElseThrow();
            assertThat(replacement.getLocalUserId()).isEqualTo(original.getLocalUserId());
            assertThat(replacement.getConnectionId()).isNotEqualTo(original.getConnectionId());
        }

        AiConnectionCredentialsVo credentials = this.saved(replacement.getConnectionId());
        try (ServletWebServerApplicationContext server = this.startManagementServer(authorizationUriQueue)) {
            String origin = this.managementOrigin(server);
            this.assertStatus(this.managementRequest(origin, "GET", "", null, false), 200, "READY", "IDLE", true);
            this.repository().withLock(replacement.getConnectionId(), connection -> {
                connection.save(AiConnectionCredentialsVo.of(credentials.getIdentity(), credentials.getAccessToken(),
                        credentials.getRefreshToken(), credentials.getIdToken(), Instant.now().minusSeconds(1), credentials.getScopes()));
                return null;
            });
            this.assertStatus(this.managementRequest(origin, "GET", "", null, false), 200, "REFRESH_REQUIRED", "IDLE", false);

            CountDownLatch revocationStarted = new CountDownLatch(1);
            CountDownLatch finishRevocation = new CountDownLatch(1);
            this.beforeRevoke.set(request -> {
                revocationStarted.countDown();
                await(finishRevocation);
            });
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                Future<HttpResponse<String>> disconnect = executor.submit(() -> this.managementRequest(origin, "DELETE", "", origin, true));
                try {
                    await(revocationStarted);
                    this.assertStatus(this.managementRequest(origin, "GET", "", null, false),
                            200, "REVOCATION_UNCONFIRMED", "DISCONNECTING", false);
                    this.assertManagementError(this.managementRequest(origin, "POST", "", origin, true), 409, "AI_CONNECTION_BUSY");
                    this.assertManagementError(this.managementRequest(origin, "DELETE", "", origin, true), 409, "AI_CONNECTION_BUSY");
                } finally {
                    finishRevocation.countDown();
                }
                this.assertStatus(disconnect.get(5, TimeUnit.SECONDS), 200, "REVOKED", "SUCCEEDED", false);
            }
            this.assertStatus(this.managementRequest(origin, "DELETE", "", origin, true), 200, "REVOKED", "SUCCEEDED", false);
            assertThat(this.revokeCount.get()).isEqualTo(1);
            assertThat(this.saved(replacement.getConnectionId()).getAccessToken()).isNull();
        }

        try (ServletWebServerApplicationContext server = this.startManagementServer(authorizationUriQueue)) {
            String origin = this.managementOrigin(server);
            this.assertStatus(this.managementRequest(origin, "GET", "", null, false), 200, "REVOKED", "IDLE", false);
            AiAccountIdentityVo otherOwner = AiAccountIdentityVo.of(replacement.getConnectionId(), UUID.randomUUID(),
                    credentials.getIdentity().getIssuer(), credentials.getIdentity().getSubject(), CLIENT_ID);
            this.repository().withLock(replacement.getConnectionId(), connection -> {
                connection.save(AiConnectionCredentialsVo.withoutTokens(otherOwner, AiConnectionCredentialsVo.State.REVOKED));
                return null;
            });
            this.assertManagementError(this.managementRequest(origin, "GET", "", null, false), 503, "AI_CONNECTION_UNAVAILABLE");
            this.assertManagementError(this.managementRequest(origin, "DELETE", "", origin, true), 503, "AI_CONNECTION_UNAVAILABLE");
        }
        assertThat(output.getAll()).doesNotContain(INITIAL_ACCESS_TOKEN, INITIAL_REFRESH_TOKEN, this.returnedToken.get(),
                CLIENT_ID, SUBJECT, "different-private-subject", "private-provider-error",
                original.getConnectionId().toString(), original.getLocalUserId().toString());
    }

    /** 자격 VO가 권한을 복사하며 저장 자격의 토큰 정책은 서비스에서 검증하는지 확인한다. */
    @Test
    public void validatesStoredTokensInServiceAndRetainsDefensiveScopeCopy() throws Exception {
        UUID connectionId = UUID.randomUUID();
        UUID localUserId = UUID.randomUUID();
        AiAccountIdentityVo identity = AiAccountIdentityVo.of(connectionId, localUserId, OpenAiAccountConnector.ISSUER,
                SUBJECT, CLIENT_ID);
        Set<String> grantedScopes = new HashSet<>(Set.of(DIRECT_SCOPE));
        AiConnectionCredentialsVo credentials = AiConnectionCredentialsVo.of(identity, " ", INITIAL_REFRESH_TOKEN,
                "id-token", Instant.now().plusSeconds(60), grantedScopes);
        grantedScopes.clear();
        assertThat(credentials.getScopes()).containsExactly(DIRECT_SCOPE);
        this.repository().withLock(connectionId, connection -> {
            connection.save(credentials);
            return null;
        });
        assertThatThrownBy(() -> this.service().getSavedStatus(localUserId, connectionId))
                .isInstanceOf(IllegalStateException.class).hasMessage("ChatGPT credential tokens are incomplete.");
    }

    private ServletWebServerApplicationContext startManagementServer(BlockingQueue<URI> authorizationUriQueue) {
        return (ServletWebServerApplicationContext) new SpringApplicationBuilder(ManagementHttpConfiguration.class)
                .initializers(context -> {
                    ServletWebServerApplicationContext webContext = (ServletWebServerApplicationContext) context;
                    webContext.registerBean(AiConnectionCredentialRepository.class, this::repository);
                    webContext.registerBean(OpenAiAccountConnector.class, () -> this.provider);
                    webContext.registerBean(AiConnectionBrowser.class, () -> new AiConnectionBrowser() {
                        @Override
                        public void open(URI authorizationUri) {
                            authorizationUriQueue.add(authorizationUri);
                        }
                    });
                }).run("--server.port=0", "--catchup.ai.openai.preferences-path=" + this.preferences.absolutePath(),
                        "--catchup.ai.openai.callback-timeout=20s");
    }

    private String managementOrigin(ServletWebServerApplicationContext server) {
        return "http://127.0.0.1:" + server.getWebServer().getPort();
    }

    private HttpResponse<String> managementRequest(String serverOrigin, String method, String suffix, String origin, boolean csrf)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(serverOrigin + CONNECTION_PATH + suffix))
                .method(method, HttpRequest.BodyPublishers.noBody()).timeout(Duration.ofSeconds(3));
        if (origin != null) {
            request.header("Origin", origin);
        }
        if (csrf) {
            request.header("X-Catchup-Request", "1");
        }
        return this.browser.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private Map<String, String> takeAuthorization(BlockingQueue<URI> authorizationUriQueue) throws InterruptedException {
        URI authorizationUri = authorizationUriQueue.poll(5, TimeUnit.SECONDS);
        assertThat(authorizationUri).isNotNull();
        return parseForm(authorizationUri.getRawQuery());
    }

    private void approveManagementLogin(Map<String, String> parameters, String subject, RSAKey key) {
        this.returnedToken.set(sign(validClaims(parameters.get("nonce")).subject(subject), key));
        assertThat(this.callback(parameters, "state=" + parameters.get("state") + "&code=test-code&client_id=" + CLIENT_ID)
                .statusCode()).isEqualTo(200);
    }

    private void awaitManagementStatus(String origin, String status, String operation, boolean generationAvailable)
            throws IOException, InterruptedException {
        HttpResponse<String> response;
        long timeout = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        do {
            response = this.managementRequest(origin, "GET", "", null, false);
            if (operation.equals(JSON_MAPPER.readTree(response.body()).path("response").path("operationStatus").asString())) {
                break;
            }
            TimeUnit.MILLISECONDS.sleep(20);
        } while (System.nanoTime() < timeout);
        this.assertStatus(response, 200, status, operation, generationAvailable);
    }

    private void assertStatus(HttpResponse<String> response, int statusCode, String state, String operation,
            boolean generationAvailable) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(statusCode);
        this.assertPrivateResponse(response);
        JsonNode expected = JSON_MAPPER.readTree("{\"error\":null,\"error_message\":null,\"response\":"
                + "{\"connectionStatus\":\"" + state + "\",\"operationStatus\":\"" + operation
                + "\",\"generationAvailable\":" + generationAvailable + "}}");
        JsonNode actual = JSON_MAPPER.readTree(response.body());
        if ("READY".equals(state) && !generationAvailable) {
            ((ObjectNode) expected.path("response")).put("usageLimitReached", true);
        }
        if ("SIGNING_IN".equals(operation)) {
            ObjectNode data = (ObjectNode) actual.path("response");
            assertThat(UUID.fromString(data.remove("signInId").asString())).isNotNull();
            assertThat(data.remove("signInExpiresAt").asLong()).isBetween(System.currentTimeMillis(),
                    System.currentTimeMillis() + 20000L);
        }
        assertThat(actual).isEqualTo(expected);
    }

    private void assertManagementError(HttpResponse<String> response, int statusCode, String code) {
        assertThat(response.statusCode()).isEqualTo(statusCode);
        this.assertPrivateResponse(response);
        JsonNode body = JSON_MAPPER.readTree(response.body());
        assertThat(body.path("error").asString()).isEqualTo(code);
        assertThat(body.path("response").isNull()).isTrue();
    }

    private void assertPrivateResponse(HttpResponse<String> response) {
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(response.body()).doesNotContain(INITIAL_ACCESS_TOKEN, INITIAL_REFRESH_TOKEN, CLIENT_ID, SUBJECT,
                "private-provider-error", "different-private-subject", "localUserId", "connectionId", "idToken");
        if (this.returnedToken.get() != null) {
            assertThat(response.body()).doesNotContain(this.returnedToken.get());
        }
    }

    /** 실제 서블릿과 연결 관리를 제공자 대역 및 임시 로컬 저장 경로에 연결한다. */
    @TestConfiguration
    @EnableAutoConfiguration(excludeName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration",
            "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration"
    })
    @Import({AiConnectionController.class, AiConnectionRequestGuard.class, AiConnectionManagementServiceImpl.class,
            AiAccountConnectionService.class, ApiExceptionHandler.class})
    public static class ManagementHttpConfiguration {
    }

    private AiAccountIdentityVo signIn(UUID localUserId) throws InterruptedException {
        return this.service().signIn(localUserId, uri -> {
            Map<String, String> parameters = parseForm(uri.getRawQuery());
            this.returnedToken.set(sign(validClaims(parameters.get("nonce")), signingKey));
            String query = "state=" + parameters.get("state") + "&code=test-code&client_id=" + CLIENT_ID + "&scope=" + DIRECT_SCOPE;
            assertThat(this.callback(parameters, query).statusCode()).isEqualTo(200);
        });
    }

    private AiConnectionCredentialsVo saved(UUID connectionId) throws InterruptedException {
        return this.repository().withLock(connectionId, connection -> connection.load().orElseThrow());
    }

    private LocalAiConnectionCredentialRepository repository() {
        return new LocalAiConnectionCredentialRepository(this.credentialsDirectory);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for the test operation.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Test operation interrupted.");
        }
    }

    private AiAccountConnectionService service() {
        OpenAiConnectionSettings settings = new OpenAiConnectionSettings(this.preferences.absolutePath(), Duration.ofSeconds(5));
        return new AiAccountConnectionService(this.provider, settings, this.repository());
    }

    private ApplicationContextRunner connectionContext(Map<String, Object> environmentVariables) {
        return new ApplicationContextRunner()
                .withPropertyValues("spring.config.location=classpath:/isolated.yml")
                .withInitializer(context -> {
                    String sourceName = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
                    context.getEnvironment().getPropertySources()
                            .replace(sourceName, new SystemEnvironmentPropertySource(sourceName, environmentVariables));
                })
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(AiAccountConnectionService.class)
                .withBean(OpenAiAccountConnector.class, () -> this.provider)
                .withBean(LocalAiConnectionCredentialRepository.class, this::repository);
    }

    private HttpResponse<String> callback(Map<String, String> parameters, String query) {
        URI uri = URI.create(parameters.get("redirect_uri") + "?" + query);
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(3)).GET().build();
        try {
            return this.browser.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Test browser interrupted.");
        }
    }

    private static JWTClaimsSet.Builder validClaims(String nonce) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder().issuer(OpenAiAccountConnector.ISSUER).audience(CLIENT_ID).subject(SUBJECT)
                .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(60))).claim("nonce", nonce);
    }

    private static String sign(JWTClaimsSet.Builder claims, RSAKey key) {
        try {
            SignedJWT token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims.build());
            token.sign(new RSASSASigner(key));
            return token.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not sign test ID token.");
        }
    }

    private static Map<String, String> parseForm(String query) {
        Map<String, String> parameters = new HashMap<>();
        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            parameters.put(URLDecoder.decode(parts[0], StandardCharsets.UTF_8), URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return parameters;
    }

    private static void writeJson(HttpExchange request, String json) throws IOException {
        writeJson(request, 200, json);
    }

    private static void writeJson(HttpExchange request, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        request.getResponseHeaders().set("Content-Type", "application/json");
        request.sendResponseHeaders(status, bytes.length);
        request.getResponseBody().write(bytes);
    }
}

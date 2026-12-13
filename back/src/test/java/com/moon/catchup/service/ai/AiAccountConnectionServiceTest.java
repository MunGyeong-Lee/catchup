package com.moon.catchup.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moon.catchup.domain.ai.AiAccountIdentityVo;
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
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.prefs.Preferences;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** 실제 루프백 HTTP 요청과 테스트용 OpenAI 서버로 등록과 신원 검증을 확인한다. */
public class AiAccountConnectionServiceTest {
    private static final String CLIENT_ID = "oaiapp_test";
    private static final String SUBJECT = "test-subject";
    private static RSAKey signingKey;
    private static RSAKey otherKey;

    private final HttpClient browser = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final AtomicReference<Map<String, String>> exchangedParameters = new AtomicReference<>();
    private final AtomicReference<String> returnedToken = new AtomicReference<>();
    private final AtomicInteger exchangeCount = new AtomicInteger();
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
        this.preferences = Preferences.userRoot().node("com/moon/catchup/test/" + UUID.randomUUID());
        this.providerServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.providerServer.createContext("/token", request -> {
            try (request) {
                this.exchangeCount.incrementAndGet();
                this.exchangedParameters.set(parseForm(new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                writeJson(request, "{\"id_token\":\"" + this.returnedToken.get() + "\"}");
            }
        });
        this.providerServer.createContext("/jwks", request -> {
            try (request) {
                writeJson(request, new JWKSet(signingKey.toPublicJWK()).toString());
            }
        });
        this.providerServer.start();
        String origin = "http://127.0.0.1:" + this.providerServer.getAddress().getPort();
        this.provider = new OpenAiAccountConnector(URI.create(origin + "/token"), URI.create(origin + "/jwks"));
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

    private AiAccountConnectionService service() {
        OpenAiConnectionSettings settings = new OpenAiConnectionSettings(this.preferences.absolutePath(), Duration.ofSeconds(5));
        return new AiAccountConnectionService(this.provider, settings);
    }

    private ApplicationContextRunner connectionContext(Map<String, Object> environmentVariables) {
        return new ApplicationContextRunner()
                .withInitializer(context -> {
                    String sourceName = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
                    context.getEnvironment().getPropertySources()
                            .replace(sourceName, new SystemEnvironmentPropertySource(sourceName, environmentVariables));
                })
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(AiAccountConnectionService.class)
                .withBean(OpenAiAccountConnector.class, () -> this.provider);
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
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        request.getResponseHeaders().set("Content-Type", "application/json");
        request.sendResponseHeaders(200, bytes.length);
        request.getResponseBody().write(bytes);
    }
}

package com.moon.catchup.service.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository.LockedInstallation;
import com.moon.catchup.repository.ai.LocalAiConnectionCredentialRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public class OpenAiParagraphGenerationProviderTest {
    private static final String INPUT = "Write a paragraph about a fictional blue paper kite.";
    private static final String PARAGRAPH = "A blue paper kite rose above the meadow.";
    private static final String ACCESS_TOKEN = "synthetic-access-token";
    private static final String REFRESHED_TOKEN = "synthetic-refreshed-token";
    private static final String DIRECT_SCOPE = "chatgpt.tokens.use.direct";
    private static final String MODEL_LIST = """
            {"models":[{"slug":"another-model","visibility":"list"},{"slug":"gpt-6.2-sol","visibility":"list"}]}
            """;
    private static final String TEXT_DELTA = """
            {"type":"response.output_text.delta","delta":"partial"}
            """;
    private static final String COMPLETED = """
            {"type":"response.completed","response":{"status":"completed","output":[
              {"type":"reasoning"},
              {"type":"message","status":"completed","role":"assistant",
               "content":[{"type":"output_text","text":"A blue paper kite rose above the meadow."}]}
            ]}}
            """.replace("\n", "");

    private final AtomicInteger modelRequests = new AtomicInteger();
    private final AtomicInteger generationRequests = new AtomicInteger();
    private final AtomicInteger refreshRequests = new AtomicInteger();
    private final AtomicReference<String> modelAuthorization = new AtomicReference<>();
    private final AtomicReference<String> generationAuthorization = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<String> modelMethod = new AtomicReference<>();
    private final AtomicReference<String> generationMethod = new AtomicReference<>();
    private final AtomicReference<String> generationAccept = new AtomicReference<>();
    private final AtomicReference<String> generationContentType = new AtomicReference<>();
    private final CountDownLatch finishStream = new CountDownLatch(1);

    @TempDir
    private Path temporaryDirectory;
    private ExecutorService httpExecutor;
    private HttpServer httpServer;
    private URI apiBaseUri;
    private LocalAiConnectionCredentialRepository repository;
    private AiAccountConnectionService accountService;
    private OpenAiParagraphGenerationProvider provider;
    private volatile String modelList = MODEL_LIST;
    private volatile String responseBody = event(TEXT_DELTA) + event(COMPLETED);
    private volatile String responseType = "text/event-stream; charset=utf-8";
    private volatile int responseStatus = 200;
    private volatile boolean holdStream;
    private volatile Set<String> refreshedScopeSet = Set.of(DIRECT_SCOPE);

    @BeforeEach
    public void setUp() throws IOException {
        this.repository = new LocalAiConnectionCredentialRepository(this.temporaryDirectory.resolve("credentials"));
        this.httpExecutor = Executors.newVirtualThreadPerTaskExecutor();
        this.httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
        this.httpServer.setExecutor(this.httpExecutor);
        this.httpServer.createContext("/oauth/token", this::respondToRefresh);
        this.httpServer.createContext("/v1/models", this::respondToModels);
        this.httpServer.createContext("/v1/responses", this::respondToGeneration);
        this.httpServer.start();
        URI origin = URI.create("http://127.0.0.1:" + this.httpServer.getAddress().getPort());
        this.apiBaseUri = origin.resolve("/v1/");
        OpenAiAccountConnector connector =
                new OpenAiAccountConnector(origin.resolve("/oauth/token"), origin.resolve("/jwks"), origin.resolve("/discovery"));
        this.accountService = new AiAccountConnectionService(connector, settings(), this.repository);
        this.provider = new OpenAiParagraphGenerationProvider(this.accountService, this.apiBaseUri, Duration.ofSeconds(5));
    }

    @AfterEach
    public void tearDown() {
        this.finishStream.countDown();
        this.httpServer.stop(0);
        this.httpExecutor.shutdownNow();
    }

    /** 기존 플랜 인증으로 저장을 끄고 중간 조각과 최종 본문을 구분한다. */
    @Test
    public void streamsDocumentChatWithPlanCredentials() throws Exception {
        this.connectReady();
        StringBuilder deltas = new StringBuilder();
        String result = this.provider.streamDocumentChat(INPUT, "document instructions", deltas::append);
        assertEquals("partial", deltas.toString());
        assertEquals(PARAGRAPH, result);
        assertEquals("Bearer " + ACCESS_TOKEN, this.generationAuthorization.get());
        JsonNode request = JsonMapper.shared().readTree(this.requestBody.get());
        assertTrue(request.path("stream").asBoolean());
        assertTrue(request.path("store").isBoolean());
        assertFalse(request.path("store").asBoolean());
        assertEquals("document instructions", request.path("instructions").asString());
    }

    /** 루프백 HTTP에 실제 전송한 본문에서 현재 페이지와 레퍼런스 순서를 검증한다. */
    @Test
    public void sendsVisualChatAsOrderedImageParts() throws Exception {
        this.connectReady();
        List<String> images = List.of("data:image/jpeg;base64,YQ==", "data:image/jpeg;base64,Yg==");
        assertEquals(PARAGRAPH, this.provider.streamDocumentChat(INPUT, "visual", images, delta -> {}));
        JsonNode request = JsonMapper.shared().readTree(this.requestBody.get());
        JsonNode content = request.at("/input/0/content");
        assertEquals(3, content.size());
        assertEquals("input_text", content.at("/0/type").asString());
        assertEquals(INPUT, content.at("/0/text").asString());
        for (int index = 0; index < images.size(); index++) {
            assertEquals("input_image", content.get(index + 1).path("type").asString());
            assertEquals(images.get(index), content.get(index + 1).path("image_url").asString());
        }
        assertFalse(request.path("store").asBoolean());
    }

    /** 소스 추출 요청에 축소 이미지와 후보 응답 스키마를 전달한다. */
    @Test
    public void extractsDocumentFactsWithCurrentConnection() throws Exception {
        this.connectReady();
        String image = "data:image/jpeg;base64,dGVzdA==";
        String answer = "{\"candidates\":[]}";
        JsonMapper mapper = JsonMapper.shared();
        this.responseBody = event(COMPLETED.replace(mapper.writeValueAsString(PARAGRAPH),
                mapper.writeValueAsString(answer)));
        assertEquals(answer, this.provider.extractSources(List.of(image), Map.of("type", "object")));
        JsonNode request = mapper.readTree(this.requestBody.get());
        assertFalse(request.path("store").asBoolean());
        assertEquals(image, request.at("/input/0/content/1/image_url").asString());
        assertEquals("source_extraction", request.at("/text/format/name").asString());
        assertEquals("object", request.at("/text/format/schema/type").asString());
    }

    /** 실제 Responses 요청에서 텍스트, 축소본 및 구조화 출력 형식을 함께 검증한다. */
    @Test
    public void sendsReferenceSchemaAndRejectsIncompleteAnswers() throws Exception {
        this.connectReady();
        JsonMapper mapper = JsonMapper.shared();
        String answer = """
                {"layout":"한 열","style":"간결","sequence":"시간순","size":"12pt","color":"남색"}
                """;
        this.responseBody = event(COMPLETED.replace(mapper.writeValueAsString(PARAGRAPH),
                mapper.writeValueAsString(answer)));
        String image = "data:image/jpeg;base64,dGVzdA==";
        assertEquals("남색", this.provider.analyzeReference("[AUTO]\n자료", List.of(image)).get("color"));
        JsonNode request = mapper.readTree(this.requestBody.get());
        assertEquals(image, request.at("/input/0/content/1/image_url").asString());
        assertEquals("[AUTO]\n자료", request.at("/input/0/content/0/text").asString());
        assertEquals(5, request.at("/text/format/schema/required").size());
        this.responseBody = event(COMPLETED.replace(PARAGRAPH, "{}"));
        assertThrows(ApiException.class, () -> this.provider.analyzeReference("자료", List.of()));
    }

    @Test
    public void streamsDocumentChatUsingTheRefreshedToken() throws Exception {
        this.connect(Set.of(DIRECT_SCOPE), Instant.now().minusSeconds(10));

        String result = this.requestDocumentChat();

        assertEquals(PARAGRAPH, result);
        assertEquals(1, this.refreshRequests.get());
        assertEquals(1, this.modelRequests.get());
        assertEquals(1, this.generationRequests.get());
        assertEquals("GET", this.modelMethod.get());
        assertEquals("POST", this.generationMethod.get());
        assertTrue(("Bearer " + REFRESHED_TOKEN).equals(this.modelAuthorization.get()));
        assertTrue(this.modelAuthorization.get().equals(this.generationAuthorization.get()));
        assertEquals("text/event-stream", this.generationAccept.get());
        assertEquals("application/json", this.generationContentType.get());
        String body = this.requestBody.get();
        JsonNode request = JsonMapper.builder().build().readTree(body);
        assertEquals(5, request.size());
        assertEquals("gpt-6.2-sol", request.path("model").asString());
        assertEquals("user", request.path("input").get(0).path("role").asString());
        assertEquals(INPUT, request.path("input").get(0).path("content").asString());
        assertEquals(1, request.path("input").size());
        assertTrue(request.path("stream").asBoolean());
        assertTrue(request.path("store").isBoolean());
        assertFalse(request.path("store").asBoolean());
        assertEquals("document instructions", request.path("instructions").asString());
        assertFalse(body.contains(REFRESHED_TOKEN));
        assertFalse(body.contains("rotated-refresh-token"));
    }

    /** 계정 전환 전 확보한 연결과 전환 후 대화가 서로 다른 자격을 사용한다. */
    @Test
    public void distinguishesPinnedAccessFromNewChatAfterSwitchingAccount() throws Exception {
        AiInstallationConnectionVo accountA = this.connectReady();
        String nextToken = "synthetic-account-b-token";
        this.connect(Set.of(DIRECT_SCOPE), Instant.now().plusSeconds(3600), nextToken);
        assertTrue(this.accountService.withPlanAccess(accountA.getLocalUserId(), accountA.getConnectionId(),
                ACCESS_TOKEN::equals).booleanValue());
        assertEquals(PARAGRAPH, this.requestDocumentChat());
        assertEquals("Bearer " + nextToken, this.modelAuthorization.get());
        assertEquals("Bearer " + nextToken, this.generationAuthorization.get());
        assertEquals(0, this.refreshRequests.get());
    }

    /** A를 해제하면 현재 B의 자격으로 모델이나 생성 API를 호출하지 않는다. */
    @Test
    public void skipsProviderCallsForDisconnectedPinnedAccount() throws Exception {
        AiInstallationConnectionVo accountA = this.connectReady();
        this.connect(Set.of(DIRECT_SCOPE), Instant.now().plusSeconds(3600), "synthetic-account-b-token");
        this.accountService.disconnect(accountA.getLocalUserId(), accountA.getConnectionId());

        ApiException failure = assertThrows(ApiException.class, () -> this.accountService.withPlanAccess(
                accountA.getLocalUserId(), accountA.getConnectionId(), token -> { throw new AssertionError("Unauthorized plan access"); }));

        assertEquals(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED, failure.getCode());
        this.assertNoProviderCalls();
        assertEquals(0, this.refreshRequests.get());
    }

    /** 고정 연결의 소유권과 부여된 플랜 범위가 일치할 때만 제공자를 호출한다. */
    @Test
    public void checksPinnedOwnerAndGrantedPlanScopeBeforeRemoteCalls() throws Exception {
        AiInstallationConnectionVo account = this.connect(Set.of(), Instant.now().minusSeconds(60), ACCESS_TOKEN);

        ApiException wrongOwner = assertThrows(ApiException.class, () -> this.accountService.withPlanAccess(
                UUID.randomUUID(), account.getConnectionId(), token -> { throw new AssertionError("Unauthorized plan access"); }));
        ApiException missingScope = assertThrows(ApiException.class, () -> this.accountService.withPlanAccess(
                account.getLocalUserId(), account.getConnectionId(), token -> { throw new AssertionError("Unauthorized plan access"); }));

        assertEquals(ErrorCode.AI_CONNECTION_UNAVAILABLE, wrongOwner.getCode());
        assertEquals(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED, missingScope.getCode());
        this.assertNoProviderCalls();
        assertEquals(0, this.refreshRequests.get());
    }

    /** 플랜 응답에 미디어 유형이 없어도 정상 SSE의 완료 이벤트로 한 번만 생성한다. */
    @Test
    public void acceptsCompletedStreamWithoutContentType() throws Exception {
        this.connectReady();
        this.responseType = null;
        this.responseBody = "event: response.output_text.delta\n" + event(TEXT_DELTA) + event(COMPLETED);

        String result = this.requestDocumentChat();

        assertEquals(PARAGRAPH, result);
        assertEquals(1, this.generationRequests.get());
    }

    /** 헤더 누락만으로 JSON, 임의 본문이나 미완료 스트림을 성공으로 처리하지 않는다. */
    @ParameterizedTest
    @MethodSource("invalidStreamList")
    public void rejectsInvalidStreamWithoutContentType(String body) throws Exception {
        this.connectReady();
        this.responseType = null;
        this.responseBody = body;

        this.assertGenerationError(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
        assertEquals(1, this.generationRequests.get());
    }

    private static List<String> invalidStreamList() {
        return List.of("", COMPLETED, event("{}"), event(TEXT_DELTA),
                "<html>\n\n" + event(COMPLETED), "data: " + COMPLETED + "\n");
    }

    @ParameterizedTest
    @ExtendWith(OutputCaptureExtension.class)
    @CsvSource({
            "'', EMPTY",
            "Application/JSON; charset=utf-8, JSON",
            "text/html, HTML",
            "text/plain, PLAIN_TEXT",
            "application/octet-stream, OCTET_STREAM",
            "application/x-private-header; detail=private-parameter, OTHER"
    })
    public void rejectsUnexpectedContentTypeEvenWithValidStream(String contentType, String category,
            CapturedOutput output) throws Exception {
        this.connectReady();
        this.responseType = contentType;

        this.assertGenerationError(ErrorCode.AI_GENERATION_INVALID_RESPONSE);

        String logs = output.getAll();
        assertTrue(logs.contains("status=200 contentTypeCategory=" + category));
        assertFalse(logs.contains("private-header"));
        assertFalse(logs.contains("private-parameter"));
        assertFalse(logs.contains(ACCESS_TOKEN));
        assertFalse(logs.contains(INPUT));
        assertFalse(logs.contains(COMPLETED));
    }

    @Test
    public void acceptsCrLfFramingAndMultilineSseData() throws Exception {
        this.connectReady();
        this.responseBody = ": keepalive\r\n\r\nevent: response.completed\r\n"
                + event(COMPLETED.replace("\"response\":", "\ndata: \"response\":")).replace("\n", "\r\n");
        assertEquals(PARAGRAPH, this.requestDocumentChat());
    }

    @Test
    public void skipsRemoteCallsWithoutAConnection() {
        this.assertGenerationError(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED);
        this.assertNoProviderCalls();
    }

    @Test
    public void skipsRefreshAndRemoteCallsWithoutDirectPermission() throws Exception {
        this.connect(Set.of("resource.invoke"), Instant.now().minusSeconds(10));
        this.assertGenerationError(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED);
        this.assertNoProviderCalls();
        assertEquals(0, this.refreshRequests.get());
    }

    @Test
    public void skipsRemoteCallsWhenRefreshRemovesDirectPermission() throws Exception {
        this.refreshedScopeSet = Set.of();
        this.connect(Set.of(DIRECT_SCOPE), Instant.now().minusSeconds(10));
        this.assertGenerationError(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED);
        this.assertNoProviderCalls();
        assertEquals(1, this.refreshRequests.get());
    }

    @Test
    public void skipsInferenceWhenTheAccountCatalogHidesTheModel() throws Exception {
        this.connectReady();
        this.modelList = """
                {"models":[{"slug":"gpt-6.2-sol","visibility":"hide"},{"slug":"another-model","visibility":"list"}]}
                """;
        this.assertGenerationError(ErrorCode.AI_GENERATION_MODEL_UNAVAILABLE);
        assertEquals(1, this.modelRequests.get());
        assertEquals(0, this.generationRequests.get());
    }

    @Test
    public void rejectsAnInvalidModelCatalog() throws Exception {
        this.connectReady();
        this.modelList = "{}";
        this.assertGenerationError(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
        assertEquals(0, this.generationRequests.get());
    }

    /** HTTP 200으로 열린 스트림의 중첩 오류를 사용량 한도로 분류한다. */
    @Test
    public void mapsNestedUsageLimit() throws Exception {
        this.connectReady();
        this.responseBody = event("""
                {"type":"error","sequence_number":1,"error":{"type":"invalid_request_error",\
                 "code":"subscription_sharing_usage_limit_exceeded","message":"private detail","param":null}}
                """);
        this.assertGenerationError(ErrorCode.AI_GENERATION_USAGE_LIMIT);
    }

    /** 최상위 코드만 전달하는 기존 스트림도 같은 오류로 분류한다. */
    @Test
    public void mapsTopLevelUsageLimit() throws Exception {
        this.connectReady();
        this.responseBody = event("""
                {"type":"error","code":"subscription_sharing_usage_limit_exceeded"}
                """);
        this.assertGenerationError(ErrorCode.AI_GENERATION_USAGE_LIMIT);
    }

    @Test
    public void mapsUsageLimitAfterTextHasStarted() throws Exception {
        this.connectReady();
        this.responseBody = event(TEXT_DELTA) + event("""
                {"type":"response.failed","response":{"error":{"code":"subscription_sharing_usage_limit_exceeded"}}}
                """);
        this.assertGenerationError(ErrorCode.AI_GENERATION_USAGE_LIMIT);
        assertEquals(1, this.generationRequests.get());
    }

    @Test
    public void mapsUsageUnavailableAfterTextHasStarted() throws Exception {
        this.connectReady();
        this.responseBody = event(TEXT_DELTA) + event("""
                {"type":"response.failed","response":{"error":{"code":"subscription_sharing_usage_unavailable"}}}
                """);
        this.assertGenerationError(ErrorCode.AI_GENERATION_UNAVAILABLE);
    }

    @Test
    public void mapsAdmissionFailureWithoutIncludingItsBodyOrCredential() throws Exception {
        this.connectReady();
        this.responseStatus = 403;
        this.responseType = "application/json";
        this.responseBody = "{\"detail\":\"" + ACCESS_TOKEN + "\"}";
        this.assertGenerationError(ErrorCode.AI_GENERATION_PLAN_ACCESS_REQUIRED);
        assertEquals(1, this.generationRequests.get());
    }

    /** 이미지 미지원 응답을 외부 본문 없이 전달하며 텍스트 전용 요청으로 재시도하지 않는다. */
    @ParameterizedTest
    @ExtendWith(OutputCaptureExtension.class)
    @ValueSource(strings = {"subscription_sharing_unsupported_capability", "invalid_request_error"})
    public void rejectsUnsupportedImageWithoutRetryOrDisclosure(String code, CapturedOutput output) throws Exception {
        this.connectReady();
        String image = "data:image/jpeg;base64,c3ludGhldGlj";
        this.responseStatus = 400;
        this.responseType = "application/json";
        this.responseBody = """
                {"error":{"code":"%s","message":"private-provider-detail input_image %s %s"}}
                """.formatted(code, image, ACCESS_TOKEN);
        StringBuilder deltas = new StringBuilder();
        ApiException failure = assertThrows(ApiException.class, () ->
                this.provider.streamDocumentChat(INPUT, "visual", List.of(image), deltas::append));
        assertEquals(ErrorCode.AI_GENERATION_UNAVAILABLE, failure.getCode());
        assertEquals(failure.getCode().name(), failure.getMessage());
        assertNull(failure.getCause());
        assertTrue(failure.getFieldErrors().isEmpty());
        assertTrue(failure.getHeaders().isEmpty());
        assertTrue(deltas.isEmpty());
        assertEquals(1, this.modelRequests.get());
        assertEquals(1, this.generationRequests.get());
        assertEquals(0, this.refreshRequests.get());
        assertEquals(image, JsonMapper.shared().readTree(this.requestBody.get()).at("/input/0/content/1/image_url").asString());
        for (String secret : List.of(image, INPUT, ACCESS_TOKEN, "private-provider-detail")) {
            assertFalse(output.getAll().contains(secret));
        }
    }

    /** 명시적인 한도 코드가 없는 HTTP 429는 일시적인 제공자 오류로 처리한다. */
    @Test
    public void treatsGenericRateLimitAsUnavailable() throws Exception {
        this.connectReady();
        this.responseStatus = 429;
        this.responseType = "application/json";
        this.responseBody = """
                {"error":{"code":"rate_limit_exceeded"}}
                """;
        this.assertGenerationError(ErrorCode.AI_GENERATION_UNAVAILABLE);
    }

    @Test
    public void mapsUsageLimitBeforeTheStreamOpens() throws Exception {
        this.connectReady();
        this.responseStatus = 429;
        this.responseType = "application/json";
        this.responseBody = """
                {"error":{"code":"subscription_sharing_usage_limit_exceeded"}}
                """;
        this.assertGenerationError(ErrorCode.AI_GENERATION_USAGE_LIMIT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "invalid-json-synthetic-access-token", "{\"type\":\"response.incomplete\"}",
            "{\"type\":\"response.completed\"}"})
    public void rejectsMalformedIncompleteOrInterruptedStreams(String lastEvent) throws Exception {
        this.connectReady();
        this.responseBody = event(TEXT_DELTA) + (lastEvent.isEmpty() ? "" : event(lastEvent));
        this.assertGenerationError(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
    }

    @Test
    public void preservesMultipleLinesInCompletedChat() throws Exception {
        this.connectReady();
        this.responseBody = event(COMPLETED.replace(PARAGRAPH, "First paragraph.\\n\\nSecond paragraph."));
        assertEquals("First paragraph.\n\nSecond paragraph.", this.requestDocumentChat());
    }

    @Test
    public void rejectsTrailingDataAfterCompletedResponseJson() throws Exception {
        this.connectReady();
        this.responseBody = event(COMPLETED + " " + ACCESS_TOKEN);
        this.assertGenerationError(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
    }

    @Test
    public void appliesTheDeadlineWhenHeadersAndPartialTextHaveArrived() throws Exception {
        this.connectReady();
        this.holdStream = true;
        this.responseBody = event(TEXT_DELTA);
        this.provider = new OpenAiParagraphGenerationProvider(this.accountService, this.apiBaseUri, Duration.ofSeconds(1));
        this.assertGenerationError(ErrorCode.AI_GENERATION_TIMEOUT);
        assertEquals(1, this.generationRequests.get());
    }

    /**
     * CATCHUP_RUN_LIVE_SIWC=true일 때 CATCHUP_E2E_USER_ID로 지정한 연결 계정에서 합성 문단을 검증한다.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "CATCHUP_RUN_LIVE_SIWC", matches = "true")
    public void generatesUsingAuthorizedLocalAccount() {
        LiveAiAccount.run((installation, provider) -> {
            String result = provider.streamDocumentChat(INPUT, "document instructions", delta -> {});
            assertFalse(result.isBlank());
        });
    }

    private AiInstallationConnectionVo connectReady() throws InterruptedException {
        return this.connect(Set.of(DIRECT_SCOPE), Instant.now().plusSeconds(3600), ACCESS_TOKEN);
    }

    private void connect(Set<String> scopeSet, Instant expiresAt) throws InterruptedException {
        this.connect(scopeSet, expiresAt, ACCESS_TOKEN);
    }

    private AiInstallationConnectionVo connect(Set<String> scopeSet, Instant expiresAt, String accessToken)
            throws InterruptedException {
        try (LockedInstallation lock = this.repository.tryLockInstallation().orElseThrow()) {
            AiInstallationConnectionVo installation = lock.getOrCreate();
            UUID connectionId = UUID.randomUUID();
            UUID localUserId = installation.getLocalUserId();
            AiAccountIdentityVo identity = AiAccountIdentityVo.of(connectionId, localUserId,
                    OpenAiAccountConnector.ISSUER, "synthetic-account", "synthetic-client");
            this.repository.withLock(connectionId, connection -> {
                connection.save(AiConnectionCredentialsVo.of(identity, accessToken, "synthetic-refresh-token",
                        "synthetic-id-token", expiresAt, scopeSet));
                return null;
            });
            AiInstallationConnectionVo current = AiInstallationConnectionVo.of(localUserId, connectionId);
            lock.save(current);
            return current;
        }
    }

    /** @return 현재 연결에서 받은 문서 대화의 완료 본문 */
    private String requestDocumentChat() {
        return this.provider.streamDocumentChat(INPUT, "document instructions", delta -> {});
    }

    private void assertGenerationError(ErrorCode expected) {
        ApiException failure = assertThrows(ApiException.class, this::requestDocumentChat);
        assertEquals(expected, failure.getCode());
        assertEquals(expected.name(), failure.getMessage());
        assertNull(failure.getCause());
        assertTrue(failure.getHeaders().isEmpty());
        assertTrue(failure.getFieldErrors().isEmpty());
    }

    private void assertNoProviderCalls() {
        assertEquals(0, this.modelRequests.get());
        assertEquals(0, this.generationRequests.get());
    }

    private void respondToRefresh(HttpExchange exchange) throws IOException {
        try (exchange) {
            this.refreshRequests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] payload = """
                    {"access_token":"%s","refresh_token":"rotated-refresh-token",
                     "scope":"%s","token_type":"Bearer","expires_in":3600}
                    """.formatted(REFRESHED_TOKEN, String.join(" ", this.refreshedScopeSet)).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
        }
    }

    private void respondToModels(HttpExchange exchange) throws IOException {
        try (exchange) {
            this.modelRequests.incrementAndGet();
            this.modelMethod.set(exchange.getRequestMethod());
            this.modelAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] payload = this.modelList.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
        }
    }

    private void respondToGeneration(HttpExchange exchange) throws IOException {
        try (exchange) {
            this.generationRequests.incrementAndGet();
            this.generationMethod.set(exchange.getRequestMethod());
            this.generationAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            this.generationAccept.set(exchange.getRequestHeaders().getFirst("Accept"));
            this.generationContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            this.requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (this.responseType != null) {
                exchange.getResponseHeaders().set("Content-Type", this.responseType);
            }
            exchange.sendResponseHeaders(this.responseStatus, 0);
            exchange.getResponseBody().write(this.responseBody.getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            if (this.holdStream) {
                this.finishStream.await(10, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String event(String json) {
        return "data: " + json.strip() + "\n\n";
    }

    private static OpenAiConnectionSettings settings() {
        return new OpenAiConnectionSettings("com/moon/catchup/ai", Duration.ofMinutes(5));
    }
}

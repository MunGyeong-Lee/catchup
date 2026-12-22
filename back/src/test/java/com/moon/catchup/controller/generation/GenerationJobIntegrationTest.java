package com.moon.catchup.controller.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo;
import com.moon.catchup.domain.ai.AiGeneratedParagraphVo;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobStatus;
import com.moon.catchup.domain.generation.RegenerationMode;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 HTTP와 PostgreSQL에서 로컬 설치 권한, 작업 접수 및 비동기 실행을 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class GenerationJobIntegrationTest {
    private static final String ALL = "{\"scope\":\"ALL\"}";
    private static final Set<String> PLAN = Set.of("chatgpt.tokens.use.direct");
    private final UUID requesterId = UUID.randomUUID();
    private final UUID connectionId = UUID.randomUUID();
    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final CountDownLatch providerGate = new CountDownLatch(1);
    private Long documentId;
    private String origin;

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private GenerationJobRepository generationJobRepository;
    @MockitoBean private AiConnectionCredentialRepository aiConnectionCredentialRepository;
    @MockitoBean private AiParagraphGenerationProvider aiParagraphGenerationProvider;

    private Long sourceId;

    /** 테스트 설치와 외부 호출 대역을 준비한다. */
    @BeforeEach
    public void prepare() {
        this.origin = "http://127.0.0.1:" + this.port;
        when(this.aiConnectionCredentialRepository.loadInstallation())
                .thenReturn(Optional.of(AiInstallationConnectionVo.of(this.requesterId, this.connectionId)));
        this.connect(this.requesterId, PLAN);
        when(this.aiParagraphGenerationProvider.generate(eq(this.requesterId), eq(this.connectionId),
                any(UUID.class), anyString())).thenAnswer(invocation -> {
                    if (!this.providerGate.await(15, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Provider timeout");
                    }
                    return AiGeneratedParagraphVo.of(invocation.getArgument(2), "[" + this.sourceId + ":experience.contribution]초안");
                });
        when(this.aiParagraphGenerationProvider.generateCoverLetterAnswer(eq(this.requesterId),
                eq(this.connectionId), anyString())).thenAnswer(invocation -> {
                    if (!this.providerGate.await(15, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Provider timeout");
                    }
                    JsonNode request = this.jsonMapper.readTree(invocation.getArgument(2, String.class));
                    return request.path("targetParagraphIds").size() == 1 ? """
                            {"paragraphs":[{"paragraphId":2,"content":"[%1$d:experience.contribution]초안"}]}
                            """.formatted(this.sourceId) : """
                            {"paragraphs":[{"paragraphId":9,"content":"[%1$d:experience.outcome]처리 시간 단축"},{"paragraphId":2,"content":"[%1$d:experience.contribution]초안"}]}
                            """.formatted(this.sourceId);
                });
        this.sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources (source_type, name, details)
                VALUES ('EXPERIENCE', '경험', '{"title":"경험","contribution":"초안","outcome":"처리 시간 단축"}') RETURNING source_id
                """, Long.class);
        this.documentId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, title, status, content)
                VALUES ('COVER_LETTER', '가이드', 'DRAFT', '{
                    "templateStructure":{"pages":[{"headingId":1,"paragraphIds":[9,2]}]},
                    "pages":[{"pageNumber":1,"question":"질문","materials":{"sourceIds":[%d]},"paragraphs":[
                        {"paragraphId":9,"guidelines":""},{"paragraphId":2,"guidelines":""}]}]}')
                RETURNING guid_id
                """.formatted(this.sourceId), Long.class);
    }

    /** 테스트가 만든 작업과 가이드만 정리한다. */
    @AfterEach
    public void cleanup() {
        this.providerGate.countDown();
        this.jdbcTemplate.update("DELETE FROM generation_jobs WHERE guid_id = ?", this.documentId);
        this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", this.documentId);
        this.jdbcTemplate.update("DELETE FROM sources WHERE source_id = ?", this.sourceId);
    }

    /** 전체와 역순 선택을 동시에 요청해 같은 대상 집합이 한 번만 접수되는지 검증한다. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    public void acceptsOnlyOneActiveJob(CapturedOutput output) {
        CompletableFuture<HttpResponse<String>> all = this.post(ALL);
        CompletableFuture<HttpResponse<String>> selected = this.post("""
                {"scope":"SELECTED","targets":[{"page_number":1,"paragraph_id":2},{"page_number":1,"paragraph_id":9}]}
                """);
        List<HttpResponse<String>> responseList = List.of(all.join(), selected.join());
        assertThat(responseList).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(202, 409);
        for (HttpResponse<String> response : responseList) {
            if (response.statusCode() == 409) {
                assertThat(response.body()).contains("GENERATION_JOB_DUPLICATE");
            } else {
                this.verifyJob(response, 2);
            }
        }
        this.verifyJob(this.post(ALL).join(), 2);
        assertThat(output.getAll()).doesNotContain(this.requesterId.toString(), this.connectionId.toString());
    }

    /** 1개 문단만 접수하며 요청 헤더로 설치 사용자를 바꿀 수 없다. */
    @Test
    public void acceptsSelectedParagraph() {
        this.verifyJob(this.post("""
                {"scope":"SELECTED","targets":[{"page_number":1,"paragraph_id":2}]}
                """).join(), 1);
    }

    /** 실제 재생성 요청의 범위와 입력 지침을 저장하고 본문 변경을 이력에 남긴다. */
    @Test
    public void acceptsRegenerationAndStoresInstructions() {
        this.jdbcTemplate.update("""
                UPDATE guids SET content = jsonb_set(content, '{bodies}',
                    '[{"pageNumber":1,"targetId":2,"text":"이전 문구"}]'::jsonb) WHERE guid_id = ?
                """, this.documentId);
        HttpResponse<String> response = this.post("""
                {"scope":"SELECTED","regeneration_mode":"BODY","instructions":"  수치를 강조  ",
                 "targets":[{"page_number":1,"paragraph_id":2}]}
                """).join();
        this.verifyJob(response, 1);
        UUID jobId = this.readJobId(this.jsonMapper.readTree(response.body()));
        GenerationJobEntity job = this.generationJobRepository.findById(jobId).orElseThrow();
        assertThat(job.getInput().getRegenerationMode()).isEqualTo(RegenerationMode.BODY);
        assertThat(job.getInput().getInstructions()).isEqualTo("수치를 강조");
        assertThat(this.jdbcTemplate.queryForObject("""
                SELECT count(*) FROM guid_versions WHERE guid_id = ? AND reason = 'REGENERATION'
                """, Integer.class, this.documentId)).isEqualTo(1);
    }

    /** 그리드의 선택한 텍스트 블록에만 생성 본문이 반영된다. */
    @Test
    public void acceptsSelectedBlock() {
        this.jdbcTemplate.update("""
                UPDATE guids SET guid_type = 'RESUME', content = '{
                    "templateStructure":{"pages":[{"orientation":"PORTRAIT","blocks":[
                        {"id":8,"type":"TEXT","title":"첫 블록",
                         "placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}},
                        {"id":2,"type":"TEXT","title":"둘째",
                         "placement":{"row":2,"column":1,"columnSpan":12,"rowSpan":1}}]}]},
                    "pages":[{"pageNumber":1,"blocks":[{"blockId":8,"materials":{"sourceIds":[%d]}},{"blockId":2}]}],
                    "bodies":[{"pageNumber":1,"targetId":2,"text":"유지"}]}' WHERE guid_id = ?
                """.formatted(this.sourceId), this.documentId);
        this.verifyJob(this.post("""
                {"scope":"SELECTED","targets":[{"page_number":1,"block_id":8}]}
                """).join(), 1);
        assertThat(this.jdbcTemplate.queryForObject("SELECT content->'bodies' FROM guids WHERE guid_id = ?",
                String.class, this.documentId)).contains("초안", "유지");
    }

    /** 실제 OpenAPI 응답에 접수 경로와 응답 코드 및 선택 위치 키가 포함된다. */
    @Test
    public void documentsAcceptance() {
        HttpRequest request = HttpRequest.newBuilder(URI.create(this.origin + "/v3/api-docs")).GET().build();
        JsonNode api = this.jsonMapper.readTree(this.httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .join().body());
        JsonNode operation = api.get("paths").get("/api/documents/{documentId}/generation-jobs").get("post");
        assertThat(operation.get("responses").propertyNames()).contains("202", "400", "403", "404", "409", "503");
        assertThat(operation.toString()).contains("job_id", "X-Catchup-Request", "ALL", "SELECTED");
        JsonNode accepted = operation.path("responses").path("202").path("content").path("application/json");
        assertThat(accepted.path("schema").path("$ref").asString()).isEqualTo("#/components/schemas/ResponseVo");
        JsonNode example = accepted.path("examples").path("ACCEPTED").path("value");
        this.readJobId(example);
        JsonNode schemas = api.get("components").get("schemas");
        assertThat(schemas.get("GenerationJobRequest").get("discriminator").get("propertyName").asString())
                .isEqualTo("scope");
        assertThat(api.get("components").get("schemas").get("GenerationTargetRequest").get("properties").propertyNames())
                .containsExactlyInAnyOrder("page_number", "block_id", "paragraph_id", "area_ids");
    }

    /** 명시적 불리언과 자유 배치 입력이 없으면 배치 변경을 허용하지 않는다. */
    @Test
    public void rejectsInvalidLayoutPermission() {
        for (String flags : List.of("\"allow_layout_adjustment\":true", "\"allow_layout_adjustment\":0",
                "\"allow_layout_adjustment\":\"false\"", "\"allow_page_addition\":true",
                "\"allow_page_addition\":null")) {
            assertThat(this.post("{\"scope\":\"ALL\"," + flags + "}").join().statusCode()).isEqualTo(400);
        }
        this.assertNoJobs();
    }

    /** 잘못된 위치와 요청자 위조를 저장 전에 거부한다. */
    @Test
    public void rejectsInvalidTargets() {
        for (String body : List.of("", "{}", "{\"scope\":null}", "{\"scope\":\"OTHER\"}",
                "{\"scope\":\"ALL\",\"targets\":null}", "{\"scope\":\"ALL\",\"targets\":[]}",
                "{\"scope\":\"SELECTED\"}", "{\"targets\":[]}",
                "{\"scope\":\"ALL\",\"regeneration_mode\":\"BODY\"}",
                "{\"scope\":\"ALL\",\"regeneration_mode\":\"OTHER\"}",
                "{\"scope\":\"ALL\",\"instructions\":\"추가 지시\"}",
                "{\"scope\":\"ALL\",\"regeneration_mode\":\"ALL\",\"instructions\":\"" + "가".repeat(2001) + "\"}",
                "{\"scope\":\"ALL\",\"scope\":\"SELECTED\"}")) {
            assertThat(this.post(body).join().statusCode()).as(body).isEqualTo(400);
        }
        for (String targets : List.of("[{\"page_number\":1,\"paragraph_id\":2.5}]",
                "[{\"page_number\":1,\"paragraph_id\":2,\"area_ids\":[\"body\"]}]",
                "[{\"page_number\":1,\"block_id\":2,\"area_ids\":[]}]",
                "[{\"page_number\":1,\"block_id\":2,\"area_ids\":[\" \"]}]",
                "null", "[]", "[null]", "[{}]", "[{\"page_number\":1}]",
                "[{\"page_number\":1,\"paragraph_id\":3}]", "[{\"page_number\":1,\"block_id\":9}]",
                "[{\"page_number\":1,\"block_id\":2},{\"page_number\":1,\"paragraph_id\":9}]",
                "[{\"page_number\":1,\"block_id\":2,\"paragraph_id\":9}]",
                "[{\"page_number\":1,\"paragraph_id\":2},{\"page_number\":1,\"paragraph_id\":2}]")) {
            assertThat(this.post("{\"scope\":\"SELECTED\",\"targets\":" + targets + "}").join().statusCode()).as(targets).isEqualTo(400);
        }
        assertThat(this.post("{\"scope\":\"ALL\",\"requester_id\":\"" + this.requesterId + "\"}").join().statusCode()).isEqualTo(400);
        assertThat(this.post(ALL, this.origin, "?requester_id=x", "1").join().statusCode()).isEqualTo(400);
        this.assertNoJobs();
    }

    /** 삭제된 가이드는 작업을 남기지 않는다. */
    @Test
    public void rejectsMissingGuide() {
        this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", this.documentId);
        HttpResponse<String> response = this.post(ALL).join();
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("GUID_NOT_FOUND");
        this.assertNoJobs();
    }

    /** 출처, 소유자, 플랜, 연결 부재와 저장소 장애를 구별한다. */
    @Test
    public void rejectsUnauthorizedRequests() {
        assertThat(this.post(ALL, "https://example.org", "", "1").join().statusCode()).isEqualTo(403);
        assertThat(this.post(ALL, this.origin, "", "0").join().statusCode()).isEqualTo(403);
        this.connect(UUID.randomUUID(), PLAN);
        this.assertForbidden();
        this.connect(this.requesterId, Set.of());
        this.assertForbidden();
        when(this.aiConnectionCredentialRepository.loadInstallation()).thenReturn(Optional.empty());
        this.assertForbidden();
        when(this.aiConnectionCredentialRepository.loadInstallation()).thenThrow(new IllegalStateException());
        assertThat(this.post(ALL).join().statusCode()).isEqualTo(503);
        this.assertNoJobs();
    }

    /** 잘못된 JSON과 경로 변수도 필터가 출처와 쿼리를 먼저 확인한다. */
    @Test
    public void checksOriginBeforeBinding() {
        this.assertGuardError(this.post("{", "https://example.org", "", "1").join(), 403, "AI_CONNECTION_FORBIDDEN");
        this.assertGuardError(this.post("{", this.origin, "", "0").join(), 403, "AI_CONNECTION_FORBIDDEN");
        this.assertGuardError(this.post("{", this.origin, "?q=1", "1").join(), 400, "INVALID_REQUEST");
        this.assertGuardError(this.post("{").join(), 400, "INVALID_REQUEST");
        for (String path : List.of("/api/documents/abc/generation-jobs", "/api/documents/1/generation-jobs;v=1",
                "/api/documents/1/%67eneration-jobs", "/api/ai/connection", "/api/ai/connection/reauthentication")) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(this.origin + path))
                    .header("Origin", this.origin).header("X-Catchup-Request", "1")
                    .header("Sec-Fetch-Site", "cross-site").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{")).build();
            this.assertGuardError(this.httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString()).join(),
                    403, "AI_CONNECTION_FORBIDDEN");
        }
        this.assertNoJobs();
    }

    /** 관리 요청의 본문을 거부하고 다른 경로와 지원하지 않는 메서드는 MVC가 처리한다. */
    @Test
    public void limitsGuardToManagedRoutes() {
        for (String path : List.of("/api/ai/connection", "/api/ai/connection/reauthentication")) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(this.origin + path))
                    .header("Origin", this.origin).header("X-Catchup-Request", "1")
                    .POST(HttpRequest.BodyPublishers.ofString("{}")).build();
            this.assertGuardError(this.httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString()).join(),
                    400, "INVALID_REQUEST");
        }
        this.assertUnfiltered("GET", "/api/sources?page_number=1", 200);
        this.assertUnfiltered("GET", "/api/templates?page_number=1", 200);
        this.assertUnfiltered("GET", "/api/documents/1/generation-jobs", 405);
        this.assertUnfiltered("PUT", "/api/ai/connection", 405);
        this.assertUnfiltered("GET", "/api/ai/connection/reauthentication", 405);
        this.assertUnfiltered("POST", "/api/documents/1/generation-jobs/extra", 404);
        this.assertUnfiltered("GET", "/auth/callback?state=test", 404);
    }

    private void assertUnfiltered(String method, String path, int expectedStatus) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(this.origin + path))
                .header("Sec-Fetch-Site", "cross-site").method(method, HttpRequest.BodyPublishers.noBody()).build();
        HttpResponse<String> response = this.httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString()).join();
        assertThat(response.statusCode()).as(path).isEqualTo(expectedStatus);
        assertThat(response.headers().allValues("Cache-Control")).doesNotContain("no-store");
    }

    private void assertGuardError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        JsonNode body = this.jsonMapper.readTree(response.body());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("error", "error_message", "response");
        assertThat(body.get("error").asString()).isEqualTo(code);
        assertThat(body.get("error_message").asString()).isNotBlank();
        assertThat(body.get("response").isNull()).isTrue();
    }

    private void assertForbidden() {
        HttpResponse<String> response = this.post(ALL).join();
        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("AI_GENERATION_PLAN_ACCESS_REQUIRED");
    }

    private void assertNoJobs() {
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM generation_jobs WHERE guid_id = ?",
                Integer.class, this.documentId)).isZero();
    }

    private void connect(UUID ownerId, Set<String> scopes) {
        AiAccountIdentityVo identity = AiAccountIdentityVo.of(this.connectionId, ownerId, "issuer", "subject", "client");
        when(this.aiConnectionCredentialRepository.loadConnection(this.connectionId)).thenReturn(Optional.of(
                AiConnectionCredentialsVo.of(identity, "access", "refresh", "id", Instant.now().plusSeconds(600), scopes)));
    }

    private CompletableFuture<HttpResponse<String>> post(String body) {
        return this.post(body, this.origin, "", "1");
    }

    private CompletableFuture<HttpResponse<String>> post(String body, String requestOrigin, String query, String header) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(this.origin + "/api/documents/" + this.documentId
                + "/generation-jobs" + query)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json").header("Origin", requestOrigin)
                .header("X-Catchup-Request", header).header("X-Requester-Id", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return this.httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    }

    private void verifyJob(HttpResponse<String> response, int count) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        JsonNode root = this.jsonMapper.readTree(response.body());
        UUID jobId = this.readJobId(root);
        GenerationJobEntity job = this.generationJobRepository.findById(jobId).orElseThrow();
        assertThat(job.getRequesterId()).isEqualTo(this.requesterId);
        assertThat(job.getConnectionId()).isEqualTo(this.connectionId);
        assertThat(job.getInput().getTargetList()).hasSize(count);
        this.providerGate.countDown();
        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getStatus())
                        .isEqualTo(GenerationJobStatus.SUCCEEDED));
    }

    /** 실제 응답과 OpenAPI 예제에서 공통 성공 응답과 작업 UUID를 검증한다. */
    private UUID readJobId(JsonNode root) {
        assertThat(root.propertyNames()).containsExactlyInAnyOrder("error", "error_message", "response");
        assertThat(root.get("error").isNull()).isTrue();
        assertThat(root.get("error_message").isNull()).isTrue();
        JsonNode result = root.get("response");
        assertThat(result.propertyNames()).containsExactly("job_id");
        return UUID.fromString(result.get("job_id").asString());
    }

    /** 답변 재사용을 막고 동의한 필드만 저장하며 최초 작업은 유지한다. */
    @Test
    public void clarifiesOnlyMissingFieldsInNewJob() {
        HttpResponse<String> first = this.post(ALL).join();
        this.verifyJob(first, 2);
        UUID jobId = this.readJobId(this.jsonMapper.readTree(first.body()));
        String request = """
                {"scope":"SELECTED","targets":[{"page_number":1,"paragraph_id":2}],"regeneration_mode":"BODY",
                 "clarification":{"job_id":"%s","sourceId":%d,"answers":[
                   {"field":"startMonth","value":"2024-03","save":true},{"field":"endMonth","value":"2024-06"}]}}
                """.formatted(jobId, this.sourceId);
        for (String invalid : List.of(request.replace("2024-06", "2023-06"), request.replace("2024-03", "2024-13"),
                request.replace("endMonth", "startMonth"), request.replace("endMonth", "contribution"),
                request.replace("endMonth", "role"), request.replace("true", "1"))) {
            assertThat(this.post(invalid).join().statusCode()).as(invalid).isEqualTo(400);
        }
        HttpResponse<String> second = this.post(request).join();
        this.verifyJob(second, 1);
        UUID nextId = this.readJobId(this.jsonMapper.readTree(second.body()));
        assertThat(this.generationJobRepository.findById(nextId).orElseThrow().getInput().getTargetList()
                .getFirst().getMaterialList().getFirst().getDetails()).containsEntry("endMonth", "2024-06");
        assertThat(this.generationJobRepository.findById(jobId).orElseThrow().getInput().getTargetList()
                .getFirst().getMaterialList().getFirst().getDetails()).doesNotContainKeys("startMonth", "endMonth");
        assertThat(this.jdbcTemplate.queryForObject("SELECT details::text FROM sources WHERE source_id = ?",
                String.class, this.sourceId)).contains("2024-03").doesNotContain("2024-06");
        assertThat(this.post(request).join().statusCode()).isEqualTo(409);
    }
}

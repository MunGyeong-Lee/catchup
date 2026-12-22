package com.moon.catchup.controller.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.InputStream;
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

import com.moon.catchup.controller.generation.dto.GenerationJobStatusResponse;
import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.domain.generation.GenerationContextVo;
import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobApplicationStatus;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobFailureReason;
import com.moon.catchup.domain.generation.GenerationJobStatusVo;
import com.moon.catchup.domain.generation.GenerationTargetInputVo;
import com.moon.catchup.domain.generation.GenerationTargetVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 실제 HTTP 조회에서 DB 작업 예시와 비동기 워커 결과를 각각 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class GenerationJobStatusIntegrationTest {
    private final UUID requesterId = UUID.randomUUID();
    private final UUID connectionId = UUID.randomUUID();
    private final HttpClient httpClient = HttpClient.newHttpClient();
    private String origin;
    private JsonNode examples;
    private long guidId;

    @LocalServerPort private int port;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private GenerationJobRepository generationJobRepository;
    @MockitoBean private AiConnectionCredentialRepository aiConnectionCredentialRepository;
    @MockitoBean private AiParagraphGenerationProvider aiParagraphGenerationProvider;

    @BeforeEach
    public void prepare() throws Exception {
        this.origin = "http://127.0.0.1:" + this.port;
        this.guidId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids(guid_type, title, status, content)
                VALUES ('RESUME', '비공개 제목', 'DRAFT', '{}') RETURNING guid_id
                """, Long.class);
        try (InputStream stream = getClass().getResourceAsStream("/contracts/generation-job-status-examples.json")) {
            this.examples = this.jsonMapper.readTree(stream);
        }
        when(this.aiConnectionCredentialRepository.loadInstallation())
                .thenReturn(Optional.of(AiInstallationConnectionVo.of(this.requesterId, null)));
    }

    @AfterEach
    public void cleanup() {
        this.jdbcTemplate.update("DELETE FROM generation_jobs WHERE requester_id = ?", this.requesterId);
        this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", this.guidId);
    }

    /** 워커가 선점할 수 있는 대기 상태는 DB 저장 전에 DTO 변환을 검증한다. */
    @Test
    public void serializesQueuedJobWithoutTerminalFields() {
        GenerationJobEntity job = this.createJob("queued");
        GenerationJobStatusResponse response = GenerationJobStatusResponse.from(GenerationJobStatusVo.from(job));
        JsonNode expected = this.examples.at("/queued/body/response");
        ((ObjectNode) expected).remove("job_id");
        ((ObjectNode) expected).set("document_id", this.jsonMapper.readTree(Long.toString(this.guidId)));
        assertThat(this.jsonMapper.readTree(this.jsonMapper.writeValueAsString(response))).isEqualTo(expected);
    }

    /** DB에 직접 저장한 상태를 조회해 공개 필드와 순서, 생략 규칙을 계약 예시와 대조한다. */
    @ParameterizedTest
    @ValueSource(strings = {"running", "connection_failure", "usage_limit_failure", "generation_failure",
            "applied", "edit_conflict"})
    public void matchesStoredExamples(String example) {
        GenerationJobEntity job = this.createJob(example);
        job.markRunning();
        switch (example) {
            case "connection_failure" -> job.markFailed(GenerationJobFailureReason.CONNECTION_UNAVAILABLE);
            case "usage_limit_failure" -> job.markFailed(GenerationJobFailureReason.USAGE_LIMIT_REACHED);
            case "generation_failure" -> job.markFailed(GenerationJobFailureReason.GENERATION_FAILED);
            case "applied" -> job.markSucceeded(GenerationJobApplicationStatus.APPLIED,
                    List.of("반복 작업을 자동화했습니다.", "처리 시간을 단축했습니다."));
            case "edit_conflict" -> job.markSucceeded(GenerationJobApplicationStatus.EDIT_CONFLICT,
                    List.of("반복 작업을 자동화했습니다."));
        }
        UUID jobId = this.generationJobRepository.saveAndFlush(job).getJobId();
        JsonNode expected = this.examples.get(example).get("body");
        ((ObjectNode) expected.get("response")).put("job_id", jobId.toString());
        ((ObjectNode) expected.get("response")).set("document_id", this.jsonMapper.readTree(Long.toString(this.guidId)));
        assertThat(this.send(this.request(jobId.toString()), 200)).isEqualTo(expected);
        this.send(this.request(jobId.toString()).HEAD(), 200);
    }

    @Test
    public void hidesOwnershipAndStorageFailures() {
        GenerationJobEntity job = this.createJob("running");
        job.markRunning();
        String jobId = this.generationJobRepository.saveAndFlush(job).getJobId().toString();
        JsonNode missing = this.send(this.request(UUID.randomUUID().toString()), 404);
        assertThat(missing).isEqualTo(this.examples.at("/missing/body"));
        when(this.aiConnectionCredentialRepository.loadInstallation())
                .thenReturn(Optional.of(AiInstallationConnectionVo.of(UUID.randomUUID(), this.connectionId)))
                .thenReturn(Optional.empty()).thenThrow(new IllegalStateException("storage unavailable"));
        assertThat(this.send(this.request(jobId).header("X-Requester-Id", this.requesterId.toString()), 404))
                .isEqualTo(missing);
        assertThat(this.send(this.request(jobId), 404)).isEqualTo(missing);
        assertThat(this.send(this.request(jobId), 500)).isEqualTo(this.examples.at("/internal_error/body"));
    }

    @Test
    public void protectsGetAndHeadBeforeBinding() {
        String jobId = UUID.randomUUID().toString();
        JsonNode invalid = this.examples.at("/invalid_id/body");
        assertThat(this.send(this.request("invalid"), 400)).isEqualTo(invalid);
        assertThat(this.send(this.request(jobId + "?requester=other"), 400)).isEqualTo(invalid);
        assertThat(this.send(this.request(jobId).method("GET", HttpRequest.BodyPublishers.ofString("{}")), 400))
                .isEqualTo(invalid);
        assertThat(this.send(this.request("invalid").header("Origin", "https://example.org"), 403)
                .get("error").asString()).isEqualTo("AI_CONNECTION_FORBIDDEN");
        this.send(this.request(jobId).header("Origin", this.origin).header("Sec-Fetch-Site", "same-origin"), 404);
        this.send(this.request(jobId).HEAD().header("Sec-Fetch-Site", "cross-site"), 403);
        this.send(this.request(jobId).HEAD(), 404);
        this.send(this.request(jobId + "?unexpected").HEAD(), 400);
    }

    /** 실제 접수와 비동기 실행을 거친 작업을 조회한다. 외부 제공자와 설치 저장소만 대체한다. */
    @Test
    public void readsWorkerResultAfterAcceptance() {
        when(this.aiConnectionCredentialRepository.loadInstallation())
                .thenReturn(Optional.of(AiInstallationConnectionVo.of(this.requesterId, this.connectionId)));
        AiAccountIdentityVo identity = AiAccountIdentityVo.of(this.connectionId, this.requesterId, "issuer", "sub", "client");
        when(this.aiConnectionCredentialRepository.loadConnection(this.connectionId)).thenReturn(Optional.of(
                AiConnectionCredentialsVo.of(identity, "access", "refresh", "id", Instant.now().plusSeconds(600),
                        Set.of("chatgpt.tokens.use.direct"))));
        when(this.aiParagraphGenerationProvider.generateCoverLetterAnswer(eq(this.requesterId),
                eq(this.connectionId), anyString()))
                .thenReturn("""
                {"paragraphs":[{"paragraphId":9,"content":"초안"}]}
                """);
        Long documentId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, title, status, content)
                VALUES ('COVER_LETTER', '가이드', 'DRAFT', '{
                    "templateStructure":{"pages":[{"headingId":1,"paragraphIds":[9]}]},
                    "pages":[{"pageNumber":1,"question":"질문","paragraphs":[{"paragraphId":9,"guidelines":""}]}]}')
                RETURNING guid_id
                """, Long.class);
        try {
            HttpRequest.Builder post = HttpRequest.newBuilder(URI.create(this.origin + "/api/documents/" + documentId
                    + "/generation-jobs")).header("Origin", this.origin).header("X-Catchup-Request", "1")
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{\"scope\":\"ALL\"}"));
            String jobId = this.send(post, 202).at("/response/job_id").asString();
            Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
                JsonNode status = this.send(this.request(jobId), 200).get("response");
                assertThat(status.get("status").asString()).isEqualTo("SUCCEEDED");
                assertThat(status.at("/result/application_status").asString()).isEqualTo("OMITTED");
                assertThat(status.at("/result/drafts/0/content").asString()).isEmpty();
                assertThat(status.at("/result/drafts/0/omitted").asBoolean()).isTrue();
                assertThat(status.at("/result/drafts/0/source_ids").size()).isZero();
                assertThat(status.at("/result/drafts/0/target/paragraph_id").asInt()).isEqualTo(9);
            });
        } finally {
            this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", documentId);
        }
    }

    /** 같은 연결에서 한도 초과 후 일반 실패가 발생해도 성공할 때까지 안내를 유지한다. */
    @Test
    public void clearsUsageLimitOnlyAfterSuccessfulGeneration() {
        when(this.aiConnectionCredentialRepository.loadInstallation())
                .thenReturn(Optional.of(AiInstallationConnectionVo.of(this.requesterId, this.connectionId)));
        AiAccountIdentityVo identity = AiAccountIdentityVo.of(this.connectionId, this.requesterId, "issuer", "sub", "client");
        when(this.aiConnectionCredentialRepository.loadConnection(this.connectionId)).thenReturn(Optional.of(
                AiConnectionCredentialsVo.of(identity, "access", "refresh", "id", Instant.now().plusSeconds(600),
                        Set.of("chatgpt.tokens.use.direct"))));
        this.assertConnectionLimit(false);
        for (GenerationJobFailureReason reason : List.of(GenerationJobFailureReason.USAGE_LIMIT_REACHED,
                GenerationJobFailureReason.GENERATION_FAILED)) {
            GenerationJobEntity failedJob = this.createJob("generation_failure");
            failedJob.markRunning();
            failedJob.markFailed(reason);
            this.generationJobRepository.saveAndFlush(failedJob);
            this.assertConnectionLimit(true);
            assertThat(this.generationJobRepository.findLatestUsageLimitReached(this.requesterId, UUID.randomUUID()))
                    .isEmpty();
            assertThat(this.generationJobRepository.findLatestUsageLimitReached(UUID.randomUUID(), this.connectionId))
                    .isEmpty();
        }
        GenerationJobEntity successfulJob = this.createJob("applied");
        successfulJob.markRunning();
        successfulJob.markSucceeded(GenerationJobApplicationStatus.APPLIED, List.of("첫 번째 초안", "두 번째 초안"));
        this.generationJobRepository.saveAndFlush(successfulJob);
        this.assertConnectionLimit(false);
    }

    /** 현재 연결의 인증 상태와 생성 한도 안내를 실제 HTTP 응답에서 대조한다. */
    private void assertConnectionLimit(boolean limited) {
        JsonNode status = this.send(HttpRequest.newBuilder(URI.create(this.origin + "/api/ai/connection")), 200)
                .path("response");
        assertThat(status.path("connectionStatus").asString()).isEqualTo("READY");
        assertThat(status.path("generationAvailable").asBoolean()).isEqualTo(!limited);
        assertThat(status.path("usageLimitReached").asBoolean(false)).isEqualTo(limited);
    }

    @Test
    public void documentsPublicStatusFields() {
        HttpRequest request = HttpRequest.newBuilder(URI.create(this.origin + "/v3/api-docs")).build();
        JsonNode api = this.jsonMapper.readTree(this.httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .join().body());
        JsonNode operation = api.get("paths").get("/api/generation-jobs/{jobId}").get("get");
        assertThat(operation.get("responses").propertyNames()).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "500");
        assertThat(operation.at("/responses/200").toString()).contains("GenerationJobStatusResponse", "ResponseVo");
        assertThat(operation.at("/parameters/0/name").asString()).isEqualTo("jobId");
        assertThat(operation.at("/parameters/0/schema/format").asString()).isEqualTo("uuid");
        assertThat(operation.get("description").asString()).contains("no-store");
        assertThat(api.at("/components/schemas/GenerationJobStatusResponse/properties").propertyNames())
                .containsExactlyInAnyOrder("job_id", "document_id", "requested_document_updated_at", "targets",
                        "status", "result", "failure", "quality");
        JsonNode schemas = api.at("/components/schemas");
        assertThat(schemas.at("/GenerationQuality/properties").propertyNames())
                .containsExactlyInAnyOrder("target", "detected", "remaining", "attempts");
        assertThat(schemas.at("/GenerationStatusTarget/properties").propertyNames())
                .containsExactlyInAnyOrder("page_number", "block_id", "paragraph_id");
        assertThat(schemas.at("/GenerationStatusResult/properties").propertyNames())
                .containsExactlyInAnyOrder("application_status", "drafts");
        assertThat(schemas.at("/GenerationStatusDraft/properties").propertyNames())
                .containsExactlyInAnyOrder("target", "content", "source_ids", "omitted", "source_facts", "questions");
        assertThat(schemas.at("/GenerationStatusFailure/properties").propertyNames())
                .containsExactlyInAnyOrder("code", "message");
    }

    private GenerationJobEntity createJob(String example) {
        boolean paragraph = example.equals("running") || example.equals("edit_conflict");
        GuidVo guid = mock(GuidVo.class);
        when(guid.getGuidId()).thenReturn(this.guidId);
        when(guid.getGuidType()).thenReturn(paragraph ? GuidType.COVER_LETTER : GuidType.RESUME);
        when(guid.getTitle()).thenReturn("비공개 제목");
        when(guid.getUpdatedAt()).thenReturn(Instant.parse("2026-12-12T10:15:30.123456Z"));
        List<GenerationTargetVo> targetList = switch (example) {
            case "queued", "applied" -> List.of(GenerationTargetVo.ofBlock(1, 7), GenerationTargetVo.ofBlock(2, 9));
            case "running", "edit_conflict" -> List.of(GenerationTargetVo.ofParagraph(2, 1));
            default -> List.of(GenerationTargetVo.ofBlock(1, 7));
        };
        List<GenerationTargetInputVo> inputList = targetList.stream()
                .map(target -> GenerationTargetInputVo.of(GenerationContextVo.of(target, "제목", 1, "원문"),
                        List.of(), "비공개 소재", null, "", null, "문항 지침", "문단 지침")).toList();
        return new GenerationJobEntity(this.requesterId, this.connectionId, GenerationInputVo.of(guid, inputList, List.of()));
    }

    private HttpRequest.Builder request(String jobId) {
        return HttpRequest.newBuilder(URI.create(this.origin + "/api/generation-jobs/" + jobId)).GET();
    }

    private JsonNode send(HttpRequest.Builder builder, int expectedStatus) {
        HttpRequest request = builder.timeout(Duration.ofSeconds(10)).build();
        HttpResponse<String> response = this.httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString()).join();
        assertThat(response.statusCode()).as(response.body()).isEqualTo(expectedStatus);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        if (request.method().equals("HEAD")) {
            assertThat(response.body()).isEmpty();
            return this.jsonMapper.nullNode();
        }
        return this.jsonMapper.readTree(response.body());
    }
}

package com.moon.catchup.controller.guid;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 실제 HTTP와 PostgreSQL을 사용해 가이드 수정 계약을 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class GuidUpdateIntegrationTest {
    private static final String GUID_PATH = "/api/documents";
    private static final String JSON = "application/json";
    private static final String GRID_STRUCTURE = """
            {"pages":[{"orientation":"PORTRAIT","blocks":[
              {"id":1,"type":"TEXT","title":null,"placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}}
            ]}]}
            """;
    private static final String COVER_STRUCTURE = """
            {"pages":[{"headingId":1,"paragraphIds":[1,2]}]}
            """;
    private static final String GRID_UPDATE = """
            {"guid_type":"RESUME","title":"수정한 제목","pages":[
              {"page_number":1,"blocks":[{"block_id":1,"example":"수정한 예시"}]}]}
            """;

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private DataSource dataSource;
    @Autowired private JsonMapper jsonMapper;

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Long> guidIdList = new ArrayList<>();
    private final List<Long> templateIdList = new ArrayList<>();

    /** HTTP에서 생성한 검증 데이터를 식별자로 삭제한다. */
    @AfterEach
    public void deleteTestData() {
        for (Long guidId : this.guidIdList) {
            this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", guidId);
        }
        for (Long templateId : this.templateIdList) {
            this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId);
        }
    }

    /** 두 OpenAPI 예시로 등록하고 원본 변경 또는 삭제 후 수정과 재조회를 수행한다. */
    @ParameterizedTest
    @ValueSource(strings = {"GRID", "COVER_LETTER"})
    public void updatesGuideUsingOpenApiExample(String exampleName) throws Exception {
        JsonNode openApi = this.read(this.request("/v3/api-docs").GET().build(), 200);
        JsonNode operation = openApi.path("paths").path(GUID_PATH + "/{documentId}").path("put");
        JsonNode parameter = operation.path("parameters").get(0);
        assertThat(parameter.path("name").asString()).isEqualTo("documentId");
        assertThat(parameter.path("schema").path("format").asString()).isEqualTo("int64");
        JsonNode body = operation.path("requestBody");
        assertThat(body.path("required").asBoolean()).isTrue();
        assertThat(body.path("content").path(JSON).path("schema").path("$ref").asString())
                .endsWith("/GuidUpdateRequest");
        JsonNode examples = body.path("content").path(JSON).path("examples");
        assertThat(examples.propertyNames()).containsExactlyInAnyOrder("GRID", "COVER_LETTER");
        JsonNode responses = operation.path("responses");
        assertThat(responses.propertyNames()).containsExactlyInAnyOrder("200", "400", "404", "500");
        JsonNode updateNotFoundResponse = responses.path("404");
        assertThat(updateNotFoundResponse.path("description").asString())
                .contains("GUID_NOT_FOUND", "SOURCE_NOT_FOUND")
                .doesNotContain("TEMPLATE_NOT_FOUND");
        assertThat(updateNotFoundResponse.path("content").path(JSON).path("examples").propertyNames())
                .containsExactlyInAnyOrder("GUID_NOT_FOUND", "SOURCE_NOT_FOUND");

        JsonNode createOperation = openApi.path("paths").path(GUID_PATH).path("post");
        assertThat(createOperation.path("responses").path("404").path("description").asString())
                .contains("TEMPLATE_NOT_FOUND", "SOURCE_NOT_FOUND");
        JsonNode createExample = createOperation.path("requestBody").path("content").path(JSON)
                .path("examples").path(exampleName).path("value");
        assertThat(createExample.path("template_id").isIntegralNumber()).isTrue();
        JsonNode createRequestSchema = openApi.path("components").path("schemas").path("GuidCreateRequest");
        assertThat(createRequestSchema.path("required").valueStream().map(JsonNode::asString))
                .contains("template_id");

        ObjectNode payload = (ObjectNode) examples.path(exampleName).path("value");
        assertThat(payload.propertyNames()).containsExactlyInAnyOrder("guid_type", "title", "pages");
        boolean cover = "COVER_LETTER".equals(exampleName);
        String guidType = payload.path("guid_type").asString();
        long templateId = this.insertTemplate(guidType, cover ? COVER_STRUCTURE : GRID_STRUCTURE);
        ObjectNode createPayload = payload.deepCopy().put("title", "등록한 가이드").put("template_id", templateId);
        if (cover) {
            ((ObjectNode) createPayload.path("pages").get(0)).put("question", "등록한 문항");
        } else {
            ((ObjectNode) createPayload.path("pages").get(0).path("blocks").get(0)).put("example", "등록한 예시");
        }
        long guidId = this.create(createPayload);
        JsonNode before = this.detail(guidId);
        if (cover) {
            this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId);
        } else {
            this.jdbcTemplate.update("UPDATE templates SET structure = CAST(? AS jsonb) WHERE template_id = ?",
                    GRID_STRUCTURE.replace("\"id\":1", "\"id\":2"), templateId);
        }

        JsonNode result = this.read(this.put(Long.toString(guidId), this.jsonMapper.writeValueAsString(payload)), 200);
        assertThat(result).isEqualTo(this.jsonMapper.readTree("""
                {"error":null,"error_message":null,"response":null}
                """));
        JsonNode after = this.detail(guidId);
        assertThat(after.path("title").asString()).isEqualTo(payload.path("title").asString());
        assertThat(after.path("title")).isNotEqualTo(before.path("title"));
        assertThat(after.path("pages")).isNotEqualTo(before.path("pages"));
        assertThat(before.has("template_id")).isFalse();
        assertThat(after.has("template_id")).isFalse();
        for (String field : List.of("guid_id", "guid_type", "template_structure", "created_at", "status")) {
            assertThat(after.path(field)).isEqualTo(before.path(field));
        }
        JsonNode updatedPage = after.path("pages").get(0);
        JsonNode requestedPage = payload.path("pages").get(0);
        if (cover) {
            assertThat(updatedPage.path("question")).isEqualTo(requestedPage.path("question"));
            assertThat(updatedPage.path("paragraphs")).isEqualTo(requestedPage.path("paragraphs"));
        } else {
            assertThat(updatedPage.path("blocks").get(0).path("example"))
                    .isEqualTo(requestedPage.path("blocks").get(0).path("example"));
        }
        this.read(this.put(Long.toString(guidId), this.jsonMapper.writeValueAsString(payload)), 200);
        assertThat(this.detail(guidId)).isEqualTo(after);
    }

    /** 경로를 64비트 정수로 변환할 수 없는 요청을 거절한다. */
    @ParameterizedTest
    @ValueSource(strings = {"invalid", "9223372036854775808"})
    public void rejectsInvalidDocumentIds(String documentId) throws Exception {
        this.assertError(this.put(documentId, GRID_UPDATE), 400, "INVALID_REQUEST");
    }

    /** 없거나 해석할 수 없는 본문과 허용되지 않은 필드를 거절한다. */
    @ParameterizedTest
    @ValueSource(strings = {"", "{", "{}", "{\"guid_type\":\"UNKNOWN\"}",
            "{\"guid_type\":\"RESUME\",\"template_id\":1,\"title\":\"제목\",\"pages\":[]}",
            "{\"guid_type\":\"RESUME\",\"edit_version\":0,\"title\":\"제목\",\"pages\":[]}",
            "{\"guid_type\":\"RESUME\",\"structure_version\":1,\"title\":\"제목\",\"pages\":[]}"})
    public void rejectsInvalidBodies(String payload) throws Exception {
        this.assertError(this.put(Long.toString(Long.MAX_VALUE), payload), 400, "INVALID_REQUEST");
    }

    /** 필수값, 유형과 작성 위치 오류를 반환하고 이전 값을 보존한다. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"guid_type\":\"RESUME\",\"pages\":[]} | title",
            "{\"guid_type\":\"RESUME\",\"title\":\"  \",\"pages\":[]} | title",
            "{\"guid_type\":\"RESUME\",\"title\":\"수정\"} | pageList",
            "{\"guid_type\":\"RESUME\",\"title\":\"수정\",\"pages\":[{\"page_number\":1,\"blocks\":[{}]}]} | pageList[0].blockList[0].blockId",
            "{\"guid_type\":\"PORTFOLIO\",\"title\":\"수정\",\"pages\":[]} | guidType",
            "{\"guid_type\":\"RESUME\",\"title\":\"수정\",\"pages\":[{\"page_number\":1,\"blocks\":[{\"block_id\":2}]}]} | blockList"
    })
    public void preservesGuideOnValidationFailure(String payload, String field) throws Exception {
        long templateId = this.insertTemplate("RESUME", GRID_STRUCTURE);
        long guidId = this.createGridGuide(templateId);
        JsonNode before = this.detail(guidId);
        this.jdbcTemplate.update("UPDATE templates SET structure = CAST(? AS jsonb) WHERE template_id = ?",
                GRID_STRUCTURE.replace("\"id\":1", "\"id\":2"), templateId);

        JsonNode error = this.assertError(this.put(Long.toString(guidId), payload), 400, "VALIDATION_FAILED");
        assertThat(error.path("field_errors").propertyNames()).containsExactly(field);
        assertThat(this.detail(guidId)).isEqualTo(before);
    }

    /** 없는 가이드와 소재는 수정에서, 없는 원본 템플릿은 등록에서 각각 오류를 반환한다. */
    @Test
    public void returnsNotFoundErrors() throws Exception {
        this.assertError(this.put(Long.toString(Long.MAX_VALUE), GRID_UPDATE), 404, "GUID_NOT_FOUND");

        long templateId = this.insertTemplate("RESUME", GRID_STRUCTURE);
        long guidId = this.createGridGuide(templateId);
        JsonNode before = this.detail(guidId);
        String missingSource = GRID_UPDATE.replace("\"example\":", """
                "materials":{"source_ids":[9223372036854775807]},"example":
                """);
        this.assertError(this.put(Long.toString(guidId), missingSource), 404, "SOURCE_NOT_FOUND");
        assertThat(this.detail(guidId)).isEqualTo(before);

        this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId);
        ObjectNode createPayload = (ObjectNode) this.jsonMapper.readTree(GRID_UPDATE);
        createPayload.put("template_id", templateId);
        this.assertError(this.post(createPayload), 404, "TEMPLATE_NOT_FOUND");
        assertThat(this.detail(guidId)).isEqualTo(before);
    }

    /** 삭제가 먼저 커밋돼 실제 가이드 수정이 실패하면 대상 없음으로 응답한다. */
    @Test
    public void returnsGuideNotFoundWhenConcurrentDeleteWins() throws Exception {
        long guidId = this.createGridGuide(this.insertTemplate("RESUME", GRID_STRUCTURE));
        try (Connection deletingConnection = this.dataSource.getConnection()) {
            deletingConnection.setAutoCommit(false);
            int deletingPid;
            try (Statement statement = deletingConnection.createStatement();
                    ResultSet result = statement.executeQuery("SELECT pg_backend_pid()")) {
                assertThat(result.next()).isTrue();
                deletingPid = result.getInt(1);
            }
            try (PreparedStatement delete = deletingConnection.prepareStatement("DELETE FROM guids WHERE guid_id = ?")) {
                delete.setLong(1, guidId);
                assertThat(delete.executeUpdate()).isEqualTo(1);
            }
            CompletableFuture<HttpResponse<String>> pending = this.httpClient.sendAsync(
                    this.put(Long.toString(guidId), GRID_UPDATE), HttpResponse.BodyHandlers.ofString());
            try {
                this.awaitBlockedUpdate(deletingPid, pending);
                deletingConnection.commit();
                JsonNode error = this.readResponse(pending.get(10, TimeUnit.SECONDS), 404);
                assertThat(error.path("error").asString()).isEqualTo("GUID_NOT_FOUND");
                assertThat(error.path("response").isNull()).isTrue();
            } finally {
                deletingConnection.rollback();
            }
        }
        this.assertError(this.request(GUID_PATH + "/" + guidId).GET().build(), 404, "GUID_NOT_FOUND");
    }

    /** 가이드가 남아 있는 일반 DB 저장 실패는 공통 서버 오류를 반환한다. */
    @Test
    public void preservesGuideOnUnexpectedPersistenceFailure() throws Exception {
        long guidId = this.createGridGuide(this.insertTemplate("RESUME", GRID_STRUCTURE));
        JsonNode before = this.detail(guidId);

        // PostgreSQL text 컬럼이 거부하는 NUL 문자를 JSON 문자열로 전달한다.
        String invalidTitle = GRID_UPDATE.replace("수정한 제목", "수정한\\u0000제목");
        this.assertError(this.put(Long.toString(guidId), invalidTitle), 500, "INTERNAL_ERROR");
        assertThat(this.detail(guidId)).isEqualTo(before);
    }

    /** PUT의 행 갱신이 삭제 트랜잭션을 기다릴 때까지 PostgreSQL 잠금을 확인한다. */
    private void awaitBlockedUpdate(int deletingPid, CompletableFuture<HttpResponse<String>> pending)
            throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!pending.isDone() && System.nanoTime() < deadline) {
            Boolean blocked = this.jdbcTemplate.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM pg_stat_activity
                        WHERE ? = ANY(pg_blocking_pids(pid)) AND query ILIKE 'update guids %'
                    )
                    """, Boolean.class, deletingPid);
            if (Boolean.TRUE.equals(blocked)) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("The guide UPDATE did not wait for the uncommitted DELETE");
    }

    /** 실제 등록 API로 기본 그리드 가이드를 등록한다. */
    private long createGridGuide(long templateId) throws Exception {
        ObjectNode payload = (ObjectNode) this.jsonMapper.readTree(GRID_UPDATE);
        payload.put("title", "등록한 가이드").put("template_id", templateId);
        return this.create(payload);
    }

    /** 등록 응답에서 가이드 식별자를 읽어 정리 목록에 기록한다. */
    private long create(ObjectNode payload) throws Exception {
        long guidId = this.read(this.post(payload), 201).path("response").path("guid_id").asLong();
        assertThat(guidId).isPositive();
        this.guidIdList.add(guidId);
        return guidId;
    }

    /** 등록 요청에 JSON 본문을 연결한다. */
    private HttpRequest post(ObjectNode payload) {
        return this.request(GUID_PATH).header("Content-Type", JSON)
                .POST(HttpRequest.BodyPublishers.ofString(this.jsonMapper.writeValueAsString(payload))).build();
    }

    /** 등록에 사용할 원본 템플릿을 저장한다. */
    private long insertTemplate(String guidType, String structure) {
        Long templateId = this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (document_type, title, structure)
                VALUES (?, '수정 API 검증 템플릿', CAST(? AS jsonb)) RETURNING template_id
                """, Long.class, guidType, structure);
        this.templateIdList.add(templateId);
        return templateId;
    }

    /** 가이드 상세 API의 응답 데이터를 읽는다. */
    private JsonNode detail(long guidId) throws IOException, InterruptedException {
        return this.read(this.request(GUID_PATH + "/" + guidId).GET().build(), 200).path("response");
    }

    /** HTTP 오류 상태와 공통 오류 응답을 확인한다. */
    private JsonNode assertError(HttpRequest request, int status, String code) throws IOException, InterruptedException {
        JsonNode error = this.read(request, status);
        assertThat(error.path("error").asString()).isEqualTo(code);
        assertThat(error.path("response").isNull()).isTrue();
        return error;
    }

    /** 수정 요청에 JSON 본문을 연결한다. */
    private HttpRequest put(String documentId, String payload) {
        return this.request(GUID_PATH + "/" + documentId).header("Content-Type", JSON)
                .PUT(HttpRequest.BodyPublishers.ofString(payload)).build();
    }

    /** 실제 HTTP 요청의 응답을 읽는다. */
    private JsonNode read(HttpRequest request, int status) throws IOException, InterruptedException {
        return this.readResponse(this.httpClient.send(request, HttpResponse.BodyHandlers.ofString()), status);
    }

    /** 응답 상태 및 콘텐츠 형식을 확인하고 JSON을 파싱한다. */
    private JsonNode readResponse(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).withFailMessage("Unexpected HTTP response: %s", response.body())
                .isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith(JSON);
        return this.jsonMapper.readTree(response.body());
    }

    /** 통합 테스트 서버에 요청할 빌더를 만든다. */
    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + this.port + path))
                .timeout(Duration.ofSeconds(15));
    }
}

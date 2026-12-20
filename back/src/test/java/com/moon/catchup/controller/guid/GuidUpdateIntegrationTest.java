package com.moon.catchup.controller.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import com.moon.catchup.controller.guid.dto.GuidBodyUpdateRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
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
import tools.jackson.databind.exc.MismatchedInputException;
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

    /**
     * 원본 템플릿이 삭제된 후 가이드의 작성 설정을 교체해도 기존 디자인 복사본을 유지한다.
     * @throws Exception 가이드 등록·수정·조회 실패 시
     */
    @Test
    public void retainsTemplateDesignSnapshotAcrossGuideEdits() throws Exception {
        String design = """
                {"margins":{"left":12},"blocks":{"1":{"x":10,"y":12,"width":50,"height":30,"zIndex":2,
                 "content":[{"id":"title","type":"TEXT","text":"원본 서식"}],"groupId":"group-1"}}}
                """;
        String structure = GRID_STRUCTURE.replace("\"blocks\":[", "\"design\":" + design + ",\"blocks\":[");
        long templateId = this.insertTemplate("RESUME", structure);
        long guidId = this.createGridGuide(templateId);
        String path = "/template_structure/pages/0/design";
        assertThat(this.detail(guidId).at(path)).isEqualTo(this.jsonMapper.readTree(design));
        this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId);
        this.read(this.put(Long.toString(guidId), GRID_UPDATE), 200);
        assertThat(this.detail(guidId).at(path)).isEqualTo(this.jsonMapper.readTree(design));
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
        assertThat(responses.propertyNames()).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "500");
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

    /** OpenAPI의 두 요청 예시로 실제 본문을 저장하고 상세 응답과 기존 수정 API를 검증한다. */
    @ParameterizedTest
    @ValueSource(strings = {"GRID", "COVER_LETTER"})
    public void savesBodyUsingOpenApiExample(String exampleName) throws Exception {
        JsonNode openApi = this.read(this.request("/v3/api-docs").GET().build(), 200);
        JsonNode operation = openApi.at("/paths/~1api~1documents~1{documentId}~1bodies/put");
        assertThat(operation.path("responses").propertyNames()).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "409");
        assertThat(operation.at("/requestBody/required").asBoolean()).isTrue();
        JsonNode schema = openApi.at("/components/schemas/GuidBodyUpdateRequest");
        assertThat(schema.path("required").valueStream().map(JsonNode::asString))
                .containsExactlyInAnyOrder("page_number", "content");
        assertThat(schema.path("properties").propertyNames())
                .containsExactlyInAnyOrder("page_number", "block_id", "paragraph_id", "content");
        assertThat(schema.at("/properties/content/type").asString()).isEqualTo("string");
        ObjectNode body = (ObjectNode) operation.at("/requestBody/content/application~1json/examples/" + exampleName
                + "/value");
        boolean cover = exampleName.equals("COVER_LETTER");
        String targetKey = cover ? "paragraph_id" : "block_id";
        JsonNode createExample = openApi.at("/paths/~1api~1documents/post/requestBody/content/application~1json/examples/"
                + exampleName + "/value");
        ObjectNode createPayload = (ObjectNode) createExample.deepCopy();
        String guidType = createPayload.path("guid_type").asString();
        createPayload.put("template_id", this.insertTemplate(guidType, cover ? COVER_STRUCTURE
                : GRID_STRUCTURE.replace("\"id\":1", "\"id\":2")));
        if (!cover) {
            ((ObjectNode) createPayload.at("/pages/0/blocks/0")).put("block_id", 2);
        }
        long guidId = this.create(createPayload);
        JsonNode before = this.detail(guidId);
        assertThat(before.path("bodies").size()).isZero();

        JsonNode success = this.read(this.putBody(guidId, body.toString()), 200);
        assertThat(success).isEqualTo(this.jsonMapper.readTree("""
                {"error":null,"error_message":null,"response":null}
                """));
        JsonNode firstSave = this.detail(guidId);
        assertThat(firstSave.at("/bodies/0")).isEqualTo(body);
        for (String field : List.of("title", "template_structure", "pages")) {
            assertThat(firstSave.path(field)).isEqualTo(before.path(field));
        }

        if (cover) {
            ObjectNode otherBody = body.deepCopy().put(targetKey, 1).put("content", "다른 문단");
            this.read(this.putBody(guidId, otherBody.toString()), 200);
            assertThat(this.detail(guidId).at("/bodies/1")).isEqualTo(otherBody);
            this.assertError(this.putBody(guidId, """
                    {"page_number":1,"block_id":1,"content":""}
                    """), 400, "VALIDATION_FAILED");
        }
        JsonNode beforeOverwrite = this.detail(guidId);
        ObjectNode lastBody = body.deepCopy().put("content", "  ");
        this.read(this.putBody(guidId, lastBody.toString()), 200);
        JsonNode afterOverwrite = this.detail(guidId);
        assertThat(afterOverwrite.at("/bodies/0")).isEqualTo(lastBody);
        assertThat(afterOverwrite.at("/bodies/1")).isEqualTo(beforeOverwrite.at("/bodies/1"));

        createPayload.remove("template_id");
        createPayload.put("title", "기존 API에서 수정한 제목");
        this.read(this.put(Long.toString(guidId), createPayload.toString()), 200);
        JsonNode afterSettings = this.detail(guidId);
        assertThat(afterSettings.path("title").asString()).isEqualTo("기존 API에서 수정한 제목");
        assertThat(afterSettings.path("bodies")).isEqualTo(afterOverwrite.path("bodies"));
    }

    /** 두 레이아웃에서 여러 페이지의 본문을 저장하고 PUT과 공통 저장 상태를 확인한다. */
    @ParameterizedTest
    @ValueSource(strings = {"GRID", "COVER_LETTER"})
    public void savesBodiesAcrossPagesUsingOpenApiExample(String exampleName) throws Exception {
        boolean cover = exampleName.equals("COVER_LETTER");
        String targetKey = cover ? "paragraph_id" : "block_id";
        String structure = cover
                ? """
                  {"pages":[{"headingId":1,"paragraphIds":[1,2,3]},{"headingId":2,"paragraphIds":[1]}]}
                  """
                : """
                  {"pages":[{"orientation":"PORTRAIT","blocks":[
                    {"id":1,"type":"TEXT","title":"첫째","placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}},
                    {"id":2,"type":"TEXT","title":"둘째","placement":{"row":2,"column":2,"columnSpan":8,"rowSpan":1}},
                    {"id":3,"type":"TEXT","title":"셋째","placement":{"row":3,"column":1,"columnSpan":12,"rowSpan":1}}
                  ]},{"orientation":"LANDSCAPE","blocks":[
                    {"id":1,"type":"TEXT","title":"다음 페이지","placement":{"row":1,"column":3,"columnSpan":6,"rowSpan":1}},
                    {"id":2,"type":"IMAGE_PLACEHOLDER","title":null,
                     "placement":{"row":2,"column":3,"columnSpan":6,"rowSpan":1}}
                  ]}]}
                  """;
        JsonNode openApi = this.read(this.request("/v3/api-docs").GET().build(), 200);
        JsonNode operation = openApi.at("/paths/~1api~1documents~1{documentId}~1bodies/patch");
        assertThat(operation.path("responses").propertyNames()).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "409");
        assertThat(operation.at("/requestBody/required").asBoolean()).isTrue();
        JsonNode schemas = openApi.at("/components/schemas");
        JsonNode schema = schemas.path("GuidBodiesUpdateRequest");
        assertThat(schema.path("oneOf").size()).isEqualTo(2);
        assertThat(schema.at("/discriminator/propertyName").asString()).isEqualTo("guid_type");
        assertThat(schema.at("/properties/expected_updated_at/format").asString()).isEqualTo("date-time");
        assertThat(schema.path("required").valueStream().map(JsonNode::asString))
                .contains("guid_type", "expected_updated_at");
        JsonNode itemSchema = schemas.path(cover ? "CoverLetterGuidBodyItemRequest" : "GridGuidBodyItemRequest");
        assertThat(itemSchema.path("required").valueStream().map(JsonNode::asString))
                .containsExactlyInAnyOrder("page_number", targetKey, "content");
        assertThat(itemSchema.at("/properties/content/type").asString()).isEqualTo("string");
        assertThat(schemas.at("/GuidBodiesUpdateResponse/properties/updated_at/format").asString())
                .isEqualTo("date-time");
        JsonNode layoutSchema = schemas.path(cover ? "CoverLetterGuidBodiesUpdateRequest" : "GridGuidBodiesUpdateRequest");
        JsonNode bodiesSchema = layoutSchema.at("/allOf/1/properties/bodies");
        assertThat(bodiesSchema.path("minItems").asInt()).isEqualTo(1);

        ObjectNode batch = (ObjectNode) operation.at("/requestBody/content/application~1json/examples/"
                + exampleName + "/value").deepCopy();
        String guidType = batch.path("guid_type").asString();
        long templateId = this.insertTemplate(guidType, structure);
        ObjectNode createPayload = (ObjectNode) openApi.at("/paths/~1api~1documents/post/requestBody/content/"
                + "application~1json/examples/" + exampleName + "/value").deepCopy();
        createPayload.put("template_id", templateId);
        if (cover) {
            createPayload.withArray("pages").get(0).withArray("paragraphs").addObject()
                    .put("paragraph_id", 3).put("guidelines", "");
            createPayload.withArray("pages").addObject().put("page_number", 2)
                    .putArray("paragraphs").addObject().put("paragraph_id", 1).put("guidelines", "");
        } else {
            createPayload.withArray("pages").get(0).withArray("blocks").addObject().put("block_id", 2);
            createPayload.withArray("pages").get(0).withArray("blocks").addObject().put("block_id", 3);
            createPayload.withArray("pages").addObject().put("page_number", 2)
                    .putArray("blocks").addObject().put("block_id", 1);
            createPayload.withArray("pages").get(1).withArray("blocks").addObject().put("block_id", 2);
        }
        long guidId = this.create(createPayload);

        ObjectNode outside = this.bodyItem(targetKey, 1, 3, "대상 밖 본문");
        ObjectNode overwritten = this.bodyItem(targetKey, 1, 1, "기존 본문");
        this.read(this.putBody(guidId, outside.toString()), 200);
        this.read(this.putBody(guidId, overwritten.toString()), 200);
        OffsetDateTime preciseVersion = OffsetDateTime.parse("2026-11-22T10:00:00.123456Z");
        this.jdbcTemplate.update("UPDATE guids SET updated_at = ? WHERE guid_id = ?", preciseVersion, guidId);
        JsonNode before = this.detail(guidId);
        assertThat(before.path("updated_at").asString()).isEqualTo(preciseVersion.toString());
        batch.put("expected_updated_at", before.path("updated_at").asString());
        ObjectNode firstPageFirstTarget = this.bodyItem(targetKey, 1, 1, "");
        ObjectNode firstPageSecondTarget = this.bodyItem(targetKey, 1, 2, "  ");
        ObjectNode secondPageFirstTarget = this.bodyItem(targetKey, 2, 1, "둘째 페이지");
        batch.putArray("bodies").add(firstPageSecondTarget).add(secondPageFirstTarget).add(firstPageFirstTarget);

        ObjectNode roundedVersion = batch.deepCopy().put("expected_updated_at", "2026-11-22T10:00:00.123Z");
        this.assertError(this.patchBodies(guidId, roundedVersion), 409, "GUID_BODY_CONFLICT");
        ObjectNode invalidTarget = batch.deepCopy();
        invalidTarget.withArray("bodies").add(this.bodyItem(targetKey, 2, 2, "잘못된 대상"));
        this.assertError(this.patchBodies(guidId, invalidTarget), 400, "VALIDATION_FAILED");
        String otherType = cover ? "RESUME" : "COVER_LETTER";
        String otherTargetKey = cover ? "block_id" : "paragraph_id";
        String conflictingTypes = """
                {"guid_type":"%s","guid_type":"%s","expected_updated_at":"%s","bodies":[%s]}
                """.formatted(otherType, guidType, preciseVersion, this.bodyItem(otherTargetKey, 1, 1, "잘못된 유형"));
        this.assertError(this.patchBodies(guidId, conflictingTypes), 400, "VALIDATION_FAILED");
        assertThat(this.detail(guidId)).isEqualTo(before);
        JsonNode saved = this.read(this.patchBodies(guidId, batch), 200);
        JsonNode after = this.detail(guidId);
        assertThat(saved.at("/response/updated_at")).isEqualTo(after.path("updated_at"));
        assertThat(after.path("updated_at")).isNotEqualTo(before.path("updated_at"));
        assertThat(after.path("bodies").valueStream().toList())
                .containsExactly(outside, firstPageFirstTarget, firstPageSecondTarget, secondPageFirstTarget);
        for (String field : List.of("title", "template_structure", "pages", "created_at", "status")) {
            assertThat(after.path(field)).isEqualTo(before.path(field));
        }
        this.assertError(this.patchBodies(guidId, batch), 409, "GUID_BODY_CONFLICT");
        assertThat(this.detail(guidId)).isEqualTo(after);

        batch.put("expected_updated_at", saved.at("/response/updated_at").asString());
        assertThat(this.read(this.patchBodies(guidId, batch), 200)).isEqualTo(saved);
        assertThat(this.detail(guidId)).isEqualTo(after);
        createPayload.remove("template_id");
        createPayload.put("title", "일괄 저장 후 제목 수정");
        this.read(this.put(Long.toString(guidId), createPayload.toString()), 200);
        JsonNode afterSettings = this.detail(guidId);
        assertThat(afterSettings.path("bodies")).isEqualTo(after.path("bodies"));
        assertThat(afterSettings.path("title").asString()).isEqualTo("일괄 저장 후 제목 수정");
        this.read(this.putBody(guidId, overwritten.toString()), 200);
        assertThat(this.detail(guidId).path("bodies").valueStream().toList())
                .containsExactly(outside, overwritten, firstPageSecondTarget, secondPageFirstTarget);
    }

    /** 유효한 항목과 잘못된 위치 또는 중복이 함께 오면 기존 저장 상태를 보존한다. */
    @Test
    public void rejectsInvalidBatchesAtomically() throws Exception {
        long guidId = this.createGridGuide(this.insertTemplate("RESUME", GRID_STRUCTURE));
        ObjectNode firstBody = this.bodyItem("block_id", 1, 1, "기존 본문");
        this.read(this.putBody(guidId, firstBody.toString()), 200);
        JsonNode before = this.detail(guidId);
        ObjectNode batch = this.jsonMapper.createObjectNode().put("guid_type", "RESUME")
                .put("expected_updated_at", before.path("updated_at").asString());
        ObjectNode valid = firstBody.deepCopy().put("content", "반영되지 않을 본문");
        for (ObjectNode invalid : List.of(
                this.bodyItem("block_id", 1, 1, "중복"),
                this.bodyItem("block_id", 1, 99, "없는 블록"),
                this.bodyItem("block_id", 2, 1, "없는 페이지"))) {
            batch.putArray("bodies").add(valid).add(invalid);
            this.assertError(this.patchBodies(guidId, batch), 400, "VALIDATION_FAILED");
        }

        batch.putArray("bodies").add(valid);
        batch.put("guid_type", "PORTFOLIO");
        this.assertError(this.patchBodies(guidId, batch), 400, "VALIDATION_FAILED");
        batch.put("guid_type", "RESUME");
        batch.putArray("bodies").add(valid).add(valid.deepCopy().putNull("paragraph_id"));
        this.assertError(this.patchBodies(guidId, batch), 400, "INVALID_REQUEST");
        assertThat(this.detail(guidId)).isEqualTo(before);
        batch.putArray("bodies").add(valid);
        this.assertError(this.patchBodies(Long.MAX_VALUE, batch), 404, "GUID_NOT_FOUND");
    }

    /** 현재 저장 버전을 가진 두 일괄 요청이 실제 PostgreSQL에서 경합하면 한 요청만 적용한다. */
    @Test
    public void returnsConflictWhenConcurrentBatchSaveWins() throws Exception {
        long guidId = this.createGridGuide(this.insertTemplate("RESUME", GRID_STRUCTURE));
        String updatedAt = this.detail(guidId).path("updated_at").asString();
        ObjectNode firstBatch = this.batchWithOneBlock(updatedAt, "첫 번째 저장");
        ObjectNode secondBatch = this.batchWithOneBlock(updatedAt, "두 번째 저장");
        try (Connection lockingConnection = this.dataSource.getConnection()) {
            lockingConnection.setAutoCommit(false);
            try {
                int lockingPid;
                try (PreparedStatement lock = lockingConnection.prepareStatement(
                        "SELECT pg_backend_pid() FROM guids WHERE guid_id = ? FOR UPDATE")) {
                    lock.setLong(1, guidId);
                    try (ResultSet result = lock.executeQuery()) {
                        assertThat(result.next()).isTrue();
                        lockingPid = result.getInt(1);
                    }
                }
                CompletableFuture<HttpResponse<String>> firstSave = this.httpClient.sendAsync(
                        this.patchBodies(guidId, firstBatch), HttpResponse.BodyHandlers.ofString());
                this.awaitBlockedUpdates(lockingPid, 1);
                CompletableFuture<HttpResponse<String>> secondSave = this.httpClient.sendAsync(
                        this.patchBodies(guidId, secondBatch), HttpResponse.BodyHandlers.ofString());
                this.awaitBlockedUpdates(lockingPid, 2);
                lockingConnection.commit();

                HttpResponse<String> firstResponse = firstSave.get(10, TimeUnit.SECONDS);
                HttpResponse<String> secondResponse = secondSave.get(10, TimeUnit.SECONDS);
                assertThat(List.of(firstResponse.statusCode(), secondResponse.statusCode()))
                        .containsExactlyInAnyOrder(200, 409);
                boolean firstWon = firstResponse.statusCode() == 200;
                JsonNode success = this.readResponse(firstWon ? firstResponse : secondResponse, 200);
                JsonNode conflict = this.readResponse(firstWon ? secondResponse : firstResponse, 409);
                assertThat(conflict.path("error").asString()).isEqualTo("GUID_BODY_CONFLICT");
                JsonNode after = this.detail(guidId);
                assertThat(after.path("updated_at")).isEqualTo(success.at("/response/updated_at"));
                assertThat(after.path("bodies")).isEqualTo((firstWon ? firstBatch : secondBatch).path("bodies"));
            } finally {
                lockingConnection.rollback();
            }
        }
    }

    /** DTO를 직접 바인딩하고 서비스 호출 없이 문자열과 대상 형식 규칙을 확인한다. */
    @Test
    public void validatesBodyRequestDto() {
        JsonMapper mapper = JsonMapper.builder().build();
        GuidBodyUpdateRequest valid = mapper.readValue("""
                {"page_number":1,"block_id":1,"content":"  "}
                """, GuidBodyUpdateRequest.class);
        GuidBodyUpdateRequest invalid = mapper.readValue("""
                {"page_number":1,"block_id":1,"paragraph_id":1,"content":null}
                """, GuidBodyUpdateRequest.class);

        try (ValidatorFactory validatorFactory = Validation.buildDefaultValidatorFactory()) {
            assertThat(validatorFactory.getValidator().validate(valid)).isEmpty();
            assertThat(valid.getContent()).isEqualTo("  ");
            assertThat(validatorFactory.getValidator().validate(invalid))
                    .extracting(ConstraintViolation::getPropertyPath)
                    .map(Object::toString)
                    .containsExactlyInAnyOrder("singleTarget", "content");
        }
        assertThatThrownBy(() -> mapper.readValue("""
                {"page_number":1,"block_id":1,"content":42}
                """, GuidBodyUpdateRequest.class)).isInstanceOf(MismatchedInputException.class);
    }

    /** 본문 형식, 대상 키와 복사본의 위치가 잘못되면 저장값을 보존한다. */
    @Test
    public void rejectsInvalidBodyTargetsAndContent() throws Exception {
        long guidId = this.createGridGuide(this.insertTemplate("RESUME", GRID_STRUCTURE));
        this.read(this.putBody(guidId, """
                {"page_number":1,"block_id":1,"content":"기존 본문"}
                """), 200);
        JsonNode before = this.detail(guidId);
        for (String payload : List.of(
                """
                {"page_number":1,"block_id":1,"paragraph_id":1,"content":""}
                """, """
                {"page_number":1,"content":""}
                """, """
                {"page_number":1,"paragraph_id":1,"content":""}
                """, """
                {"page_number":2,"block_id":1,"content":""}
                """, """
                {"page_number":1,"block_id":2,"content":""}
                """, """
                {"page_number":1,"block_id":1,"content":null}
                """, """
                {"page_number":1,"block_id":1}
                """, """
                {"page_number":null,"block_id":1,"content":""}
                """)) {
            this.assertError(this.putBody(guidId, payload), 400, "VALIDATION_FAILED");
        }
        for (String payload : List.of(
                """
                {"page_number":1,"block_id":1,"paragraph_id":null,"content":""}
                """, """
                {"page_number":1,"block_id":1,"content":42}
                """, """
                {"page_number":1,"block_id":1,"content":false}
                """, """
                {"page_number":1,"block_id":1,"content":{}}
                """, """
                {"page_number":1,"block_id":1,"content":[]}
                """)) {
            this.assertError(this.putBody(guidId, payload), 400, "INVALID_REQUEST");
        }
        assertThat(this.detail(guidId)).isEqualTo(before);
    }

    /** 실제 두 HTTP 저장이 같은 행을 읽으면 한 요청만 확정되고 다른 요청은 409를 받는다. */
    @Test
    public void returnsConflictWhenConcurrentBodySaveWins() throws Exception {
        long guidId = this.createGridGuide(this.insertTemplate("RESUME", GRID_STRUCTURE));
        try (Connection lockingConnection = this.dataSource.getConnection()) {
            lockingConnection.setAutoCommit(false);
            int lockingPid;
            try (PreparedStatement lock = lockingConnection.prepareStatement(
                    "SELECT pg_backend_pid() FROM guids WHERE guid_id = ? FOR UPDATE")) {
                lock.setLong(1, guidId);
                try (ResultSet result = lock.executeQuery()) {
                    assertThat(result.next()).isTrue();
                    lockingPid = result.getInt(1);
                }
            }
            try {
                CompletableFuture<HttpResponse<String>> firstSave = this.httpClient.sendAsync(this.putBody(guidId, """
                        {"page_number":1,"block_id":1,"content":"첫 번째 요청"}
                        """), HttpResponse.BodyHandlers.ofString());
                this.awaitBlockedUpdates(lockingPid, 1);
                CompletableFuture<HttpResponse<String>> secondSave = this.httpClient.sendAsync(this.putBody(guidId, """
                        {"page_number":1,"block_id":1,"content":"두 번째 요청"}
                        """), HttpResponse.BodyHandlers.ofString());
                this.awaitBlockedUpdates(lockingPid, 2);
                lockingConnection.commit();
                HttpResponse<String> firstResponse = firstSave.get(10, TimeUnit.SECONDS);
                HttpResponse<String> secondResponse = secondSave.get(10, TimeUnit.SECONDS);
                assertThat(List.of(firstResponse.statusCode(), secondResponse.statusCode()))
                        .containsExactlyInAnyOrder(200, 409);
                HttpResponse<String> conflict = firstResponse.statusCode() == 409 ? firstResponse : secondResponse;
                assertThat(this.readResponse(conflict, 409).path("error").asString()).isEqualTo("GUID_BODY_CONFLICT");
                assertThat(this.detail(guidId).at("/bodies/0/content").asString())
                        .isEqualTo(firstResponse.statusCode() == 200 ? "첫 번째 요청" : "두 번째 요청");
            } finally {
                lockingConnection.rollback();
            }
        }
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
    @ParameterizedTest
    @ValueSource(strings = {"settings", "single", "batch"})
    public void returnsGuideNotFoundWhenConcurrentDeleteWins(String updateType) throws Exception {
        long guidId = this.createGridGuide(this.insertTemplate("RESUME", GRID_STRUCTURE));
        String content = "삭제와 경합하는 본문";
        HttpRequest save = switch (updateType) {
            case "single" -> this.putBody(guidId, this.bodyItem("block_id", 1, 1, content).toString());
            case "batch" -> this.patchBodies(guidId,
                    this.batchWithOneBlock(this.detail(guidId).path("updated_at").asString(), content));
            case "settings" -> this.put(Long.toString(guidId), GRID_UPDATE);
            default -> throw new IllegalArgumentException(updateType);
        };
        if (updateType.equals("single")) {
            this.assertError(this.putBody(Long.MAX_VALUE, """
                    {"page_number":1,"block_id":1,"content":""}
                    """), 404, "GUID_NOT_FOUND");
        }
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
                    save, HttpResponse.BodyHandlers.ofString());
            try {
                this.awaitBlockedUpdates(deletingPid, 1);
                deletingConnection.commit();
                JsonNode error = this.readResponse(pending.get(10, TimeUnit.SECONDS), 404);
                assertThat(error.path("error").asString()).isEqualTo("GUID_NOT_FOUND");
                assertThat(error.path("response").isNull()).isTrue();
            } finally {
                deletingConnection.rollback();
            }
        }
        this.assertError(this.request(GUID_PATH + "/" + guidId).GET().build(), 404, "GUID_NOT_FOUND");
        this.assertError(save, 404, "GUID_NOT_FOUND");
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

    /**
     * PostgreSQL에서 가이드 행을 잠근 트랜잭션을 직간접으로 기다리는 갱신을 확인한다.
     *
     * @param blockingPid 행을 잠근 세션의 PID
     * @param expectedCount 잠금을 기다려야 하는 갱신 수
     */
    private void awaitBlockedUpdates(int blockingPid, int expectedCount) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            Integer blockedCount = this.jdbcTemplate.queryForObject("""
                    WITH RECURSIVE blocked(pid) AS (
                        SELECT CAST(? AS integer)
                        UNION
                        SELECT activity.pid FROM pg_stat_activity activity
                        JOIN blocked blocker ON blocker.pid = ANY(pg_blocking_pids(activity.pid))
                        WHERE activity.query ILIKE 'update guids %'
                    )
                    SELECT COUNT(*) - 1 FROM blocked
                    """, Integer.class, blockingPid);
            if (Integer.valueOf(expectedCount).equals(blockedCount)) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("Expected " + expectedCount + " blocked guide UPDATE statements");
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

    /**
     * 단일 대상 본문 저장 요청에 JSON을 연결한다.
     *
     * @param guidId 수정할 가이드 식별자
     * @param payload 본문 저장 요청 JSON
     * @return 본문 저장 HTTP 요청
     */
    private HttpRequest putBody(long guidId, String payload) {
        return this.request(GUID_PATH + "/" + guidId + "/bodies").header("Content-Type", JSON)
                .PUT(HttpRequest.BodyPublishers.ofString(payload)).build();
    }

    /** 대상 위치와 본문을 HTTP 요청 항목으로 만든다. */
    private ObjectNode bodyItem(String targetKey, int pageNumber, int targetId, String content) {
        return this.jsonMapper.createObjectNode().put("page_number", pageNumber)
                .put(targetKey, targetId).put("content", content);
    }

    /** 이력서 가이드의 첫 블록을 수정하는 일괄 요청을 만든다. */
    private ObjectNode batchWithOneBlock(String updatedAt, String content) {
        ObjectNode batch = this.jsonMapper.createObjectNode()
                .put("guid_type", "RESUME").put("expected_updated_at", updatedAt);
        batch.putArray("bodies").add(this.bodyItem("block_id", 1, 1, content));
        return batch;
    }

    /** 일괄 본문 저장 요청에 JSON을 연결한다. */
    private HttpRequest patchBodies(long guidId, ObjectNode payload) {
        return this.patchBodies(guidId, payload.toString());
    }

    /** 중복 키처럼 JSON 트리로 표현할 수 없는 일괄 요청을 보낸다. */
    private HttpRequest patchBodies(long guidId, String payload) {
        return this.request(GUID_PATH + "/" + guidId + "/bodies").header("Content-Type", JSON)
                .method("PATCH", HttpRequest.BodyPublishers.ofString(payload)).build();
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

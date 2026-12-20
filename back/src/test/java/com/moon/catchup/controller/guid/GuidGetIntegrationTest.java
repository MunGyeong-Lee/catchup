package com.moon.catchup.controller.guid;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.moon.catchup.domain.export.DocumentExportInputVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.TextVo;
import com.moon.catchup.service.export.DocumentExportInputReader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 실제 HTTP 서버와 PostgreSQL을 사용해 가이드 상세 조회 계약을 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class GuidGetIntegrationTest {
    private static final String GUID_PATH = "/api/documents";
    private static final String JSON = "application/json";

    @LocalServerPort private int port;
    @Autowired private DocumentExportInputReader documentExportInputReader;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Long> templateIdList = new ArrayList<>();
    private final List<Long> guidIdList = new ArrayList<>();

    /** HTTP 트랜잭션에서 등록한 검증 데이터를 식별자로 정리한다. */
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
     * 자기소개서를 등록하고 문단을 역순으로 저장한 후 원본 템플릿 없이 출력 순서를 복원한다.
     *
     * @throws IOException HTTP 요청에 실패한 경우
     * @throws InterruptedException HTTP 요청이 중단된 경우
     */
    @Test
    public void exportsSavedParagraphsInCopiedTemplateOrder() throws IOException, InterruptedException {
        JsonNode detail = this.detailResponses().at("/200/content/application~1json/examples/COVER_LETTER/value/response");
        long templateId = this.insertTemplate("COVER_LETTER", detail.path("template_structure"));
        ObjectNode payload = this.jsonMapper.createObjectNode();
        payload.put("guid_type", "COVER_LETTER").put("template_id", templateId).put("title", "문단 출력");
        payload.set("pages", detail.path("pages"));
        HttpRequest createRequest = this.request(GUID_PATH).header("Content-Type", JSON)
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
        long guidId = this.readJson(createRequest, 201).at("/response/guid_id").asLong();
        this.guidIdList.add(guidId);
        assertThat(this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId)).isEqualTo(1);
        for (String body : List.of(
                """
                {"page_number":2,"paragraph_id":1,"content":"  "}
                """,
                """
                {"page_number":1,"paragraph_id":1,"content":"둘째"}
                """,
                """
                {"page_number":1,"paragraph_id":2,"content":"첫째"}
                """)) {
            HttpRequest saveRequest = this.request(GUID_PATH + "/" + guidId + "/bodies").header("Content-Type", JSON)
                    .PUT(HttpRequest.BodyPublishers.ofString(body)).build();
            this.readJson(saveRequest, 200);
        }

        DocumentExportInputVo input = this.documentExportInputReader.getInput(guidId);

        assertThat(input.getPages()).hasSize(2);
        assertThat(input.getPages().getFirst().getElements()).extracting(element -> ((TextVo) element).getText())
                .containsExactly("첫째", "둘째");
        assertThat(input.getPages().getLast().getElements()).extracting(element -> ((TextVo) element).getText())
                .containsExactly("  ");
    }

    /**
     * 네 가이드 유형을 실제 POST로 등록하고 원본 템플릿 삭제 후 저장 순서와 전체 공개 응답을 대조한다.
     *
     * @param guidType 등록할 가이드 유형
     * @throws IOException HTTP 요청에 실패한 경우
     * @throws InterruptedException HTTP 요청이 중단된 경우
     */
    @ParameterizedTest
    @ValueSource(strings = {"RESUME", "CAREER_DESCRIPTION", "PORTFOLIO", "COVER_LETTER"})
    public void restoresStoredGuide(String guidType) throws IOException, InterruptedException {
        boolean coverLetter = "COVER_LETTER".equals(guidType);
        ObjectNode expected = (ObjectNode) this.detailResponses().path("200").path("content").path(JSON)
                .path("examples").path(coverLetter ? "COVER_LETTER" : "GRID").path("value");
        ObjectNode detail = (ObjectNode) expected.path("response");
        long templateId = this.insertTemplate(guidType, detail.path("template_structure"));
        ObjectNode payload = this.jsonMapper.createObjectNode();
        payload.put("guid_type", guidType).put("template_id", templateId).put("title", "상세 조회 검증");
        ArrayNode pages = ((ArrayNode) detail.path("pages")).deepCopy();
        ArrayNode items = (ArrayNode) pages.get(0).path(coverLetter ? "paragraphs" : "blocks");
        JsonNode firstItem = items.remove(0);
        items.add(firstItem);
        JsonNode firstPage = pages.remove(0);
        pages.add(firstPage);
        payload.set("pages", pages);

        HttpRequest createRequest = this.request(GUID_PATH).header("Content-Type", JSON)
                .POST(HttpRequest.BodyPublishers.ofString(this.jsonMapper.writeValueAsString(payload))).build();
        long guidId = this.readJson(createRequest, 201).path("response").path("guid_id").asLong();
        assertThat(guidId).isPositive();
        this.guidIdList.add(guidId);
        assertThat(this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId)).isEqualTo(1);

        assertThat(this.jdbcTemplate.update("""
                UPDATE guids SET content = content || CAST(? AS jsonb) WHERE guid_id = ?
                """, """
                {"storagePath":"private/guide-attachment","secret":"internal-test-value"}
                """, guidId)).isEqualTo(1);

        HttpRequest getRequest = this.request(GUID_PATH + "/" + guidId).GET().build();
        assertThat(this.readJson(getRequest, 200).path("response").path("bodies"))
                .isEqualTo(this.jsonMapper.createArrayNode());

        String targetField = coverLetter ? "paragraph_id" : "block_id";
        ArrayNode storedBodyList = this.jsonMapper.createArrayNode();
        for (JsonNode body : detail.path("bodies")) {
            storedBodyList.addObject().put("pageNumber", body.path("page_number").asInt())
                    .put("targetId", body.path(targetField).asInt()).put("text", body.path("content").asString());
        }
        assertThat(storedBodyList.size()).isEqualTo(2);
        assertThat(storedBodyList.get(0).path("text").asString()).startsWith("  ").endsWith("  ");
        assertThat(storedBodyList.get(1).path("text").asString()).isEmpty();
        assertThat(this.jdbcTemplate.update("""
                UPDATE guids SET content = content || jsonb_build_object('bodies', CAST(? AS jsonb)) WHERE guid_id = ?
                """, this.jsonMapper.writeValueAsString(storedBodyList), guidId)).isEqualTo(1);

        JsonNode actual = this.readJson(getRequest, 200);
        JsonNode actualDetail = actual.path("response");
        assertThat(actualDetail.has("template_id")).isFalse();
        assertThat(actualDetail.path("template_structure")).isEqualTo(detail.path("template_structure"));
        assertThat(actualDetail.path("pages")).isEqualTo(detail.path("pages"));
        for (String field : List.of("created_at", "updated_at")) {
            String timestamp = actualDetail.path(field).asString();
            Instant.parse(timestamp);
            detail.put(field, timestamp);
        }
        detail.put("guid_id", guidId).put("guid_type", guidType)
                .put("title", "상세 조회 검증");

        // 전체 응답을 비교해 저장 순서와 값뿐 아니라 공개 필드 집합도 확인한다.
        assertThat(actual).isEqualTo(this.jsonMapper.readTree(this.jsonMapper.writeValueAsString(expected)));
    }

    /**
     * 잘못된 경로 값과 없는 식별자의 HTTP 상태 및 공통 응답을 확인한다.
     *
     * @param pathValue 상세 조회 경로 값
     * @throws IOException HTTP 요청에 실패한 경우
     * @throws InterruptedException HTTP 요청이 중단된 경우
     */
    @ParameterizedTest
    @ValueSource(strings = {"invalid", "9223372036854775808", "-1"})
    public void returnsDocumentedError(String pathValue) throws IOException, InterruptedException {
        int status = "-1".equals(pathValue) ? 404 : 400;
        JsonNode actual = this.readJson(this.request(GUID_PATH + "/" + pathValue).GET().build(), status);
        JsonNode examples = this.detailResponses().path(Integer.toString(status)).path("content").path(JSON)
                .path("examples");
        assertThat(examples.size()).isEqualTo(1);
        assertThat(actual).isEqualTo(examples.iterator().next().path("value"));
    }

    /**
     * 상세 응답의 OpenAPI 경로 변수, 공통 응답 및 유형별 스키마 연결을 확인한다.
     *
     * @throws IOException HTTP 요청에 실패한 경우
     * @throws InterruptedException HTTP 요청이 중단된 경우
     */
    @Test
    public void publishesDetailSchema() throws IOException, InterruptedException {
        JsonNode openApi = this.readJson(this.request("/v3/api-docs").GET().build(), 200);
        JsonNode operation = openApi.path("paths").path(GUID_PATH + "/{documentId}").path("get");
        JsonNode parameter = operation.path("parameters").path(0);
        assertThat(parameter.path("in").asString()).isEqualTo("path");
        assertThat(parameter.path("name").asString()).isEqualTo("documentId");
        assertThat(parameter.path("required").asBoolean()).isTrue();
        assertThat(parameter.path("schema").path("format").asString()).isEqualTo("int64");
        JsonNode responses = operation.path("responses");
        assertThat(responses.propertyNames()).containsExactlyInAnyOrder("200", "400", "401", "403", "404");
        assertThat(responses.path("200").path("content").path(JSON).path("schema").path("$ref").asString())
                .endsWith("/GuidDetailsEnvelope");

        JsonNode examples = responses.path("200").path("content").path(JSON).path("examples");
        assertThat(examples.propertyNames()).containsExactlyInAnyOrder("GRID", "COVER_LETTER");
        for (String exampleName : List.of("GRID", "COVER_LETTER")) {
            JsonNode exampleDetail = examples.path(exampleName).path("value").path("response");
            assertThat(exampleDetail.propertyNames()).contains("template_structure", "pages", "bodies")
                    .doesNotContain("template_id");
        }

        JsonNode schemas = openApi.path("components").path("schemas");
        assertThat(schemas.path("GuidDetailsEnvelope").path("properties").path("response").path("$ref").asString())
                .endsWith("/GuidDetailsResponse");
        for (String schemaName : List.of("GuidDetailsResponse", "GridGuidDetailsResponse",
                "CoverLetterGuidDetailsResponse")) {
            JsonNode schema = schemas.path(schemaName);
            assertThat(schema.isObject()).isTrue();
            assertThat(schema.path("properties").has("template_id")).isFalse();
            assertThat(schema.path("required").valueStream().map(JsonNode::asString)).doesNotContain("template_id");
        }
        JsonNode detailSchema = schemas.path("GuidDetailsResponse");
        assertThat(detailSchema.path("oneOf").size()).isEqualTo(2);
        assertThat(detailSchema.path("required").valueStream().map(JsonNode::asString)).contains("bodies");
        assertThat(detailSchema.path("properties").path("bodies").path("items").path("$ref").asString())
                .endsWith("/GuidBodyResponse");
        JsonNode bodySchema = schemas.path("GuidBodyResponse");
        assertThat(bodySchema.path("properties").propertyNames())
                .containsExactlyInAnyOrder("page_number", "block_id", "paragraph_id", "content");
        assertThat(bodySchema.path("required").valueStream().map(JsonNode::asString))
                .containsExactlyInAnyOrder("page_number", "content");
        JsonNode discriminator = detailSchema.path("discriminator");
        assertThat(discriminator.path("propertyName").asString()).isEqualTo("guid_type");
        assertThat(discriminator.path("mapping").propertyNames())
                .containsExactlyInAnyOrder("RESUME", "CAREER_DESCRIPTION", "PORTFOLIO", "COVER_LETTER");
    }

    /**
     * 공개 예시의 구조를 저장용 필드명으로 옮겨 등록 테스트용 템플릿을 만든다.
     *
     * @param guidType 가이드와 템플릿의 공통 유형
     * @param structure 공개 응답 예시의 템플릿 구조
     * @return 생성한 템플릿 식별자
     */
    private long insertTemplate(String guidType, JsonNode structure) {
        String storedStructure = this.jsonMapper.writeValueAsString(structure)
                .replace("\"heading_id\"", "\"headingId\"")
                .replace("\"paragraph_ids\"", "\"paragraphIds\"")
                .replace("\"column_span\"", "\"columnSpan\"")
                .replace("\"row_span\"", "\"rowSpan\"");
        Long templateId = this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (document_type, title, structure)
                VALUES (?, '상세 조회 검증 템플릿', CAST(? AS jsonb))
                RETURNING template_id
                """, Long.class, guidType, storedStructure);
        this.templateIdList.add(templateId);
        return templateId;
    }

    /** 상세 조회의 OpenAPI 응답 정의를 실제 문서 엔드포인트에서 읽는다. */
    private JsonNode detailResponses() throws IOException, InterruptedException {
        return this.readJson(this.request("/v3/api-docs").GET().build(), 200)
                .path("paths").path(GUID_PATH + "/{documentId}").path("get").path("responses");
    }

    /** 실제 HTTP 응답의 상태와 콘텐츠 형식을 확인하고 JSON을 읽는다. */
    private JsonNode readJson(HttpRequest request, int status) throws IOException, InterruptedException {
        HttpResponse<String> response = this.httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).withFailMessage("Unexpected HTTP response: %s", response.body())
                .isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith(JSON);
        return this.jsonMapper.readTree(response.body());
    }

    /** 통합 테스트 서버로 보낼 HTTP 요청 빌더를 만든다. */
    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + this.port + path))
                .timeout(Duration.ofSeconds(10));
    }
}

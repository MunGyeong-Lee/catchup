package com.moon.catchup.controller.guid;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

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

/** 실제 HTTP 요청과 PostgreSQL로 가이드 등록 API 계약을 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class GuidCreateIntegrationTest {
    private static final String GUID_PATH = "/api/documents";
    private static final String TITLE_PREFIX = "guid-create-http-test-";
    private static final String GRID_STRUCTURE = """
            {"pages":[{"orientation":"PORTRAIT","blocks":[
              {"id":1,"type":"TEXT","title":null,"placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}}
            ]}]}
            """;
    private static final String COVER_LETTER_STRUCTURE = """
            {"pages":[{"headingId":1,"paragraphIds":[1,2]}]}
            """;

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<Long> templateIdList = new ArrayList<>();

    /** HTTP 트랜잭션에서 생성한 검증 데이터와 테스트 템플릿을 정리한다. */
    @AfterEach
    public void deleteTestData() {
        this.jdbcTemplate.update("DELETE FROM guids WHERE title LIKE ?", TITLE_PREFIX + "%");
        for (Long templateId : this.templateIdList) {
            this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId);
        }
    }

    /**
     * 수동 시작은 템플릿이나 AI 연결 없이 문서와 초기 버전만 저장한다.
     * @param type 문서 유형
     */
    @ParameterizedTest
    @ValueSource(strings = {"RESUME", "PORTFOLIO", "CAREER_DESCRIPTION", "COVER_LETTER"})
    public void startsWithoutTemplate(String type) throws IOException, InterruptedException {
        Long before = this.jdbcTemplate.queryForObject("SELECT count(*) FROM templates", Long.class);
        String payload = """
                {"guid_type":"%s","manual":true,"title":"%sdraft","writing_settings":{"global":{"tone":"직접 선택"}}}
                """.formatted(type, TITLE_PREFIX);
        HttpResponse<String> result = this.httpClient.send(this.request(GUID_PATH + "/drafts")
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(payload)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).as(result.body()).isEqualTo(201);
        long id = this.jsonMapper.readTree(result.body()).at("/response/guid_id").asLong();
        JsonNode content = this.readContent(id);
        assertThat(content.at("/writingSettings/overrides/global/tone").asString()).isEqualTo("직접 선택");
        assertThat(content.at("/templateStructure/pages").size()).isOne();
        assertThat(content.has("writingPlan")).isFalse();
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM templates", Long.class)).isEqualTo(before);
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM guid_versions WHERE guid_id=?",
                Long.class, id)).isOne();
    }

    /** 유형이 없으면 구조 설계나 저장을 시작하지 않는다. */
    @Test
    public void rejectsMissingDraftType() throws IOException, InterruptedException {
        HttpResponse<String> response = this.httpClient.send(this.request(GUID_PATH + "/drafts")
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(400);
    }

    /** 그리드 유형은 공통 응답에 등록 식별자를 반환하고 가이드를 JSONB에 저장한다. */
    @ParameterizedTest
    @ValueSource(strings = {"RESUME", "CAREER_DESCRIPTION", "PORTFOLIO"})
    public void createsGridGuide(String guidType) throws IOException, InterruptedException {
        long templateId = this.insertTemplate(guidType, GRID_STRUCTURE);
        long guidId = this.create("""
                {"guid_type":"%s","template_id":%d,"title":"%s%s",
                 "pages":[{"page_number":1,"blocks":[{"block_id":1,"example":"작성 예시"}]}]}
                """.formatted(guidType, templateId, TITLE_PREFIX, guidType));

        assertThat(this.jdbcTemplate.queryForObject("SELECT guid_type FROM guids WHERE guid_id = ?", String.class, guidId))
                .isEqualTo(guidType);
        assertThat(this.jdbcTemplate.queryForObject("SELECT status FROM guids WHERE guid_id = ?", String.class, guidId))
                .isEqualTo("DRAFT");
        JsonNode content = this.readContent(guidId);
        assertThat(content.path("templateStructure")).isEqualTo(this.jsonMapper.readTree(GRID_STRUCTURE));
        assertThat(content.path("pages").get(0).path("blocks").get(0).path("example").asString()).isEqualTo("작성 예시");
    }

    /** OpenAPI의 두 등록 예시를 호출해 실제 등록과 템플릿 순 복원을 확인한다. */
    @Test
    public void publishesAndExecutesOpenApiExamples() throws IOException, InterruptedException {
        HttpResponse<String> response = this.httpClient.send(this.request("/v3/api-docs").GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode openApi = this.jsonMapper.readTree(response.body());
        JsonNode operation = openApi.path("paths").path(GUID_PATH).path("post");
        JsonNode responses = operation.path("responses");
        assertThat(responses.propertyNames()).contains("201", "400", "404");
        assertThat(responses.path("400").path("description").asString()).contains("INVALID_REQUEST", "VALIDATION_FAILED");
        assertThat(responses.path("404").path("description").asString()).contains("TEMPLATE_NOT_FOUND", "SOURCE_NOT_FOUND");
        JsonNode schemas = openApi.path("components").path("schemas");
        assertThat(schemas.path("GuidCreateResponse").path("properties").propertyNames()).containsExactly("guid_id");
        assertThat(schemas.path("GuidCreateEnvelope").path("properties").path("response").path("$ref").asString())
                .endsWith("/GuidCreateResponse");
        JsonNode discriminator = schemas.path("GuidCreateRequest").path("discriminator");
        assertThat(discriminator.path("propertyName").asString()).isEqualTo("guid_type");
        assertThat(discriminator.path("mapping").propertyNames())
                .containsExactlyInAnyOrder("RESUME", "CAREER_DESCRIPTION", "PORTFOLIO", "COVER_LETTER");

        JsonNode examples = operation.path("requestBody").path("content").path("application/json").path("examples");
        assertThat(examples.propertyNames()).containsExactlyInAnyOrder("GRID", "COVER_LETTER");
        for (String exampleName : examples.propertyNames()) {
            JsonNode value = examples.path(exampleName).path("value");
            assertThat(value.isObject()).isTrue();
            ObjectNode payload = (ObjectNode) value;
            String guidType = payload.path("guid_type").asString();
            String structure = "COVER_LETTER".equals(guidType) ? COVER_LETTER_STRUCTURE : GRID_STRUCTURE;
            payload.put("template_id", this.insertTemplate(guidType, structure));
            payload.put("title", TITLE_PREFIX + exampleName);
            long guidId = this.create(this.jsonMapper.writeValueAsString(payload));

            JsonNode content = this.readContent(guidId);
            assertThat(content.path("templateStructure")).isEqualTo(this.jsonMapper.readTree(structure));
            JsonNode page = content.path("pages").get(0);
            if ("COVER_LETTER".equals(guidType)) {
                assertThat(page.path("paragraphs").get(0).path("guidelines").asString()).isEmpty();
                assertThat(page.path("paragraphs").get(1).path("paragraphId").asInt()).isEqualTo(2);
            } else {
                assertThat(page.path("blocks").get(0).path("materials").path("directInput").asString())
                        .isEqualTo("정산 배치 개선 경험");
            }
        }
    }

    /** 형식 오류와 지원하지 않는 유형을 공통 요청 오류로 처리한다. */
    @ParameterizedTest
    @ValueSource(strings = {"{", "{}", "{\"guid_type\":\"UNKNOWN\"}", "{\"guid_type\":3}",
            "{\"guid_type\":\"RESUME\",\"pages\":{}}",
            "{\"guid_type\":\"RESUME\",\"pageList\":[]}"})
    public void rejectsInvalidJson(String payload) throws IOException, InterruptedException {
        assertThat(this.readError(payload, 400, "INVALID_REQUEST").has("field_errors")).isFalse();
    }

    /** 요청 바인딩과 템플릿 대조 단계에서 발견한 오류를 필드별로 반환한다. */
    @ParameterizedTest
    @CsvSource({
            "RESUME, [], pageList",
            "PORTFOLIO, [], guidType",
            "RESUME, '[{\"page_number\":1,\"blocks\":[{\"block_id\":99}]}]', blockList",
            "RESUME, '[{\"page_number\":1,\"blocks\":[{}]}]', pageList[0].blockList[0].blockId"
    })
    public void rejectsInvalidSettings(String guidType, String pageListJson, String field)
            throws IOException, InterruptedException {
        long templateId = this.insertTemplate("RESUME", GRID_STRUCTURE);
        String title = TITLE_PREFIX + "invalid";
        JsonNode error = this.readError("""
                {"guid_type":"%s","template_id":%d,"title":"%s","pages":%s}
                """.formatted(guidType, templateId, title, pageListJson), 400, "VALIDATION_FAILED");
        assertThat(error.path("field_errors").propertyNames()).contains(field);
        this.assertNoGuideWithTitle(title);
    }

    /** 존재하지 않는 템플릿으로 등록하면 404를 반환하고 가이드를 저장하지 않는다. */
    @Test
    public void rejectsMissingTemplateWithoutCreatingGuide() throws IOException, InterruptedException {
        String title = TITLE_PREFIX + "missing-template";
        long guideCount = this.jdbcTemplate.queryForObject("SELECT count(*) FROM guids", Long.class);
        this.readError("""
                {"guid_type":"RESUME","template_id":%d,"title":"%s",
                 "pages":[{"page_number":1,"blocks":[{"block_id":1}]}]}
                """.formatted(Long.MAX_VALUE, title), 404, "TEMPLATE_NOT_FOUND");
        this.assertNoGuideWithTitle(title);
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM guids", Long.class)).isEqualTo(guideCount);
    }

    /** 존재하지 않는 소재로 등록하면 404를 반환하고 가이드를 저장하지 않는다. */
    @Test
    public void rejectsMissingSourceWithoutCreatingGuide() throws IOException, InterruptedException {
        long templateId = this.insertTemplate("RESUME", GRID_STRUCTURE);
        String title = TITLE_PREFIX + "missing-source";
        this.readError("""
                {"guid_type":"RESUME","template_id":%d,"title":"%s",
                 "pages":[{"page_number":1,"blocks":[{"block_id":1,"materials":{"source_ids":[%d]}}]}]}
                """.formatted(templateId, title, Long.MAX_VALUE), 404, "SOURCE_NOT_FOUND");
        this.assertNoGuideWithTitle(title);
    }

    /**
     * API 검증에 사용할 템플릿을 저장한다.
     *
     * @param type 템플릿 유형
     * @param structure 저장할 구조 JSON
     * @return 템플릿 식별자
     */
    private long insertTemplate(String type, String structure) {
        Long templateId = this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (document_type, title, structure)
                VALUES (?, '등록 검증 템플릿', CAST(? AS jsonb))
                RETURNING template_id
                """, Long.class, type, structure);
        this.templateIdList.add(templateId);
        return templateId;
    }

    /**
     * 등록 성공 응답에서 가이드 식별자를 읽는다.
     *
     * @param payload 등록 요청 JSON
     * @return 등록한 가이드 식별자
     * @throws IOException 요청 전송에 실패한 경우
     * @throws InterruptedException 요청이 중단된 경우
     */
    private long create(String payload) throws IOException, InterruptedException {
        HttpResponse<String> response = this.post(payload);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        JsonNode body = this.jsonMapper.readTree(response.body());
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("error", "error_message", "response");
        assertThat(body.path("error").isNull()).isTrue();
        assertThat(body.path("error_message").isNull()).isTrue();
        assertThat(body.path("response").propertyNames()).containsExactly("guid_id");
        long guidId = body.path("response").path("guid_id").asLong();
        assertThat(guidId).isPositive();
        return guidId;
    }

    /**
     * 등록 실패 응답의 공통 형식과 오류 코드를 확인한다.
     *
     * @param payload 등록 요청 JSON
     * @param status 예상 HTTP 상태
     * @param errorCode 예상 오류 코드
     * @return 오류 응답
     * @throws IOException 요청 전송에 실패한 경우
     * @throws InterruptedException 요청이 중단된 경우
     */
    private JsonNode readError(String payload, int status, String errorCode) throws IOException, InterruptedException {
        HttpResponse<String> response = this.post(payload);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        JsonNode body = this.jsonMapper.readTree(response.body());
        assertThat(body.path("error").asString()).isEqualTo(errorCode);
        assertThat(body.path("error_message").asString()).isNotBlank();
        assertThat(body.path("response").isNull()).isTrue();
        return body;
    }

    /**
     * DB에 저장된 가이드 작성 설정을 읽는다.
     *
     * @param guidId 등록한 가이드 식별자
     * @return DB의 JSONB 값
     */
    private JsonNode readContent(long guidId) {
        return this.jsonMapper.readTree(this.jdbcTemplate.queryForObject(
                "SELECT content::text FROM guids WHERE guid_id = ?", String.class, guidId));
    }

    /**
     * 실패한 등록 요청이 가이드를 남기지 않았는지 확인한다.
     *
     * @param title 요청에 사용한 가이드 제목
     */
    private void assertNoGuideWithTitle(String title) {
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM guids WHERE title = ?", Long.class, title))
                .isZero();
    }

    /**
     * 가이드 등록 HTTP 요청을 보낸다.
     *
     * @param payload JSON 요청 본문
     * @return HTTP 응답
     * @throws IOException 요청 전송에 실패한 경우
     * @throws InterruptedException 요청이 중단된 경우
     */
    private HttpResponse<String> post(String payload) throws IOException, InterruptedException {
        return this.httpClient.send(this.request(GUID_PATH).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload)).build(), HttpResponse.BodyHandlers.ofString());
    }

    /**
     * 통합 테스트 서버에 보낼 요청을 조립한다.
     *
     * @param path 요청 경로
     * @return 제한 시간이 지정된 요청 빌더
     */
    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path)).timeout(Duration.ofSeconds(5));
    }
}

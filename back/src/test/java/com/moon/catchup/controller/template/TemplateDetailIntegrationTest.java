package com.moon.catchup.controller.template;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;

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

/** 실제 HTTP 요청과 DB를 사용해 템플릿 상세 조회 계약을 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class TemplateDetailIntegrationTest {
    private static final String TEMPLATE_PATH = "/api/templates";
    private static final String TITLE_PREFIX = "template-detail-http-test-";

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;

    private final HttpClient httpClient = HttpClient.newHttpClient();

    /** 상세 테스트가 등록한 템플릿을 정리한다. */
    @AfterEach
    public void deleteFixtures() {
        this.jdbcTemplate.update("DELETE FROM templates WHERE title LIKE ?", TITLE_PREFIX + "%");
    }

    /**
     * 그리드형 문서의 저장된 방향과 블록 배치를 등록과 같은 JSON 키로 반환한다.
     *
     * @param documentType 조회할 그리드형 문서 유형
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @ParameterizedTest
    @ValueSource(strings = {"RESUME", "PORTFOLIO", "CAREER_DESCRIPTION"})
    public void returnsGridTemplate(String documentType) throws IOException, InterruptedException {
        String structure = """
                {"pages":[
                  {"orientation":"LANDSCAPE","blocks":[
                    {"id":3,"type":"TEXT","title":"경력",
                     "placement":{"row":2,"column":4,"column_span":6,"row_span":2}}]},
                  {"orientation":"PORTRAIT","blocks":[
                    {"id":1,"type":"IMAGE_PLACEHOLDER","title":"사진",
                     "placement":{"row":1,"column":1,"column_span":3,"row_span":1}}]}
                ]}
                """;

        assertThat(this.registerAndReadStructure(documentType, structure))
                .isEqualTo(this.jsonMapper.readTree(structure));
    }

    /**
     * 문단형 상세 조회가 문항과 문단의 순서를 보존한다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void returnsParagraphTemplate() throws IOException, InterruptedException {
        String structure = """
                {"pages":[{"heading_id":17,"paragraph_ids":[1,2,3]},{"heading_id":9,"paragraph_ids":[1]}]}
                """;

        assertThat(this.registerAndReadStructure("COVER_LETTER", structure))
                .isEqualTo(this.jsonMapper.readTree(structure));
    }

    /**
     * 행 범위 도입 전 저장한 블록에 기본값 한 행을 적용한다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void readsGridTemplateStoredBeforeRowSpan() throws IOException, InterruptedException {
        Long templateId = this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (document_type, title, structure) VALUES ('RESUME', ?, '{
                  "pages":[{"orientation":"PORTRAIT","blocks":[
                    {"id":1,"type":"TEXT","placement":{"row":1,"column":1,"columnSpan":3}}]}]
                }'::jsonb)
                RETURNING template_id
                """, Long.class, TITLE_PREFIX + "legacy");
        HttpResponse<String> response = this.send(this.request(TEMPLATE_PATH + "/" + templateId).GET().build());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode block = this.jsonMapper.readTree(response.body()).at("/response/structure/pages/0/blocks/0");
        assertThat(block.path("title").isNull()).isTrue();
        assertThat(block.path("placement").path("row_span").intValue()).isEqualTo(1);
    }

    /**
     * 저장 데이터의 블록 목록 타입이 다르면 공통 서버 오류를 반환한다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void rejectsIncompatibleStoredStructureType() throws IOException, InterruptedException {
        Long templateId = this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (document_type, title, structure) VALUES ('RESUME', ?, '{
                  "pages":[{"orientation":"PORTRAIT","blocks":{}}]
                }'::jsonb)
                RETURNING template_id
                """, Long.class, TITLE_PREFIX + "invalid-block-list");

        this.assertError(templateId.toString(), 500, "INTERNAL_ERROR");
    }

    /**
     * 없는 식별자와 변환할 수 없는 식별자의 오류 상태를 확인한다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void returnsCommonErrors() throws IOException, InterruptedException {
        this.assertError(Long.toString(Long.MAX_VALUE), 404, "TEMPLATE_NOT_FOUND");
        this.assertError("invalid", 400, "INVALID_REQUEST");
        this.assertError("9223372036854775808", 400, "INVALID_REQUEST");
    }

    /**
     * OpenAPI에 상세 응답의 문서 유형별 구조와 오류가 있는지 확인한다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void documentsPolymorphicDetailResponse() throws IOException, InterruptedException {
        HttpResponse<String> response = this.send(this.request("/v3/api-docs").GET().build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode document = this.jsonMapper.readTree(response.body());
        JsonNode responses = document.path("paths").path(TEMPLATE_PATH + "/{templateId}")
                .path("get").path("responses");
        assertThat(responses.path("400").path("description").asString()).contains("INVALID_REQUEST");
        assertThat(responses.path("404").path("description").asString()).contains("TEMPLATE_NOT_FOUND");
        assertThat(responses.path("200").at("/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/TemplateDetailEnvelope");

        JsonNode schemas = document.at("/components/schemas");
        JsonNode detail = schemas.path("TemplateResponse");
        assertThat(schemas.path("TemplateDetailEnvelope").at("/properties/response/$ref").asString())
                .isEqualTo("#/components/schemas/TemplateResponse");
        assertThat(detail.at("/discriminator/propertyName").asString()).isEqualTo("document_type");
        assertThat(detail.path("oneOf").valueStream().map(schema -> schema.path("$ref").asString()))
                .containsExactlyInAnyOrder("#/components/schemas/GridTemplateResponse",
                        "#/components/schemas/ParagraphTemplateResponse");
        JsonNode mapping = detail.at("/discriminator/mapping");
        assertThat(mapping.propertyNames()).containsExactlyInAnyOrder(
                "RESUME", "PORTFOLIO", "CAREER_DESCRIPTION", "COVER_LETTER");
        assertThat(mapping.path("RESUME").asString()).isEqualTo("#/components/schemas/GridTemplateResponse");
        assertThat(mapping.path("COVER_LETTER").asString()).isEqualTo("#/components/schemas/ParagraphTemplateResponse");
        assertThat(schemas.path("GridTemplateResponsePlacement").path("properties").propertyNames())
                .containsExactlyInAnyOrder("row", "column", "column_span", "row_span");
        assertThat(schemas.path("ParagraphTemplateResponsePage").path("properties").propertyNames())
                .containsExactlyInAnyOrder("heading_id", "paragraph_ids");
    }

    /**
     * 등록 API로 저장한 템플릿을 상세 조회하고 공통 필드를 확인한다.
     *
     * @param documentType 등록할 문서 유형
     * @param structure 등록할 편집 구조 JSON
     * @return 응답의 편집 구조
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    private JsonNode registerAndReadStructure(String documentType, String structure)
            throws IOException, InterruptedException {
        String title = TITLE_PREFIX + documentType;
        HttpResponse<String> registration = this.send(this.request(TEMPLATE_PATH)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"document_type":"%s","title":"%s","structure":%s}
                        """.formatted(documentType, title, structure)))
                .build());
        assertThat(registration.statusCode()).as(registration.body()).isEqualTo(201);
        long templateId = this.jsonMapper.readTree(registration.body()).at("/response/template_id").longValue();
        HttpResponse<String> response = this.send(this.request(TEMPLATE_PATH + "/" + templateId).GET().build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);

        JsonNode body = this.jsonMapper.readTree(response.body());
        assertThat(body.path("error").isNull()).isTrue();
        assertThat(body.path("error_message").isNull()).isTrue();
        JsonNode detail = body.path("response");
        assertThat(detail.propertyNames()).containsExactlyInAnyOrder(
                "template_id", "title", "document_type", "created_at", "structure");
        assertThat(detail.path("template_id").longValue()).isEqualTo(templateId);
        assertThat(detail.path("title").asString()).isEqualTo(title);
        assertThat(detail.path("document_type").asString()).isEqualTo(documentType);
        assertThat(Instant.parse(detail.path("created_at").asString())).isNotNull();
        assertThat(detail.path("structure").isObject()).isTrue();
        return detail.path("structure");
    }

    /**
     * 상세 요청의 오류 상태와 공통 응답을 확인한다.
     *
     * @param templateId 상세 경로에 넣을 식별자
     * @param status 기대하는 HTTP 상태
     * @param error 기대하는 오류 코드
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    private void assertError(String templateId, int status, String error) throws IOException, InterruptedException {
        HttpResponse<String> response = this.send(this.request(TEMPLATE_PATH + "/" + templateId).GET().build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        JsonNode body = this.jsonMapper.readTree(response.body());
        assertThat(body.path("error").asString()).isEqualTo(error);
        assertThat(body.path("response").isNull()).isTrue();
        assertThat(body.has("field_errors")).isFalse();
    }

    /**
     * 테스트 서버의 HTTP 요청을 준비한다.
     *
     * @param path 요청 경로
     * @return 요청 빌더
     */
    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + this.port + path))
                .timeout(Duration.ofSeconds(10));
    }

    /**
     * 요청을 보내고 응답 본문을 문자열로 읽는다.
     *
     * @param request 테스트 서버로 보낼 요청
     * @return 서버 응답
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return this.httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    }
}

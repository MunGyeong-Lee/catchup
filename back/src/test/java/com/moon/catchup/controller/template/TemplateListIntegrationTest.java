package com.moon.catchup.controller.template;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;

import com.moon.catchup.domain.template.TemplateDocumentType;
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

/** 실제 HTTP 요청과 PostgreSQL로 템플릿 목록과 OpenAPI 계약을 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class TemplateListIntegrationTest {
    private static final String TEMPLATE_PATH = "/api/templates";
    private static final String TITLE_PREFIX = "template-list-http-test-";

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;

    private final HttpClient httpClient = HttpClient.newHttpClient();

    /** 목록 테스트에서 생성한 템플릿을 정리한다. */
    @AfterEach
    public void deleteFixtures() {
        this.jdbcTemplate.update("DELETE FROM templates WHERE title LIKE ?", TITLE_PREFIX + "%");
    }

    /** 기본 페이지에 요약 필드가 최근 등록순으로 표시되고 다음 페이지에서도 동률 순서가 유지된다. */
    @Test
    public void returnsSummaryFieldsAndRegistrationOrderAcrossPages() throws IOException, InterruptedException {
        String olderTime = "2026-11-20T10:00:00Z";
        String newerTime = "2026-11-21T10:00:00Z";
        long lowerId = this.insertTemplate("same-time-first", TemplateDocumentType.RESUME, newerTime);
        long higherId = this.insertTemplate("same-time-second", TemplateDocumentType.PORTFOLIO, newerTime);
        long olderId = this.insertTemplate("older", TemplateDocumentType.COVER_LETTER, olderTime);

        JsonNode defaultPage = this.readPage("");
        assertPage(defaultPage, 1, 20, 1, 3, higherId, lowerId, olderId);
        JsonNode firstItem = defaultPage.path("items").get(0);
        assertThat(firstItem.propertyNames())
                .containsExactlyInAnyOrder("template_id", "title", "document_type", "created_at");
        assertThat(firstItem.path("title").asString()).isEqualTo(TITLE_PREFIX + "same-time-second");
        assertThat(firstItem.path("document_type").asString()).isEqualTo("PORTFOLIO");
        assertThat(firstItem.path("created_at").asString()).isEqualTo(newerTime);

        assertPage(this.readPage("?page_size=1"), 1, 1, 3, 3, higherId);
        assertPage(this.readPage("?page_number=2&page_size=1"), 2, 1, 3, 3, lowerId);
        assertPage(this.readPage("?page_number=3&page_size=1"), 3, 1, 3, 3, olderId);
        assertPage(this.readPage("?page_number=4&page_size=1"), 4, 1, 3, 3);
    }

    /** 저장된 템플릿이 없으면 기본 페이지 정보와 빈 항목 배열을 반환한다. */
    @Test
    public void returnsEmptyPageWhenNoTemplatesExist() throws IOException, InterruptedException {
        assertPage(this.readPage(""), 1, 20, 0, 0);
    }

    /** 허용 범위를 벗어난 페이지 입력을 해당 쿼리 필드의 검증 오류로 반환한다. */
    @ParameterizedTest
    @CsvSource({"page_number=0, page_number", "page_size=0, page_size", "page_size=101, page_size"})
    public void rejectsOutOfRangePageParameters(String query, String field) throws IOException, InterruptedException {
        JsonNode body = this.readError(query, "VALIDATION_FAILED");
        assertThat(body.path("field_errors").propertyNames()).containsExactly(field);
        assertThat(body.path("field_errors").path(field).asString()).isNotBlank();
    }

    /** 정수로 바인딩할 수 없는 페이지 입력을 공통 형식 오류로 반환한다. */
    @ParameterizedTest
    @ValueSource(strings = {"page_number=abc", "page_size=1.5", "page_number=2147483648"})
    public void rejectsNonIntegerPageParameters(String query) throws IOException, InterruptedException {
        JsonNode body = this.readError(query, "INVALID_REQUEST");
        assertThat(body.has("field_errors")).isFalse();
    }

    /** 생성된 OpenAPI의 페이지 제약과 공통 응답 및 목록 항목 스키마를 확인한다. */
    @Test
    public void documentsPageParametersAndResponse() throws IOException, InterruptedException {
        HttpResponse<String> response = this.get("/v3/api-docs");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode document = this.jsonMapper.readTree(response.body());
        JsonNode operation = document.path("paths").path(TEMPLATE_PATH).path("get");
        JsonNode parameters = operation.path("parameters");
        assertThat(parameters.valueStream().map(parameter -> parameter.path("name").asString()))
                .containsExactlyInAnyOrder("page_number", "page_size");
        for (JsonNode parameter : parameters) {
            String name = parameter.path("name").asString();
            JsonNode schema = parameter.path("schema");
            assertThat(parameter.path("in").asString()).isEqualTo("query");
            assertThat(parameter.path("required").asBoolean()).isFalse();
            assertThat(schema.path("type").asString()).isEqualTo("integer");
            assertThat(schema.path("minimum").intValue()).isEqualTo(1);
            assertThat(schema.path("default").intValue()).isEqualTo("page_number".equals(name) ? 1 : 20);
            if ("page_size".equals(name)) {
                assertThat(schema.path("maximum").intValue()).isEqualTo(100);
            }
        }

        JsonNode responses = operation.path("responses");
        assertThat(responses.path("400").path("description").asString())
                .contains("INVALID_REQUEST", "VALIDATION_FAILED");
        JsonNode schema = responses.path("200").path("content").path("application/json").path("schema");
        JsonNode envelope = document.at(schema.path("$ref").asString().substring(1)).path("properties");
        assertThat(envelope.propertyNames()).containsExactlyInAnyOrder("error", "error_message", "response");
        JsonNode page = document.at(envelope.path("response").path("$ref").asString().substring(1)).path("properties");
        assertThat(page.propertyNames()).containsExactlyInAnyOrder(
                "items", "page_number", "page_size", "total_pages", "total_elements");
        JsonNode item = document.at(page.path("items").path("items").path("$ref").asString().substring(1))
                .path("properties");
        assertThat(item.propertyNames()).containsExactlyInAnyOrder("template_id", "title", "document_type", "created_at");
        assertThat(item.path("created_at").path("format").asString()).isEqualTo("date-time");
        assertThat(item.path("document_type").path("enum").valueStream().map(JsonNode::asString))
                .containsExactlyInAnyOrder("RESUME", "PORTFOLIO", "CAREER_DESCRIPTION", "COVER_LETTER");
    }

    /**
     * 등록 시각을 지정해 목록 조회용 템플릿을 저장한다.
     *
     * @param title 테스트용 접두사를 붙일 제목
     * @param documentType 문서 유형
     * @param createdAt 등록 시각
     * @return 생성된 템플릿 식별자
     */
    private long insertTemplate(String title, TemplateDocumentType documentType, String createdAt) {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (title, document_type, structure, created_at)
                VALUES (?, ?, '{"pages":[]}'::jsonb, ?)
                RETURNING template_id
                """, Long.class, TITLE_PREFIX + title, documentType.name(), OffsetDateTime.parse(createdAt));
    }

    /**
     * 공통 정상 응답에서 템플릿 목록 페이지를 읽는다.
     *
     * @param query 물음표를 포함한 쿼리 문자열 또는 빈 문자열
     * @return 목록 페이지
     * @throws IOException 요청 전송에 실패한 경우
     * @throws InterruptedException 요청 대기가 중단된 경우
     */
    private JsonNode readPage(String query) throws IOException, InterruptedException {
        HttpResponse<String> response = this.get(TEMPLATE_PATH + query);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = this.jsonMapper.readTree(response.body());
        assertThat(body.path("error").isNull()).isTrue();
        assertThat(body.path("error_message").isNull()).isTrue();
        assertThat(body.has("field_errors")).isFalse();
        return body.path("response");
    }

    /**
     * 템플릿 목록 요청의 공통 오류 응답을 읽는다.
     *
     * @param query 유효하지 않은 쿼리 문자열
     * @param code 기대하는 오류 코드
     * @return 공통 오류 응답
     * @throws IOException 요청 전송에 실패한 경우
     * @throws InterruptedException 요청 대기가 중단된 경우
     */
    private JsonNode readError(String query, String code) throws IOException, InterruptedException {
        HttpResponse<String> response = this.get(TEMPLATE_PATH + "?" + query);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        JsonNode body = this.jsonMapper.readTree(response.body());
        assertThat(body.path("error").asString()).isEqualTo(code);
        assertThat(body.path("response").isNull()).isTrue();
        return body;
    }

    /**
     * 목록 항목 순서와 페이지 정보를 확인한다.
     *
     * @param page 응답의 페이지
     * @param pageNumber 기대하는 페이지 번호
     * @param pageSize 기대하는 페이지 크기
     * @param totalPages 기대하는 전체 페이지 수
     * @param totalElements 기대하는 전체 템플릿 수
     * @param templateIds 순서대로 기대하는 템플릿 ID
     */
    private static void assertPage(JsonNode page, int pageNumber, int pageSize, int totalPages, long totalElements,
                                   Long... templateIds) {
        assertThat(page.path("page_number").intValue()).isEqualTo(pageNumber);
        assertThat(page.path("page_size").intValue()).isEqualTo(pageSize);
        assertThat(page.path("total_pages").intValue()).isEqualTo(totalPages);
        assertThat(page.path("total_elements").longValue()).isEqualTo(totalElements);
        JsonNode items = page.path("items");
        assertThat(items.isArray()).isTrue();
        assertThat(items.valueStream().map(item -> item.path("template_id").longValue()))
                .containsExactly(templateIds);
    }

    /**
     * 테스트 서버에 GET 요청을 보낸다.
     *
     * @param path 서버 경로와 선택 쿼리 문자열
     * @return HTTP 응답
     * @throws IOException 요청 전송에 실패한 경우
     * @throws InterruptedException 요청 대기가 중단된 경우
     */
    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + this.port + path))
                .timeout(Duration.ofSeconds(10)).GET().build();
        return this.httpClient.send(req, HttpResponse.BodyHandlers.ofString());
    }
}

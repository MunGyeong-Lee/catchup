package com.moon.catchup.controller.template;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import com.moon.catchup.repository.template.TemplateRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 HTTP와 PostgreSQL로 템플릿 삭제와 OpenAPI 계약을 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class TemplateDeleteIntegrationTest {
    private static final String TEMPLATE_PATH = "/api/templates";
    private static final String SUCCESS_BODY = "{\"error\":null,\"error_message\":null,\"response\":null}";

    @LocalServerPort private int port;
    @Autowired private TemplateRepository templateRepository;
    @Autowired private JsonMapper jsonMapper;

    private final List<Long> templateIdList = new ArrayList<>();
    private final HttpClient httpClient = HttpClient.newHttpClient();

    /** 등록한 식별자의 템플릿만 정리한다. */
    @AfterEach
    public void deleteFixtures() {
        this.templateRepository.deleteAllById(this.templateIdList);
    }

    /**
     * 삭제한 대상은 상세와 목록에서 사라지고 다른 템플릿은 남는다.
     *
     * @throws IOException 요청 전송에 실패한 경우
     * @throws InterruptedException 응답 대기가 중단된 경우
     */
    @Test
    public void deletesOnlyRequestedTemplateFromDetailAndList() throws IOException, InterruptedException {
        long keptTemplateId = this.register("유지할 템플릿");
        long deletedTemplateId = this.register("삭제할 템플릿");
        String deletedPath = TEMPLATE_PATH + "/" + deletedTemplateId;
        String keptPath = TEMPLATE_PATH + "/" + keptTemplateId;

        assertThat(this.readListIds()).contains(deletedTemplateId, keptTemplateId);
        JsonNode before = this.readSuccess(this.send(this.request(keptPath).GET().build()), 200);

        HttpResponse<String> response = this.send(this.request(deletedPath).DELETE().build());

        assertThat(this.readSuccess(response, 200)).isEqualTo(this.jsonMapper.readTree(SUCCESS_BODY));
        this.assertError(this.send(this.request(deletedPath).GET().build()), 404, "TEMPLATE_NOT_FOUND");
        assertThat(this.readListIds()).contains(keptTemplateId).doesNotContain(deletedTemplateId);
        assertThat(this.readSuccess(this.send(this.request(keptPath).GET().build()), 200)).isEqualTo(before);
        this.assertError(this.send(this.request(deletedPath).DELETE().build()), 404, "TEMPLATE_NOT_FOUND");
    }

    /**
     * 없는 템플릿은 404로, 숫자 식별자로 읽을 수 없는 경로는 400으로 응답한다.
     *
     * @throws IOException 요청 전송에 실패한 경우
     * @throws InterruptedException 응답 대기가 중단된 경우
     */
    @Test
    public void rejectsMissingAndMalformedIdentifiers() throws IOException, InterruptedException {
        this.assertError(this.send(this.request(TEMPLATE_PATH + "/" + Long.MAX_VALUE).DELETE().build()),
                404, "TEMPLATE_NOT_FOUND");
        this.assertError(this.send(this.request(TEMPLATE_PATH + "/invalid").DELETE().build()),
                400, "INVALID_REQUEST");
        this.assertError(this.send(this.request(TEMPLATE_PATH + "/9223372036854775808").DELETE().build()),
                400, "INVALID_REQUEST");
    }

    /**
     * 실제 OpenAPI에서 삭제 경로의 식별자와 성공·오류 응답을 확인한다.
     *
     * @throws IOException 요청 전송에 실패한 경우
     * @throws InterruptedException 응답 대기가 중단된 경우
     */
    @Test
    public void documentsDeletePathAndResponses() throws IOException, InterruptedException {
        HttpResponse<String> response = this.send(this.request("/v3/api-docs").GET().build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode operation = this.jsonMapper.readTree(response.body()).path("paths")
                .path(TEMPLATE_PATH + "/{templateId}").path("delete");

        assertThat(operation.path("operationId").asString()).isEqualTo("deleteTemplate");
        assertThat(operation.has("requestBody")).isFalse();
        JsonNode parameters = operation.path("parameters");
        assertThat(parameters.size()).isEqualTo(2);
        assertThat(parameters.at("/1/name").asString()).isEqualTo("X-Catchup-Request");
        assertThat(parameters.at("/1/required").asBoolean()).isTrue();
        JsonNode identifier = parameters.get(0);
        assertThat(identifier.path("name").asString()).isEqualTo("templateId");
        assertThat(identifier.path("in").asString()).isEqualTo("path");
        assertThat(identifier.path("required").asBoolean()).isTrue();
        assertThat(identifier.at("/schema/format").asString()).isEqualTo("int64");

        JsonNode responses = operation.path("responses");
        assertThat(responses.at("/200/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/ResponseVo");
        assertThat(responses.at("/200/content/application~1json/examples/SUCCESS/value"))
                .isEqualTo(this.jsonMapper.readTree(SUCCESS_BODY));
        assertThat(responses.at("/400/description").asString()).contains("INVALID_REQUEST");
        assertThat(responses.at("/404/description").asString()).contains("TEMPLATE_NOT_FOUND");
    }

    /**
     * 등록 API로 삭제 검증에 사용할 템플릿을 준비한다.
     *
     * @param title 등록할 템플릿 제목
     * @return 등록한 템플릿 식별자
     * @throws IOException 요청 전송에 실패한 경우
     * @throws InterruptedException 응답 대기가 중단된 경우
     */
    private long register(String title) throws IOException, InterruptedException {
        HttpResponse<String> response = this.send(this.request(TEMPLATE_PATH).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"document_type":"COVER_LETTER","title":"%s",
                         "structure":{"pages":[{"heading_id":1,"paragraph_ids":[1]}]}}
                        """.formatted(title)))
                .build());
        long templateId = this.readSuccess(response, 201).at("/response/template_id").longValue();
        assertThat(templateId).isPositive();
        this.templateIdList.add(templateId);
        return templateId;
    }

    /**
     * 템플릿 목록의 첫 페이지에서 식별자들을 읽는다.
     *
     * @return 목록에 표시된 템플릿 식별자
     * @throws IOException 요청 전송에 실패한 경우
     * @throws InterruptedException 응답 대기가 중단된 경우
     */
    private List<Long> readListIds() throws IOException, InterruptedException {
        HttpResponse<String> response = this.send(this.request(TEMPLATE_PATH + "?page_size=100").GET().build());
        return this.readSuccess(response, 200).at("/response/items")
                .valueStream().map(item -> item.path("template_id").longValue()).toList();
    }

    /**
     * 정상 상태와 공통 응답을 확인한다.
     *
     * @param response 검사할 응답
     * @param status 기대하는 HTTP 상태
     * @return 응답의 JSON 본문
     */
    private JsonNode readSuccess(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        JsonNode body = this.jsonMapper.readTree(response.body());
        assertThat(body.path("error").isNull()).isTrue();
        return body;
    }

    /**
     * 오류 상태와 필드 오류가 없는 공통 응답을 확인한다.
     *
     * @param response 검사할 응답
     * @param status 기대하는 HTTP 상태
     * @param error 기대하는 오류 코드
     */
    private void assertError(HttpResponse<String> response, int status, String error) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        JsonNode body = this.jsonMapper.readTree(response.body());
        assertThat(body.path("error").asString()).isEqualTo(error);
        assertThat(body.path("error_message").asString()).isNotBlank();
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
     * 요청을 보내고 서버 응답을 문자열 본문으로 읽는다.
     *
     * @param request 전송할 HTTP 요청
     * @return 서버 응답
     * @throws IOException 요청 전송에 실패한 경우
     * @throws InterruptedException 응답 대기가 중단된 경우
     */
    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return this.httpClient.send(request, HttpResponse.BodyHandlers.ofString());
    }
}

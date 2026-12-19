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

/** 실제 HTTP 수정과 상세 조회로 템플릿 교체 및 OpenAPI 계약을 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class TemplateUpdateIntegrationTest {
    private static final String TEMPLATE_PATH = "/api/templates";
    private static final String GRID_STRUCTURE = """
            {"pages":[{"orientation":"LANDSCAPE","blocks":[
              {"id":7,"type":"TEXT","title":"경력","placement":{"row":2,"column":4,"column_span":8,"row_span":2}},
              {"id":3,"type":"IMAGE_PLACEHOLDER","title":null,"placement":{"row":1,"column":1,"column_span":3,"row_span":1}}
            ]}]}
            """;
    private static final String PARAGRAPH_STRUCTURE = """
            {"pages":[{"heading_id":8,"paragraph_ids":[1,2,3]},{"heading_id":3,"paragraph_ids":[1,2]}]}
            """;

    @LocalServerPort private int port;
    @Autowired private TemplateRepository templateRepository;
    @Autowired private JsonMapper jsonMapper;

    private final List<Long> templateIdList = new ArrayList<>();
    private final HttpClient httpClient = HttpClient.newHttpClient();

    /** 제목이 바뀌어도 테스트가 만든 식별자의 템플릿만 정리한다. */
    @AfterEach
    public void deleteFixtures() {
        this.templateRepository.deleteAllById(this.templateIdList);
    }

    /**
     * 그리드형 제목과 구조를 교체하며 식별자, 문서 유형과 등록 시각을 유지한다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void replacesGridTemplateAndReadsUpdatedDetail() throws IOException, InterruptedException {
        long templateId = this.register("RESUME", GRID_STRUCTURE);
        JsonNode before = this.getDetail(templateId);
        String replacement = """
                {"pages":[{"blocks":[{"id":9,"type":"IMAGE_PLACEHOLDER",
                    "placement":{"row":3,"column":2,"column_span":4}}]}]}
                """;

        this.assertSuccess(this.put(Long.toString(templateId), payload("RESUME", "  새 이력서 제목  ", replacement)));

        JsonNode after = this.getDetail(templateId);
        assertMetadata(after, before);
        assertThat(after.path("title").asString()).isEqualTo("새 이력서 제목");
        assertThat(after.path("structure")).isEqualTo(this.jsonMapper.readTree("""
                {"pages":[{"orientation":"PORTRAIT","blocks":[{"id":9,"type":"IMAGE_PLACEHOLDER","title":null,
                    "placement":{"row":3,"column":2,"column_span":4,"row_span":1}}]}]}
                """));
    }

    /**
     * 겹친 블록의 표시 순서, 카드 항목, 작성 영역 연결과 서식을 등록·수정·재조회한다.
     * @throws IOException 전송 실패 시
     * @throws InterruptedException 응답 대기가 중단된 경우
     */
    @Test
    public void roundTripsFreeformDesignAndRejectsInvalidReplacements() throws IOException, InterruptedException {
        String design = """
                {"margins":{"top":15,"right":12,"bottom":18,"left":10},
                 "background":{"color":"#ffffff","opacity":0.5},
                 "commonStyle":{"heading":{"size":18,"color":"#102030"}},
                 "blocks":{"7":{"x":3.5,"y":10,"width":100,"height":50,"zIndex":1,"mode":"AI",
                   "style":{"padding":{"left":3},"borders":{"top":{"style":"DOUBLE","width":1,"color":"#000000"}}},
                   "content":[{"id":"card","type":"METRIC_CARD","areaId":"area",
                               "items":[{"label":"성과","value":"42%"}]}]},
                   "3":{"x":15,"y":10,"width":60,"height":40,"zIndex":0,"mode":"MANUAL","content":[]}}}
                """;
        String structure = GRID_STRUCTURE.replace("\"blocks\":[", "\"design\":" + design + ",\"blocks\":[");
        long templateId = this.register("PORTFOLIO", structure);
        String path = "/structure/pages/0/design";
        assertThat(this.getDetail(templateId).at(path)).isEqualTo(this.jsonMapper.readTree(design));
        String changed = structure.replace("42%", "50%").replace("3.5", "12.5");
        this.assertSuccess(this.put(Long.toString(templateId), payload("PORTFOLIO", "수정", changed)));
        JsonNode saved = this.getDetail(templateId);
        assertThat(saved.at(path)).isEqualTo(this.jsonMapper.readTree(changed).at("/pages/0/design"));
        for (String invalid : List.of(changed.replace("12.5", "270"), changed.replace("\"7\":", "\"8\":"),
                changed.replace("DOUBLE", "BAD"), changed.replace("\"opacity\":0.5", "\"opacity\":1.2"),
                changed.replace("\"areaId\"", "\"html\""), changed.replace("\"width\":100", "\"width\":0"))) {
            JsonNode error = this.readError(this.put(Long.toString(templateId),
                    payload("PORTFOLIO", "거부", invalid)), 400, "VALIDATION_FAILED");
            assertThat(error.at("/field_errors/design").asString()).isNotBlank();
        }
        assertThat(this.getDetail(templateId)).isEqualTo(saved);
    }

    /**
     * 문단형 제목과 전체 구조를 교체하고 문항과 문단의 입력 순서를 조회한다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void replacesParagraphTemplateAndReadsUpdatedDetail() throws IOException, InterruptedException {
        long templateId = this.register("COVER_LETTER", "{\"pages\":[{\"heading_id\":1,\"paragraph_ids\":[1]}]}");
        JsonNode before = this.getDetail(templateId);

        this.assertSuccess(this.put(Long.toString(templateId), payload("COVER_LETTER", "새 문단형 제목", PARAGRAPH_STRUCTURE)));

        JsonNode after = this.getDetail(templateId);
        assertMetadata(after, before);
        assertThat(after.path("title").asString()).isEqualTo("새 문단형 제목");
        assertThat(after.path("structure")).isEqualTo(this.jsonMapper.readTree(PARAGRAPH_STRUCTURE));
    }

    /**
     * 편집 배치가 같은 다른 문서 유형으로 변경하는 요청을 거절하고 저장값을 유지한다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void rejectsDifferentDocumentType() throws IOException, InterruptedException {
        long templateId = this.register("RESUME", GRID_STRUCTURE);
        JsonNode before = this.getDetail(templateId);

        JsonNode error = this.readError(this.put(Long.toString(templateId),
                payload("PORTFOLIO", "바뀌면 안 되는 제목", GRID_STRUCTURE)), 400, "VALIDATION_FAILED");

        assertThat(error.path("field_errors").propertyNames()).containsExactly("documentType");
        assertThat(this.getDetail(templateId)).isEqualTo(before);
    }

    /**
     * 읽을 수 없는 JSON과 미정의 필드, 다른 구조 유형을 바인딩 단계에서 거절한다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void rejectsMalformedUnknownAndIncompatibleInputs() throws IOException, InterruptedException {
        long templateId = this.register("RESUME", GRID_STRUCTURE);
        JsonNode before = this.getDetail(templateId);
        String valid = payload("RESUME", "바뀌면 안 되는 제목", GRID_STRUCTURE);
        List<String> inputList = List.of("{", valid.replace("\"column_span\"", "\"columnSpan\""),
                valid.replace("\"id\":7", "\"tips\":true,\"id\":7"),
                payload("RESUME", "바뀌면 안 되는 제목", PARAGRAPH_STRUCTURE));

        for (String input : inputList) {
            JsonNode error = this.readError(this.put(Long.toString(templateId), input), 400, "INVALID_REQUEST");
            assertThat(error.has("field_errors")).isFalse();
        }
        assertThat(this.getDetail(templateId)).isEqualTo(before);
    }

    /**
     * 수정에 필요한 값이 없으면 최상위 필드와 중첩 배치의 검증 오류를 반환한다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void rejectsMissingAndNullRequiredValues() throws IOException, InterruptedException {
        long templateId = this.register("RESUME", GRID_STRUCTURE);
        JsonNode before = this.getDetail(templateId);

        JsonNode missing = this.readError(this.put(Long.toString(templateId), "{}"), 400, "VALIDATION_FAILED");
        assertThat(missing.path("field_errors").propertyNames()).containsExactlyInAnyOrder(
                "documentType", "title", "structure");
        JsonNode nested = this.readError(this.put(Long.toString(templateId),
                payload("RESUME", " ", GRID_STRUCTURE.replace("\"column_span\":8", "\"column_span\":null"))),
                400, "VALIDATION_FAILED");
        assertThat(nested.path("field_errors").propertyNames()).containsExactlyInAnyOrder(
                "title", "structure.pages[0].blocks[0].placement.columnSpan");
        assertThat(this.getDetail(templateId)).isEqualTo(before);
    }

    /**
     * 문단 순서 규칙을 위반하면 새 제목과 구조를 모두 저장하지 않는다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void leavesStoredDataUntouchedWhenStructureValidationFails() throws IOException, InterruptedException {
        long templateId = this.register("COVER_LETTER", PARAGRAPH_STRUCTURE);
        JsonNode before = this.getDetail(templateId);
        String invalid = PARAGRAPH_STRUCTURE.replace("[1,2,3]", "[1,3]");

        JsonNode error = this.readError(this.put(Long.toString(templateId),
                payload("COVER_LETTER", "바뀌면 안 되는 제목", invalid)), 400, "VALIDATION_FAILED");

        assertThat(error.path("field_errors").propertyNames()).containsExactly("paragraphIds");
        assertThat(this.getDetail(templateId)).isEqualTo(before);
    }

    /**
     * 없는 식별자는 404, 해석할 수 없는 식별자는 400으로 응답한다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void returnsNotFoundAndInvalidIdentifierErrors() throws IOException, InterruptedException {
        String update = payload("RESUME", "새 제목", GRID_STRUCTURE);

        assertThat(this.readError(this.put(Long.toString(Long.MAX_VALUE), update), 404, "TEMPLATE_NOT_FOUND")
                .has("field_errors")).isFalse();
        assertThat(this.readError(this.put("invalid", update), 400, "INVALID_REQUEST")
                .has("field_errors")).isFalse();
    }

    /**
     * 실제 OpenAPI 문서에 문서 유형별 수정 스키마와 공통 응답이 노출된다.
     *
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    @Test
    public void documentsPolymorphicUpdateRequestAndResponses() throws IOException, InterruptedException {
        HttpResponse<String> response = this.send(this.request("/v3/api-docs").GET().build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode document = this.jsonMapper.readTree(response.body());
        JsonNode operation = document.path("paths").path(TEMPLATE_PATH + "/{templateId}").path("put");
        assertThat(operation.path("operationId").asString()).isEqualTo("updateTemplate");
        assertThat(operation.path("requestBody").path("required").asBoolean()).isTrue();
        assertThat(operation.at("/requestBody/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/TemplateUpdateRequest");

        JsonNode schemas = document.at("/components/schemas");
        for (String schema : List.of("GridTemplatePageRequest", "GridTemplatePageUpdateRequest",
                "GridTemplateResponsePage")) {
            assertThat(schemas.path(schema).path("properties").has("design")).as(schema).isTrue();
        }
        JsonNode update = schemas.path("TemplateUpdateRequest");
        assertThat(update.at("/discriminator/propertyName").asString()).isEqualTo("document_type");
        assertThat(update.path("oneOf").valueStream().map(schema -> schema.path("$ref").asString()))
                .containsExactlyInAnyOrder("#/components/schemas/GridTemplateUpdateRequest",
                        "#/components/schemas/ParagraphTemplateUpdateRequest");
        JsonNode mapping = update.at("/discriminator/mapping");
        for (String documentType : List.of("RESUME", "PORTFOLIO", "CAREER_DESCRIPTION")) {
            assertThat(mapping.path(documentType).asString()).isEqualTo("#/components/schemas/GridTemplateUpdateRequest");
        }
        assertThat(mapping.path("COVER_LETTER").asString()).isEqualTo("#/components/schemas/ParagraphTemplateUpdateRequest");
        assertThat(schemas.path("GridTemplateBlockPlacementUpdateRequest").path("properties").propertyNames())
                .containsExactlyInAnyOrder("row", "column", "column_span", "row_span");
        assertThat(schemas.path("ParagraphTemplatePageUpdateRequest").path("properties").propertyNames())
                .containsExactlyInAnyOrder("heading_id", "paragraph_ids");

        JsonNode responses = operation.path("responses");
        assertThat(responses.at("/200/content/application~1json/schema/$ref").asString())
                .isEqualTo("#/components/schemas/ResponseVo");
        assertThat(responses.at("/200/content/application~1json/examples/SUCCESS/value"))
                .isEqualTo(this.jsonMapper.readTree("{\"error\":null,\"error_message\":null,\"response\":null}"));
        assertThat(responses.at("/400/description").asString()).contains("INVALID_REQUEST", "VALIDATION_FAILED");
        assertThat(responses.at("/404/description").asString()).contains("TEMPLATE_NOT_FOUND");
    }

    /**
     * 등록 API로 수정할 템플릿을 준비한다.
     *
     * @param documentType 등록할 문서 유형
     * @param structure 등록할 편집 구조 JSON
     * @return 등록한 템플릿 식별자
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    private long register(String documentType, String structure) throws IOException, InterruptedException {
        HttpResponse<String> response = this.send(this.request(TEMPLATE_PATH).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload(documentType, "수정 전 제목", structure))).build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        long templateId = this.jsonMapper.readTree(response.body()).at("/response/template_id").longValue();
        assertThat(templateId).isPositive();
        this.templateIdList.add(templateId);
        return templateId;
    }

    /**
     * 상세 조회 응답에서 저장값을 읽는다.
     *
     * @param templateId 조회할 템플릿 식별자
     * @return 조회한 템플릿 JSON
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    private JsonNode getDetail(long templateId) throws IOException, InterruptedException {
        HttpResponse<String> response = this.send(this.request(TEMPLATE_PATH + "/" + templateId).GET().build());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode detail = this.jsonMapper.readTree(response.body()).path("response");
        assertThat(detail.path("template_id").longValue()).isEqualTo(templateId);
        return detail;
    }

    /**
     * 수정 응답의 상태와 오류 코드를 확인한다.
     *
     * @param response 검증할 응답
     * @param status 기대하는 HTTP 상태
     * @param error 기대하는 오류 코드
     * @return 검증한 오류 JSON
     */
    private JsonNode readError(HttpResponse<String> response, int status, String error) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        JsonNode body = this.jsonMapper.readTree(response.body());
        assertThat(body.path("error").asString()).isEqualTo(error);
        assertThat(body.path("response").isNull()).isTrue();
        return body;
    }

    /**
     * 정상 수정의 공통 응답이 데이터 없이 반환되는지 확인한다.
     *
     * @param response 검증할 응답
     */
    private void assertSuccess(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(this.jsonMapper.readTree(response.body()))
                .isEqualTo(this.jsonMapper.readTree("{\"error\":null,\"error_message\":null,\"response\":null}"));
    }

    /**
     * 수정 전후에 식별자, 문서 유형과 등록 시각이 같은지 확인한다.
     *
     * @param after 수정 이후의 상세 응답
     * @param before 수정 전의 상세 응답
     */
    private static void assertMetadata(JsonNode after, JsonNode before) {
        for (String field : List.of("template_id", "document_type", "created_at")) {
            assertThat(after.path(field)).isEqualTo(before.path(field));
        }
    }

    /**
     * 지정한 식별자로 수정 요청을 보낸다.
     *
     * @param templateId 수정 경로의 식별자
     * @param payload 수정 요청 JSON
     * @return 서버 응답
     * @throws IOException HTTP 요청 전송이 실패한 경우
     * @throws InterruptedException HTTP 응답 대기가 중단된 경우
     */
    private HttpResponse<String> put(String templateId, String payload) throws IOException, InterruptedException {
        return this.send(this.request(TEMPLATE_PATH + "/" + templateId).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(payload)).build());
    }

    /**
     * 등록·수정 요청에 사용할 입력을 구성한다.
     *
     * @param documentType 문서 유형
     * @param title 제목
     * @param structure 편집 구조 JSON
     * @return 요청 본문 JSON
     */
    private static String payload(String documentType, String title, String structure) {
        return """
                {"document_type":"%s","title":"%s","structure":%s}
                """.formatted(documentType, title, structure);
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

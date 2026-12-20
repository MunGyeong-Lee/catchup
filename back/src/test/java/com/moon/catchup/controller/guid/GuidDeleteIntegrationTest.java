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
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 HTTP 서버와 PostgreSQL로 가이드 삭제 계약을 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class GuidDeleteIntegrationTest {
    private static final String DOCUMENT_PATH = "/api/documents";
    private static final String JSON = "application/json";
    private static final String TEMPLATE_STRUCTURE = """
            {"pages":[{"headingId":1,"paragraphIds":[1]}]}
            """;

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;

    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /**
     * 삭제 응답과 후속 상세 조회를 확인하고 DB에서 관련 데이터의 보존을 검증한다.
     *
     * @throws IOException HTTP 요청에 실패한 경우
     * @throws InterruptedException HTTP 요청이 중단된 경우
     */
    @Test
    public void deletesOnlyTargetAndRejectsRepeatedDelete() throws IOException, InterruptedException {
        long templateId = this.jdbcTemplate.queryForObject("""
                INSERT INTO templates (document_type, title, structure)
                VALUES ('COVER_LETTER', '원본 템플릿', CAST(? AS jsonb))
                RETURNING template_id
                """, Long.class, TEMPLATE_STRUCTURE);
        long sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources (source_type, name, details)
                VALUES ('OTHER_TEXT', '참조 소스', '{"content":"원본 본문"}')
                RETURNING source_id
                """, Long.class);
        UUID attachmentId = UUID.randomUUID();
        List<Long> guidIdList = new ArrayList<>();
        try {
            this.jdbcTemplate.update("""
                    INSERT INTO attachments (attachment_id, source_id, original_name, content_type, size_bytes, object_key)
                    VALUES (?, ?, 'source.pdf', 'application/pdf', 12, ?)
                    """, attachmentId, sourceId, "test/" + attachmentId);
            long targetId = this.insertGuide(sourceId, "삭제할 가이드");
            guidIdList.add(targetId);
            long keptId = this.insertGuide(sourceId, "보존할 가이드");
            guidIdList.add(keptId);
            String targetPath = DOCUMENT_PATH + "/" + targetId;
            String keptPath = DOCUMENT_PATH + "/" + keptId;
            JsonNode keptDetail = this.read(this.request(keptPath).GET().build(), 200);

            JsonNode deleted = this.read(this.request(targetPath).DELETE().build(), 200);

            assertThat(deleted).isEqualTo(this.jsonMapper.readTree("""
                    {"error":null,"error_message":null,"response":null}
                    """));
            JsonNode operation = this.deleteOperation();
            assertThat(deleted).isEqualTo(this.responseExample(operation, 200));
            JsonNode repeated = this.read(this.request(targetPath).DELETE().build(), 404);
            assertThat(repeated.path("error").asString()).isEqualTo("GUID_NOT_FOUND");
            assertThat(repeated).isEqualTo(this.responseExample(operation, 404));
            assertThat(this.read(this.request(targetPath).GET().build(), 404)).isEqualTo(repeated);
            assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM guids WHERE guid_id = ?",
                    Long.class, targetId)).isZero();
            assertThat(this.read(this.request(keptPath).GET().build(), 200)).isEqualTo(keptDetail);
            assertThat(this.jdbcTemplate.queryForObject("SELECT title FROM templates WHERE template_id = ?",
                    String.class, templateId)).isEqualTo("원본 템플릿");
            assertThat(this.jdbcTemplate.queryForObject("SELECT name FROM sources WHERE source_id = ?",
                    String.class, sourceId)).isEqualTo("참조 소스");
            assertThat(this.jdbcTemplate.queryForObject("SELECT source_id FROM attachments WHERE attachment_id = ?",
                    Long.class, attachmentId)).isEqualTo(sourceId);
        } finally {
            for (long guidId : guidIdList) {
                this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", guidId);
            }
            this.jdbcTemplate.update("DELETE FROM attachments WHERE attachment_id = ?", attachmentId);
            this.jdbcTemplate.update("DELETE FROM sources WHERE source_id = ?", sourceId);
            this.jdbcTemplate.update("DELETE FROM templates WHERE template_id = ?", templateId);
        }
    }

    /** 실행 중인 작업은 삭제를 막고 종료한 작업은 마지막 제목과 초안을 유지한다. */
    @Test
    public void protectsActiveJobThenKeepsDraftAndLatestTitle() throws IOException, InterruptedException {
        long id = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids(guid_type, title, status, content)
                VALUES ('RESUME', '마지막 제목', 'DRAFT', '{}') RETURNING guid_id
                """, Long.class);
        UUID jobId = UUID.randomUUID();
        try {
            this.jdbcTemplate.update("""
                    INSERT INTO generation_jobs(job_id, guid_id, guid_title, requester_id, connection_id,
                        requested_document_updated_at, input_snapshot, target_key, status, revision)
                    VALUES (?, ?, '원래 제목', ?, ?, now(), '{}', '["1:block:2"]', 'RUNNING', 0)
                    """, jobId, id, UUID.randomUUID(), UUID.randomUUID());
            String path = DOCUMENT_PATH + "/" + id;
            JsonNode conflict = this.read(this.request(path).DELETE().build(), 409);
            assertThat(conflict.get("error").asString()).isEqualTo("GUID_GENERATION_ACTIVE");
            assertThat(conflict.get("error_message").asString()).contains("작업이 끝난 후");
            this.jdbcTemplate.update("""
                    UPDATE generation_jobs SET status = 'SUCCEEDED', application_status = 'EDIT_CONFLICT',
                        draft_contents = '["보존할 초안"]' WHERE job_id = ?
                    """, jobId);
            this.read(this.request(path).DELETE().build(), 200);
            assertThat(this.jdbcTemplate.queryForObject("""
                    SELECT guid_id IS NULL AND guid_title = '마지막 제목'
                        AND draft_contents = '["보존할 초안"]' AND application_status = 'EDIT_CONFLICT'
                    FROM generation_jobs WHERE job_id = ?
                    """, Boolean.class, jobId)).isTrue();
        } finally {
            this.jdbcTemplate.update("DELETE FROM generation_jobs WHERE job_id = ?", jobId);
            this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", id);
        }
    }

    /**
     * 잘못된 경로 값과 처음부터 없는 대상에 대해 문서화된 오류 응답을 반환하는지 확인한다.
     *
     * @param pathValue 삭제 경로에 전달할 식별자 값
     * @param expectedStatus 예상 HTTP 상태
     * @param errorCode 예상 업무 오류 코드
     * @throws IOException HTTP 요청에 실패한 경우
     * @throws InterruptedException HTTP 요청이 중단된 경우
     */
    @ParameterizedTest
    @CsvSource({"invalid,400,INVALID_REQUEST", "9223372036854775808,400,INVALID_REQUEST",
            "9223372036854775807,404,GUID_NOT_FOUND"})
    public void returnsDocumentedErrors(String pathValue, int expectedStatus, String errorCode)
            throws IOException, InterruptedException {
        JsonNode response = this.read(this.request(DOCUMENT_PATH + "/" + pathValue).DELETE().build(), expectedStatus);

        assertThat(response.path("error").asString()).isEqualTo(errorCode);
        assertThat(response.path("response").isNull()).isTrue();
        assertThat(response).isEqualTo(this.responseExample(this.deleteOperation(), expectedStatus));
    }

    /**
     * 기존 상세 경로에 DELETE 작업을 공개하고 정수 식별자와 응답 상태를 문서화하는지 확인한다.
     *
     * @throws IOException HTTP 요청에 실패한 경우
     * @throws InterruptedException HTTP 요청이 중단된 경우
     */
    @Test
    public void publishesDeleteOperation() throws IOException, InterruptedException {
        JsonNode operation = this.deleteOperation();

        assertThat(operation.has("requestBody")).isFalse();
        JsonNode parameter = operation.path("parameters").path(0);
        assertThat(parameter.path("in").asString()).isEqualTo("path");
        assertThat(parameter.path("name").asString()).isEqualTo("documentId");
        assertThat(parameter.path("required").asBoolean()).isTrue();
        assertThat(parameter.path("schema").path("type").asString()).isEqualTo("integer");
        assertThat(parameter.path("schema").path("format").asString()).isEqualTo("int64");
        assertThat(operation.path("responses").propertyNames()).containsExactlyInAnyOrder("200", "400", "401", "403", "404", "409");
    }

    /**
     * 원본 템플릿과 소스를 참조하는 자기소개서 가이드를 저장한다.
     *
     * @param sourceId 소재로 사용할 소스 식별자
     * @param title 저장할 가이드 제목
     * @return 저장한 가이드 식별자
     */
    private long insertGuide(long sourceId, String title) {
        String content = """
                {"templateStructure":%s,"pages":[{"pageNumber":1,"materials":{"sourceIds":[%d]},
                  "paragraphs":[{"paragraphId":1,"guidelines":""}]}]}
                """.formatted(TEMPLATE_STRUCTURE, sourceId);
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type, title, status, content)
                VALUES ('COVER_LETTER', ?, 'DRAFT', CAST(? AS jsonb))
                RETURNING guid_id
                """, Long.class, title, content);
    }

    /**
     * 생성된 OpenAPI에서 가이드 삭제 작업을 읽는다.
     *
     * @return 삭제 작업 JSON
     * @throws IOException HTTP 요청에 실패한 경우
     * @throws InterruptedException HTTP 요청이 중단된 경우
     */
    private JsonNode deleteOperation() throws IOException, InterruptedException {
        return this.read(this.request("/v3/api-docs").GET().build(), 200)
                .path("paths").path(DOCUMENT_PATH + "/{documentId}").path("delete");
    }

    /**
     * 상태 코드에 해당하는 OpenAPI 응답 예시를 읽는다.
     *
     * @param operation 삭제 작업 JSON
     * @param status 응답 상태
     * @return 응답 예시 JSON
     */
    private JsonNode responseExample(JsonNode operation, int status) {
        JsonNode examples = operation.path("responses").path(Integer.toString(status))
                .path("content").path(JSON).path("examples");
        assertThat(examples.size()).isEqualTo(1);
        return examples.iterator().next().path("value");
    }

    /**
     * HTTP 응답의 상태와 콘텐츠 유형을 확인하고 JSON 본문을 읽는다.
     *
     * @param request 전송할 요청
     * @param expectedStatus 예상 HTTP 상태
     * @return 응답 본문 JSON
     * @throws IOException HTTP 요청에 실패한 경우
     * @throws InterruptedException HTTP 요청이 중단된 경우
     */
    private JsonNode read(HttpRequest request, int expectedStatus) throws IOException, InterruptedException {
        HttpResponse<String> response = this.httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s", request.method(), request.uri()).isEqualTo(expectedStatus);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                contentType -> assertThat(contentType).startsWith(JSON));
        return this.jsonMapper.readTree(response.body());
    }

    /**
     * 테스트 서버로 보낼 요청을 구성한다.
     *
     * @param path 서버 기준 절대 경로
     * @return HTTP 요청 빌더
     */
    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + this.port + path))
                .timeout(Duration.ofSeconds(10));
    }
}

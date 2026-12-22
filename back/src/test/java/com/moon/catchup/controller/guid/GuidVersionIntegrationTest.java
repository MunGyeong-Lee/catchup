package com.moon.catchup.controller.guid;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidDesignVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.service.guid.GuidService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 PostgreSQL에서 초기 문서와 생성·재생성·복원 이력의 원자성을 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class GuidVersionIntegrationTest {
    private static final String PAGE = """
            {"orientation":"PORTRAIT","blocks":[
              {"id":1,"type":"TEXT","title":"기록","placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":5}}]}
            """;
    private final HttpClient client = HttpClient.newHttpClient();
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private GuidService guidService;
    private long guidId;
    private long otherGuidId;

    @BeforeEach
    public void createGuides() {
        this.guidId = this.createExisting();
        this.otherGuidId = this.createExisting();
    }

    @AfterEach
    public void deleteGuides() {
        this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id IN (?, ?)", this.guidId, this.otherGuidId);
    }

    @Test
    public void capturesFirstEditAndRetainsBothDirectionsAfterRestore() throws Exception {
        JsonNode initial = this.detail();
        assertThat(this.list().path("totalElements").asInt()).isZero();
        this.guidService.updateBody(this.guidId, GuidBodyVo.of(1, 1, "직접 작성"));
        JsonNode manual = this.detail();
        this.guidService.updateBody(this.guidId, GuidBodyVo.of(1, 1, "직접 작성"));
        assertThat(this.detail()).isEqualTo(manual);
        assertThat(this.list().path("totalElements").asInt()).isEqualTo(2);
        assertThat(this.list().at("/items/0/reason").asString()).isEqualTo("MANUAL");
        assertThat(this.list().at("/items/1/reason").asString()).isEqualTo("INITIAL");
        long versionId = this.list().at("/items/1/version_id").asLong();
        long manualId = this.list().at("/items/0/version_id").asLong();
        assertThat(this.request(this.guidId, "GET", "/versions/" + versionId, "", 200)).isEqualTo(initial);
        this.request(this.otherGuidId, "GET", "/versions/" + versionId, "", 404);
        this.request(this.otherGuidId, "POST", "/versions/" + versionId + "/restore",
                this.restoreBody(this.request(this.otherGuidId, "GET", "", "", 200)), 404);
        this.request(this.guidId, "POST", "/versions/" + versionId + "/restore", "{}", 400);
        this.request(this.guidId, "POST", "/versions/" + versionId + "/restore", this.restoreBody(initial), 409);
        assertThat(this.detail()).isEqualTo(manual);
        assertThat(this.list().path("totalElements").asInt()).isEqualTo(2);
        JsonNode restored = this.restore(versionId, manual);
        assertThat(restored).isEqualTo(this.detail());
        assertThat(restored.path("bodies")).isEqualTo(initial.path("bodies"));
        assertThat(this.list().at("/items/0/reason").asString()).isEqualTo("RESTORE");
        assertThat(this.list().at("/items/0/restored_from").asLong()).isEqualTo(versionId);
        assertThat(this.restore(versionId, restored)).isEqualTo(restored);
        assertThat(this.list().path("totalElements").asInt()).isEqualTo(3);
        assertThat(this.restore(manualId, restored).path("bodies")).isEqualTo(manual.path("bodies"));
        JsonNode page = this.request(this.guidId, "GET", "/versions?page_number=2&page_size=1", "", 200);
        assertThat(page.path("totalPages").asInt()).isEqualTo(4);
        assertThat(page.at("/items/0/restored_from").asLong()).isEqualTo(versionId);
        this.request(this.guidId, "GET", "/versions?page_number=0", "", 400);
        this.request(this.guidId, "GET", "/versions?page_size=101", "", 400);
        this.request(this.guidId, "DELETE", "", "", 200);
        this.request(this.guidId, "GET", "/versions", "", 404);
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM guid_versions WHERE guid_id=?",
                Long.class, this.guidId)).isZero();
    }

    @Test
    public void restoresComponentsCommonStyleAndMultiplePagesWithoutLosingNewerGeneration() throws Exception {
        Instant initial = this.guidService.get(this.guidId).getUpdatedAt();
        List<GuidBodyVo> bodyList = List.of(GuidBodyVo.of(1, 1, "42%"), GuidBodyVo.of(2, 1, "11%"));
        assertThat(this.guidService.updateGeneratedPortfolio(this.guidId, initial, List.of(),
                design("#112233", "42%"), bodyList)).isTrue();
        JsonNode generated = this.detail();
        JsonNode versions = this.list();
        assertThat(versions.at("/items/0/reason").asString()).isEqualTo("GENERATION");
        long firstId = versions.at("/items/0/version_id").asLong();
        assertThat(this.guidService.updateGeneratedPortfolio(this.guidId, initial, List.of(),
                design("#888888", "잘못된 결과"), bodyList, true)).isFalse();
        assertThat(this.list()).isEqualTo(versions);
        assertThat(this.guidService.updateGeneratedPortfolio(this.guidId, this.guidService.get(this.guidId).getUpdatedAt(),
                List.of(), design("#0000ff", "77%"), List.of(GuidBodyVo.of(1, 1, "77%")), true)).isTrue();
        JsonNode newer = this.detail();
        long secondId = this.list().at("/items/0/version_id").asLong();
        assertThat(this.list().at("/items/0/reason").asString()).isEqualTo("REGENERATION");
        JsonNode restored = this.restore(firstId, newer);
        assertThat(restored.path("template_structure")).isEqualTo(generated.path("template_structure"));
        assertThat(restored.path("bodies")).isEqualTo(generated.path("bodies"));
        assertThat(restored.at("/template_structure/pages/0/design/blocks/1/content/0/items/0/value").asString())
                .isEqualTo("42%");
        assertThat(this.restore(secondId, restored).path("template_structure")).isEqualTo(newer.path("template_structure"));
        assertThat(this.guidService.updateGeneratedBodies(this.guidId, GuidType.PORTFOLIO,
                this.guidService.get(this.guidId).getUpdatedAt(), List.of(GuidBodyVo.of(1, 1, "수정")), true)).isTrue();
        assertThat(this.list().at("/items/0/reason").asString()).isEqualTo("REGENERATION");
    }

    /**
     * 이력 기능 적용 전의 문서를 준비한다.
     * @return 기존 포트폴리오 식별자
     */
    private long createExisting() {
        return this.jdbcTemplate.queryForObject("""
                INSERT INTO guids (guid_type,title,status,content) VALUES ('PORTFOLIO','검증','DRAFT',CAST(? AS jsonb))
                RETURNING guid_id
                """, Long.class, """
                {"templateStructure":{"pages":[%s,%s]},"pages":[
                  {"pageNumber":1,"blocks":[{"blockId":1}]},{"pageNumber":2,"blocks":[{"blockId":1}]}]}
                """.formatted(PAGE, PAGE));
    }

    /**
     * 카드와 작성 영역, 분석 결과와 각 페이지의 공통 디자인을 만든다.
     * @param color 공통 강조색
     * @param value 카드 값
     * @return 두 페이지 디자인
     */
    private static GuidDesignVo design(String color, String value) {
        Map<String, Object> card = Map.of("id", "card", "type", "METRIC_CARD", "title", "성과",
                "items", List.of(Map.of("label", "성장률", "value", value, "areaId", "growth")));
        Map<String, Object> block = Map.of("x", 0, "y", 0, "width", 100, "height", 40, "zIndex", 0,
                "mode", "AI", "areas", List.of(Map.of("id", "growth", "name", "성장률")), "content", List.of(card));
        Map<String, Object> page = Map.of("commonStyle", Map.of("accentColor", color), "designAnalysis", "설계 " + color,
                "blocks", Map.of("1", block));
        return GuidDesignVo.of(Map.of(1, page, 2, page));
    }

    /** @return 현재 가이드 상세 */
    private JsonNode detail() throws Exception {
        return this.request(this.guidId, "GET", "", "", 200);
    }

    /** @return 현재 가이드의 이력 목록 */
    private JsonNode list() throws Exception {
        return this.request(this.guidId, "GET", "/versions", "", 200);
    }

    /**
     * 이전 버전으로 복원한다.
     * @param id 대상 버전 식별자
     * @param current 현재 가이드 상세
     * @return 복원 후 가이드
     * @throws Exception HTTP 요청 실패 시
     */
    private JsonNode restore(long id, JsonNode current) throws Exception {
        return this.request(this.guidId, "POST", "/versions/" + id + "/restore", this.restoreBody(current), 200);
    }

    /**
     * 수정 기준 시각을 전달한다.
     * @param current 현재 가이드 상세
     * @return 복원 요청 JSON
     */
    private String restoreBody(JsonNode current) {
        return "{\"expected_updated_at\":\"" + current.path("updated_at").asString() + "\"}";
    }

    /**
     * 가이드 API를 호출하고 공통 응답을 확인한다.
     * @param id 가이드 식별자
     * @param method 요청 메서드
     * @param path 가이드 하위 경로
     * @param body 요청 JSON
     * @param status 기대한 상태 코드
     * @return 정상 응답 데이터
     * @throws Exception HTTP 요청 실패 시
     */
    private JsonNode request(long id, String method, String path, String body, int status) throws Exception {
        URI uri = URI.create("http://127.0.0.1:" + this.port + "/api/documents/" + id + path);
        HttpResponse<String> response = this.client.send(HttpRequest.newBuilder(uri)
                .header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return this.jsonMapper.readTree(response.body()).path("response");
    }

    /** 계획만 변경해도 한 버전을 기록하며 이전 버전과 계획 버전을 양방향으로 복원한다. */
    @Test
    public void recordsOnlyPlanAndRejectsStaleWrites() throws Exception {
        JsonNode initial = this.detail();
        String section = """
                {"sourceIds":[],"direction":"역할","tone":"간결","length":"두 줄","missing":"근거"}
                """;
        String body = """
                {"expectedUpdatedAt":"%s","flow":"요약 후 역할","sections":{"1:b1":%s,"2:b1":%s}}
                """.formatted(initial.path("updated_at").asString(), section, section);
        this.request(this.guidId, "PUT", "/writing-plan", body.replace("2:b1", "1:p1"), 400);
        this.request(this.guidId, "PUT", "/writing-plan", body.replace("[]", "[123]"), 400);
        this.request(this.guidId, "PUT", "/writing-plan", body, 200);
        this.request(this.guidId, "PUT", "/writing-plan", body, 409);
        JsonNode saved = this.detail();
        assertThat(saved.at("/writing_plan/sections/2:b1/direction").asString()).isEqualTo("역할");
        assertThat(saved.path("bodies")).isEqualTo(initial.path("bodies"));
        assertThat(saved.path("template_structure")).isEqualTo(initial.path("template_structure"));
        JsonNode versions = this.list();
        assertThat(versions.path("totalElements").asInt()).isEqualTo(2);
        JsonNode restored = this.restore(versions.at("/items/1/version_id").asLong(), saved);
        assertThat(restored.has("writing_plan")).isFalse();
        assertThat(this.restore(versions.at("/items/0/version_id").asLong(), restored).path("writing_plan"))
                .isEqualTo(saved.path("writing_plan"));
    }
}

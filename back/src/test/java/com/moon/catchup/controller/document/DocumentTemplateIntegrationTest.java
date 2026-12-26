package com.moon.catchup.controller.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 운영 인증 체인과 PostgreSQL에서 템플릿 수명과 문서 본문의 독립성을 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"catchup.documents.enabled=true", "catchup.test.legacy=false"})
public class DocumentTemplateIntegrationTest {
    private static final String PATH = "/api/templates";
    private static final String INPUT = """
            {"title":"첫 템플릿","documentType":"RESUME","structure":{"schemaVersion":1,
             "ai":{"prompt":"private"},"pages":[{"pageId":"b601ef64-1520-4242-9315-38afd27e76a2",
             "guide":"private","blocks":[{"blockId":"d703acdc-4bf6-4c47-bc61-dd8cd44293a0","type":"TABLE",
             "x":1,"y":2,"width":40,"height":50,"color":"#abcdef","cells":[["private","private"]],
             "assetId":"private","sourceIds":[123],"text":"private","references":["private"]}]}]}}
            """;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;
    @LocalServerPort private int port;
    private final HttpClient client = HttpClient.newHttpClient();
    private final String email = UUID.randomUUID() + "@example.org";
    private final String otherEmail = UUID.randomUUID() + "@example.org";
    private String cookie;

    @AfterEach
    public void cleanup() {
        this.jdbcTemplate.update("DELETE FROM documents WHERE owner_id IN (SELECT user_id FROM catchup_users WHERE email=?)", this.email);
        this.jdbcTemplate.update("DELETE FROM templates_v2 WHERE owner_id IN (SELECT user_id FROM catchup_users WHERE email=?)", this.email);
        this.jdbcTemplate.update("DELETE FROM catchup_users WHERE email IN (?, ?)", this.email, this.otherEmail);
    }

    /** 두 문서의 ID와 데이터가 분리되며 원본을 지운 뒤에도 편집할 수 있다. */
    @Test
    public void keepsIndependentDocuments() throws Exception {
        String credentials = "{\"email\":\"" + this.email + "\",\"password\":\"" + UUID.randomUUID() + "\"}";
        this.send("POST", "/api/auth/signup", credentials, 201);
        this.send("POST", "/api/auth/login", credentials, 200);
        this.send("POST", PATH, INPUT.replace("RESUME", "COVER_LETTER"), 400);
        JsonNode created = this.send("POST", PATH, INPUT, 201);
        long templateId = created.path("templateId").asLong();
        String path = PATH + "/" + templateId;
        JsonNode stored = this.send("GET", path, "", 200);
        assertThat(stored.toString()).doesNotContain("private", "sourceIds", "assetId").contains("#abcdef");
        assertThat(stored.at("/structure/pages/0/blocks/0/cells/0").size()).isEqualTo(2);
        assertThat(this.send("GET", PATH + "?documentType=RESUME", "", 200).path("totalElements").asInt()).isOne();
        this.send("GET", path + "/copy?documentType=COVER_LETTER", "", 400);
        this.send("GET", path + "/copy?documentType=PORTFOLIO", "", 400);
        String ownerCookie = this.cookie;
        this.cookie = null;
        String otherCredentials = credentials.replace(this.email, this.otherEmail);
        this.send("POST", "/api/auth/signup", otherCredentials, 201);
        this.send("POST", "/api/auth/login", otherCredentials, 200);
        this.send("GET", path, "", 404);
        this.send("GET", path + "/copy?documentType=RESUME", "", 404);
        this.send("DELETE", path + "?revision=0", "", 404);
        assertThat(this.send("GET", PATH, "", 200).path("totalElements").asInt()).isZero();
        this.cookie = ownerCookie;
        JsonNode previous = stored.path("structure");
        for (int index = 0; index < 2; index++) {
            JsonNode content = this.send("GET", path + "/copy?documentType=RESUME", "", 200);
            assertThat(content.at("/pages/0/pageId")).isNotEqualTo(previous.at("/pages/0/pageId"));
            assertThat(content.at("/pages/0/blocks/0/blockId")).isNotEqualTo(previous.at("/pages/0/blocks/0/blockId"));
            this.jdbcTemplate.update("""
                    INSERT INTO documents(owner_id, title, document_type, template_id, content)
                    SELECT owner_id, title, document_type, template_id, ?::jsonb FROM templates_v2 WHERE template_id=?
                    """, content.toString(), templateId);
            previous = content;
        }
        String update = INPUT.replace("첫 템플릿", "수정").replace("\"title\"", "\"revision\":0,\"title\"");
        assertThat(this.send("PUT", path, update, 200).path("revision").asLong()).isOne();
        this.send("PUT", path, update, 409);
        this.send("DELETE", path + "?revision=0", "", 409);
        this.send("DELETE", path + "?revision=1", "", 200);
        this.send("GET", path, "", 404);
        assertThat(this.jdbcTemplate.update("""
                UPDATE documents SET title='편집' WHERE template_id IS NULL AND title='첫 템플릿'
                AND owner_id IN (SELECT user_id FROM catchup_users WHERE email=?)
                """, this.email)).isEqualTo(2);
    }

    private JsonNode send(String method, String path, String body, int status) throws Exception {
        String origin = "http://127.0.0.1:" + this.port;
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(origin + path))
                .header("Origin", origin).header("X-Catchup-Request", "1").header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body));
        if (this.cookie != null) {
            request.header("Cookie", this.cookie);
        }
        HttpResponse<String> response = this.client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("%s %s", method, path).isEqualTo(status);
        if (path.equals("/api/auth/login")) {
            this.cookie = response.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
        }
        return this.jsonMapper.readTree(response.body()).path("response");
    }
}

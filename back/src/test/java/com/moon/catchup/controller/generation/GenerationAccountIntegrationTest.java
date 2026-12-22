package com.moon.catchup.controller.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Iterator;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.common.security.SessionToken;
import com.moon.catchup.domain.ai.AiAccountIdentityVo;
import com.moon.catchup.domain.ai.AiConnectionCredentialsVo;
import com.moon.catchup.domain.ai.AiGeneratedParagraphVo;
import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.domain.auth.UserSessionVo;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import com.moon.catchup.service.auth.AuthService;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

/** 인증 필터와 실제 DB를 통과해 작업의 소유권, 워커 실행 범위와 세션별 SSE 종료를 검증한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "catchup.test.legacy=false")
public class GenerationAccountIntegrationTest {
    private final HttpClient client = HttpClient.newHttpClient();
    private final UUID ownerId = UUID.randomUUID();
    private final UUID otherId = UUID.randomUUID();
    private final UUID connectionId = UUID.randomUUID();
    private String origin;
    private long guidId;
    private UserSessionVo owner;
    private UserSessionVo other;

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private SessionToken sessionToken;
    @Autowired private AuthService authService;
    @Autowired private JsonMapper jsonMapper;
    @MockitoBean private AiConnectionCredentialRepository credentials;
    @MockitoBean private AiParagraphGenerationProvider provider;

    /** 첫 사용자에게만 연결과 가이드를 제공하고 두 번째 사용자는 연결이 없는 상태로 둔다. */
    @BeforeEach
    public void prepare() {
        this.origin = "http://127.0.0.1:" + this.port;
        for (UUID userId : Set.of(this.ownerId, this.otherId)) {
            this.jdbcTemplate.update("INSERT INTO catchup_users(user_id,email,password_hash) VALUES (?, ?, ?)",
                    userId, userId + "@example.org", "unused");
        }
        this.owner = this.session(this.ownerId, 3600);
        this.other = this.session(this.otherId, 3600);
        this.guidId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids(owner_id, guid_type, title, status, content)
                VALUES (?, 'RESUME', '계정 전용 문서', 'DRAFT', '{
                    "templateStructure":{"pages":[{"orientation":"PORTRAIT","blocks":[
                        {"id":1,"type":"TEXT","title":"성과",
                         "placement":{"row":1,"column":1,"columnSpan":12,"rowSpan":1}}]}]},
                    "pages":[{"pageNumber":1,"blocks":[{"blockId":1}]}]}')
                RETURNING guid_id
                """, Long.class, this.ownerId);
        when(this.credentials.loadInstallation()).thenAnswer(invocation -> this.ownerId.equals(CurrentUser.id())
                ? Optional.of(AiInstallationConnectionVo.of(this.ownerId, this.connectionId)) : Optional.empty());
        AiAccountIdentityVo identity = AiAccountIdentityVo.of(this.connectionId, this.ownerId, "issuer", "owner", "test");
        when(this.credentials.loadConnection(this.connectionId)).thenReturn(Optional.of(AiConnectionCredentialsVo.of(
                identity, "access", "refresh", "identity", Instant.now().plusSeconds(3600),
                Set.of("chatgpt.tokens.use.direct"))));
    }

    /** 임시 계정이 만든 세션, 작업 및 가이드만 삭제한다. */
    @AfterEach
    public void cleanup() {
        this.client.shutdownNow();
        this.jdbcTemplate.update("DELETE FROM generation_jobs WHERE requester_id IN (?, ?)", this.ownerId, this.otherId);
        this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", this.guidId);
        this.jdbcTemplate.update("DELETE FROM sources WHERE owner_id IN (?, ?)", this.ownerId, this.otherId);
        this.jdbcTemplate.update("DELETE FROM catchup_users WHERE user_id IN (?, ?)", this.ownerId, this.otherId);
    }

    /** 공고 분석에는 선택한 회사의 네 필드만 전달하고 다른 계정의 후보는 조회하지 않는다. */
    @Test
    public void matchesOnlyOwnedFactsWithoutSendingCandidates() throws Exception {
        Long companyId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources(owner_id, source_type, name, details)
                VALUES (?, 'TARGET_COMPANY', '비공개 회사명', '{"content":"정산 배치 재처리 필수 010-1234-5678",
                    "jobTitle":"백엔드","jobDescription":"AWS 모니터링 우대",
                    "idealCandidateProfile":"협업 person@example.org","companyName":"회사명"}')
                RETURNING source_id
                """, Long.class, this.ownerId);
        this.jdbcTemplate.update("""
                INSERT INTO sources(owner_id, source_type, name, details) VALUES
                (?, 'EXPERIENCE', '정산 프로젝트', '{"contribution":"정산 배치 재처리","technologies":["AWS"]}'),
                (?, 'CAREER_HISTORY', '무관', '{"description":"회계 감사"}'),
                (?, 'TARGET_COMPANY', '다른 회사', '{"content":"AWS 타사 공고"}'),
                (?, 'REFERENCE', '참고', '{"content":"정산 배치"}'),
                (?, 'EXPERIENCE', '다른 계정', '{"contribution":"정산 배치 재처리"}')
                """, this.ownerId, this.ownerId, this.ownerId, this.ownerId, this.otherId);
        when(this.provider.analyzePosting(anyString())).thenAnswer(invocation -> {
            String input = invocation.getArgument(0);
            assertThat(input).contains("정산 배치 재처리", "백엔드", "AWS 모니터링", "협업")
                    .doesNotContain("010", "@", "회사명", "타사", "프로젝트", "참고", "다른 계정", "감사");
            return """
                    {"required":["정산 배치 재처리"],"preferred":["AWS 모니터링"],"roles":["백엔드"],"skills":["AWS"]}
                    """;
        });
        for (UserSessionVo user : new UserSessionVo[]{this.owner, this.other}) {
            HttpRequest request = this.request(user, "/api/documents/job-matches/" + companyId)
                    .header("X-Catchup-Request", "1").POST(HttpRequest.BodyPublishers.noBody()).build();
            HttpResponse<String> result = this.client.send(request, HttpResponse.BodyHandlers.ofString());
            if (user == this.other) {
                assertThat(result.statusCode()).isEqualTo(404);
            } else {
                assertThat(result.statusCode()).as(result.body()).isEqualTo(200);
                assertThat(result.body()).contains("정산 프로젝트", "keywordList", "score")
                        .doesNotContain("다른 계정", "무관", "다른 회사", "참고");
            }
        }
    }

    /** 저장된 가이드에 타인 소스 ID가 남아 있어도 접수 단계에서 소스 존재를 숨긴다. */
    @Test
    public void rejectsForeignSourceBeforeQueueing() throws Exception {
        Long sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources(owner_id, source_type, name, details)
                VALUES (?, 'CERTIFICATION', '타인 자격증', '{"name":"ADsP","issuedOn":"2024-09-20"}')
                RETURNING source_id
                """, Long.class, this.otherId);
        this.jdbcTemplate.update("""
                UPDATE guids SET content = jsonb_set(content, '{pages,0,blocks,0,materials}',
                    jsonb_build_object('sourceIds', jsonb_build_array(?::bigint))) WHERE guid_id = ?
                """, sourceId, this.guidId);
        HttpResponse<String> response = this.generate(this.owner);
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("SOURCE_NOT_FOUND").doesNotContain("ADsP");
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM generation_jobs WHERE guid_id = ?",
                Integer.class, this.guidId)).isZero();
    }

    /** 타인의 문서 존재를 숨기고 유효한 소유자의 생성·반영·조회만 허용한다. */
    @Test
    public void isolatesGenerationAndRunsWorkerAsOwner() throws Exception {
        Long sourceId = this.jdbcTemplate.queryForObject("""
                INSERT INTO sources(owner_id, source_type, name, details)
                VALUES (?, 'CERTIFICATION', '나의 SQLD', '{"name":"SQLD","issuedOn":"2024-06-21"}')
                RETURNING source_id
                """, Long.class, this.ownerId);
        this.jdbcTemplate.update("""
                UPDATE guids SET content = jsonb_set(content, '{pages,0,blocks,0,materials}',
                    jsonb_build_object('sourceIds', jsonb_build_array(?::bigint))) WHERE guid_id = ?
                """, sourceId, this.guidId);
        AtomicReference<UUID> worker = new AtomicReference<>();
        when(this.provider.generate(any(), any(), any(), anyString())).thenAnswer(invocation -> {
            worker.set(CurrentUser.id());
            return AiGeneratedParagraphVo.of(invocation.getArgument(2), sourceId + ":certificate|999999:certificate|외부회사 React 80%");
        });
        assertThat(this.generate(this.other).statusCode()).isEqualTo(404);
        assertThat(this.jdbcTemplate.queryForObject("SELECT count(*) FROM generation_jobs WHERE guid_id = ?",
                Integer.class, this.guidId)).isZero();
        HttpResponse<String> accepted = this.generate(this.owner);
        assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(202);
        String jobId = this.jsonMapper.readTree(accepted.body()).at("/response/job_id").asString();
        Awaitility.await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(this.jdbcTemplate.queryForObject("""
                        SELECT application_status FROM generation_jobs WHERE job_id = ? AND requester_id = ?
                        """, String.class, UUID.fromString(jobId), this.ownerId)).isEqualTo("APPLIED"));
        assertThat(worker.get()).isEqualTo(this.ownerId);
        when(this.credentials.loadInstallation()).thenReturn(Optional.empty());
        this.jdbcTemplate.update("DELETE FROM sources WHERE source_id = ?", sourceId);
        String result = this.get(this.owner, "/" + jobId).body();
        assertThat(result).contains("SQLD 2024.06.21", "source_ids", "omitted").doesNotContain("외부회사", "React", "80%");
        assertThat(this.jsonMapper.readTree(result).at("/response/result/drafts/0/source_ids/0").asLong())
                .isEqualTo(sourceId);
        assertThat(this.get(this.owner, "/" + jobId).body()).isEqualTo(result);
        assertThat(this.get(this.other, "/" + jobId).statusCode()).isEqualTo(404);
        assertThat(this.get(this.owner, "").body()).contains(jobId, "계정 전용 문서").doesNotContain("SQLD");
        assertThat(this.get(this.other, "").body()).doesNotContain(jobId, "계정 전용 문서");
        try (Stream<String> stream = this.events(this.other)) {
            assertThat(ready(stream.iterator())).contains("id:0");
        }
    }

    /** 로그아웃한 세션의 모든 탭이 닫히고 같은 계정의 다른 세션은 계속 사용할 수 있다. */
    @Test
    public void closesOnlyRevokedSessionStreams() throws Exception {
        UserSessionVo independent = this.session(this.ownerId, 3600);
        try (Stream<String> first = this.events(this.owner); Stream<String> second = this.events(this.owner)) {
            Iterator<String> one = first.iterator();
            Iterator<String> two = second.iterator();
            ready(one);
            ready(two);
            this.authService.logout(this.owner);
            assertThat(CompletableFuture.supplyAsync(one::hasNext).get(5, TimeUnit.SECONDS)).isFalse();
            assertThat(CompletableFuture.supplyAsync(two::hasNext).get(5, TimeUnit.SECONDS)).isFalse();
            assertThat(this.get(this.owner, "").statusCode()).isEqualTo(401);
            assertThat(this.get(independent, "").statusCode()).isEqualTo(200);
        }
    }

    /** 변경 신호가 없어도 만료된 세션이 기존 응답을 계속 열지 못한다. */
    @Test
    public void closesExpiredStreamWithoutJobEvents() throws Exception {
        UserSessionVo temporary = this.session(this.ownerId, 3);
        try (Stream<String> stream = this.events(temporary)) {
            Iterator<String> lines = stream.iterator();
            ready(lines);
            assertThat(CompletableFuture.supplyAsync(lines::hasNext).get(6, TimeUnit.SECONDS)).isFalse();
            assertThat(this.get(temporary, "").statusCode()).isEqualTo(401);
        }
    }

    private UserSessionVo session(UUID userId, int seconds) {
        Instant expiry = Instant.now().plusSeconds(seconds).truncatedTo(ChronoUnit.SECONDS);
        UUID sessionId = UUID.randomUUID();
        this.jdbcTemplate.update("INSERT INTO catchup_sessions(session_id,user_id,expires_at) VALUES (?, ?, ?)",
                sessionId, userId, Timestamp.from(expiry));
        return UserSessionVo.of(userId, userId + "@example.org", sessionId, expiry);
    }

    private HttpRequest.Builder request(UserSessionVo session, String path) {
        return HttpRequest.newBuilder(URI.create(this.origin + path)).timeout(Duration.ofSeconds(6))
                .header("Origin", this.origin).header("Cookie", SessionToken.COOKIE + "=" + this.sessionToken.issue(session));
    }

    private HttpResponse<String> generate(UserSessionVo session) throws Exception {
        HttpRequest request = this.request(session, "/api/documents/" + this.guidId + "/generation-jobs")
                .header("X-Catchup-Request", "1").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"scope\":\"ALL\"}")).build();
        return this.client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(UserSessionVo session, String suffix) throws Exception {
        return this.client.send(this.request(session, "/api/generation-jobs" + suffix).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private Stream<String> events(UserSessionVo session) throws Exception {
        HttpRequest request = this.request(session, "/api/generation-jobs/events?after=0")
                .header("Accept", "text/event-stream").GET().build();
        HttpResponse<Stream<String>> response = this.client.send(request, HttpResponse.BodyHandlers.ofLines());
        if (response.statusCode() != 200) response.body().close();
        assertThat(response.statusCode()).isEqualTo(200);
        return response.body();
    }

    private static String ready(Iterator<String> lines) throws Exception {
        return CompletableFuture.supplyAsync(() -> {
            StringBuilder event = new StringBuilder();
            while (lines.hasNext()) {
                String line = lines.next();
                if (line.isEmpty()) break;
                event.append(line);
            }
            assertThat(event.toString()).contains("event:ready");
            return event.toString();
        }).get(5, TimeUnit.SECONDS);
    }
}

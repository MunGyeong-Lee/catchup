package com.moon.catchup.controller.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.moon.catchup.domain.ai.AiInstallationConnectionVo;
import com.moon.catchup.domain.generation.GenerationJobChanged;
import com.moon.catchup.repository.ai.AiConnectionCredentialRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 실제 HTTP 응답과 PostgreSQL 커밋을 이용해 목록·이벤트의 소유자 범위와 재연결을 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class GenerationJobFeedIntegrationTest {
    private final UUID requesterId = UUID.randomUUID();
    private final UUID otherId = UUID.randomUUID();
    private final HttpClient client = HttpClient.newHttpClient();
    private long guidId;
    private String origin;

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ApplicationEventPublisher applicationEventPublisher;
    @MockitoBean private AiConnectionCredentialRepository aiConnectionCredentialRepository;

    /** 연결을 해제한 설치 사용자와 그 사용자가 열 수 있는 가이드를 준비한다. */
    @BeforeEach
    public void prepare() {
        this.origin = "http://127.0.0.1:" + this.port;
        this.guidId = this.jdbcTemplate.queryForObject("""
                INSERT INTO guids(guid_type, title, status, content)
                VALUES ('RESUME', '현재 제목', 'DRAFT', '{}') RETURNING guid_id
                """, Long.class);
        when(this.aiConnectionCredentialRepository.loadInstallation())
                .thenReturn(Optional.of(AiInstallationConnectionVo.of(this.requesterId, null)));
    }

    /** 검증에 사용한 작업과 가이드만 정리한다. */
    @AfterEach
    public void cleanUp() {
        this.jdbcTemplate.update("DELETE FROM generation_jobs WHERE requester_id IN (?, ?)", this.requesterId, this.otherId);
        this.jdbcTemplate.update("DELETE FROM guids WHERE guid_id = ?", this.guidId);
        this.client.shutdownNow();
    }

    /** 같은 접수 시각은 UUID 내림차순으로 정렬하고 페이지 밖과 삭제된 가이드를 구분한다. */
    @Test
    public void listsOnlyOwnJobsAndKeepsDeletedTitle() throws Exception {
        UUID first = this.insert(this.requesterId, 1, this.guidId);
        UUID second = this.insert(this.requesterId, 2, null);
        this.insert(this.otherId, 3, this.guidId);
        JsonNode page = this.getPage("?page_number=1&page_size=2");
        assertThat(page.path("totalElements").asLong()).isEqualTo(2);
        assertThat(page.path("pageNumber").asInt()).isEqualTo(1);
        assertThat(page.path("pageSize").asInt()).isEqualTo(2);
        assertThat(page.path("totalPages").asInt()).isEqualTo(1);
        JsonNode items = page.path("items");
        assertThat(items.size()).isEqualTo(2);
        boolean firstIsNewer = first.toString().compareTo(second.toString()) > 0;
        JsonNode live = items.get(firstIsNewer ? 0 : 1);
        JsonNode deleted = items.get(firstIsNewer ? 1 : 0);
        assertThat(live.get("job_id").asString()).isEqualTo(first.toString());
        assertThat(live.get("guid_id").asLong()).isEqualTo(this.guidId);
        assertThat(live.get("guid_title").asString()).isEqualTo("현재 제목");
        assertThat(deleted.get("guid_id").isNull()).isTrue();
        assertThat(deleted.get("guid_title").asString()).isEqualTo("삭제 직전 제목");
        assertThat(live.propertyNames()).containsExactlyInAnyOrder("job_id", "guid_id", "guid_title", "created_at",
                "status", "failure_reason", "application_status", "event_id");
        assertThat(live.get("failure_reason").asString()).isEqualTo("USAGE_LIMIT_REACHED");
        assertThat(live.get("application_status").isNull()).isTrue();
        assertThat(this.getPage("?page_number=2&page_size=2").get("items").size()).isZero();
        assertThat(this.getPage("?page_number=2147483647&page_size=100").get("totalElements").asLong()).isEqualTo(2);
    }

    /** 설치 사용자가 없으면 목록을 비우고 이전 설치에서 사용하던 순번을 공유하지 않는다. */
    @Test
    public void reportsEmptyFeedBeforeInstallation() throws Exception {
        this.insert(this.requesterId, 1, this.guidId);
        when(this.aiConnectionCredentialRepository.loadInstallation()).thenReturn(Optional.empty());
        assertThat(this.getPage("").get("items").size()).isZero();
        try (Stream<String> stream = this.subscribe("?after=1", null)) {
            assertThat(readEvent(stream.iterator())).containsEntry("event", "ready").containsEntry("id", "0");
        }
    }

    /** 재연결에서는 헤더가 쿼리보다 우선하며 자신이 놓친 작업의 마지막 상태만 순서대로 수신한다. */
    @Test
    public void replaysChangesAndResumesFromLastEventId() throws Exception {
        this.insert(this.requesterId, 1, this.guidId);
        this.insert(this.otherId, 2, this.guidId);
        UUID changed = this.insert(this.requesterId, 3, null);
        this.insert(this.requesterId, 4, this.guidId);
        try (Stream<String> stream = this.subscribe("?after=0", "1")) {
            Iterator<String> lines = stream.iterator();
            Map<String, String> event = readEvent(lines);
            assertThat(event).containsEntry("event", "job").containsEntry("id", "3");
            JsonNode job = this.jsonMapper.readTree(event.get("data"));
            assertThat(job.get("job_id").asString()).isEqualTo(changed.toString());
            assertThat(job.get("guid_id").isNull()).isTrue();
            assertThat(job.get("event_id").asLong()).isEqualTo(3);
            assertThat(job.toString()).doesNotContain("secret", "snapshot", "requester_id", "connection_id");
            assertThat(readEvent(lines)).containsEntry("event", "job").containsEntry("id", "4");
            assertThat(readEvent(lines)).containsEntry("event", "ready").containsEntry("id", "4");
        }
        try (Stream<String> stream = this.subscribe("?after=3", null)) {
            Iterator<String> lines = stream.iterator();
            assertThat(readEvent(lines)).containsEntry("event", "job").containsEntry("id", "4");
            assertThat(readEvent(lines)).containsEntry("event", "ready").containsEntry("id", "4");
        }
    }

    /** 전송 묶음의 경계를 넘어도 각 작업은 오름차순으로 한 번만 재생된다. */
    @Test
    public void replaysMoreThanOneBatch() throws Exception {
        this.jdbcTemplate.update("""
                INSERT INTO generation_jobs(job_id, guid_id, guid_title, requester_id, connection_id,
                       requested_document_updated_at, input_snapshot, target_key, status, application_status,
                       draft_contents, revision, event_id)
                SELECT gen_random_uuid(), ?, '과거 제목', ?, gen_random_uuid(), CURRENT_TIMESTAMP,
                       '{}', '["1:block:1"]', 'SUCCEEDED', 'EDIT_CONFLICT', '["비공개 초안"]', 0, seq
                FROM generate_series(1, 102) AS seq
                """, this.guidId, this.requesterId);
        try (Stream<String> stream = this.subscribe("?after=0", null)) {
            Iterator<String> lines = stream.iterator();
            for (int index = 1; index <= 102; index++) {
                Map<String, String> event = readEvent(lines);
                assertThat(event).containsEntry("event", "job").containsEntry("id", Integer.toString(index));
                assertThat(event.get("data")).contains("EDIT_CONFLICT").doesNotContain("비공개 초안");
            }
            assertThat(readEvent(lines)).containsEntry("event", "ready").containsEntry("id", "102");
        }
    }

    /** 첫 연결은 이전 작업을 재전송하지 않고 롤백·다른 요청자·중복 신호를 제외한다. */
    @Test
    public void streamsOnlyCommittedChangesWithoutDuplicates() throws Exception {
        this.insert(this.requesterId, 5, this.guidId);
        try (Stream<String> stream = this.subscribe("", null)) {
            Iterator<String> lines = stream.iterator();
            assertThat(readEvent(lines)).containsEntry("event", "ready").containsEntry("id", "5");
            TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);
            transaction.executeWithoutResult(status -> {
                this.insert(this.requesterId, 6, this.guidId);
                this.applicationEventPublisher.publishEvent(new GenerationJobChanged(this.requesterId));
                status.setRollbackOnly();
            });
            transaction.executeWithoutResult(status -> {
                this.insert(this.otherId, 7, this.guidId);
                this.applicationEventPublisher.publishEvent(new GenerationJobChanged(this.otherId));
            });
            transaction.executeWithoutResult(status -> {
                this.insert(this.requesterId, 8, this.guidId);
                this.applicationEventPublisher.publishEvent(new GenerationJobChanged(this.requesterId));
                this.applicationEventPublisher.publishEvent(new GenerationJobChanged(this.requesterId));
            });
            assertThat(readEvent(lines)).containsEntry("event", "job").containsEntry("id", "8");
            transaction.executeWithoutResult(status -> {
                this.insert(this.requesterId, 9, this.guidId);
                this.applicationEventPublisher.publishEvent(new GenerationJobChanged(this.requesterId));
            });
            assertThat(readEvent(lines)).containsEntry("event", "job").containsEntry("id", "9");
        }
    }

    /** 페이지와 이벤트 순번의 범위 검사와 두 엔드포인트의 OpenAPI 노출을 확인한다. */
    @Test
    public void validatesRequestsAndDocumentsFeed() throws Exception {
        for (String suffix : List.of("?page_number=0", "?page_size=101", "?page_size=-1", "?after=3",
                "/events?after=-1", "/events?after=abc", "/events?page_size=2")) {
            HttpResponse<String> response = this.client.send(this.request(suffix).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(suffix).isEqualTo(400);
        }
        HttpRequest docs = HttpRequest.newBuilder(URI.create(this.origin + "/v3/api-docs")).GET().build();
        JsonNode paths = this.jsonMapper.readTree(this.client.send(docs, HttpResponse.BodyHandlers.ofString()).body())
                .path("paths");
        assertThat(paths.path("/api/generation-jobs").toString()).contains("page_number", "page_size", "200");
        assertThat(paths.path("/api/generation-jobs/events").toString())
                .contains("text/event-stream", "Last-Event-ID", "ready", "after");
    }

    private UUID insert(UUID owner, long eventId, Long guide) {
        UUID jobId = UUID.randomUUID();
        this.jdbcTemplate.update("""
                INSERT INTO generation_jobs(job_id, guid_id, guid_title, requester_id, connection_id,
                       requested_document_updated_at, input_snapshot, target_key, status, failure_reason, revision,
                       created_at, event_id)
                VALUES (?, ?, '삭제 직전 제목', ?, ?, CURRENT_TIMESTAMP, '{"secret":"snapshot"}', '["1:block:1"]',
                        'FAILED', 'USAGE_LIMIT_REACHED', 0, '2026-12-21T00:00:00Z', ?)
                """, jobId, guide, owner, UUID.randomUUID(), eventId);
        return jobId;
    }

    private HttpRequest.Builder request(String suffix) {
        return HttpRequest.newBuilder(URI.create(this.origin + "/api/generation-jobs" + suffix))
                .timeout(Duration.ofSeconds(5)).header("Origin", this.origin).GET();
    }

    private JsonNode getPage(String query) throws Exception {
        HttpResponse<String> response = this.client.send(this.request(query).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        return this.jsonMapper.readTree(response.body()).path("response");
    }

    private Stream<String> subscribe(String query, String lastEventId) throws Exception {
        HttpRequest.Builder builder = this.request("/events" + query).header("Accept", "text/event-stream");
        if (lastEventId != null) builder.header("Last-Event-ID", lastEventId);
        HttpResponse<Stream<String>> response = this.client.send(builder.build(), HttpResponse.BodyHandlers.ofLines());
        try {
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("text/event-stream");
            return response.body();
        } catch (AssertionError failure) {
            response.body().close();
            throw failure;
        }
    }

    private static Map<String, String> readEvent(Iterator<String> lines) throws Exception {
        return CompletableFuture.supplyAsync(() -> {
            Map<String, String> fields = new HashMap<>();
            while (lines.hasNext()) {
                String line = lines.next();
                if (line.isEmpty() && !fields.isEmpty()) return fields;
                int separator = line.indexOf(':');
                if (separator > 0) fields.put(line.substring(0, separator), line.substring(separator + 1).strip());
            }
            throw new IllegalStateException("SSE ended unexpectedly");
        }).get(5, TimeUnit.SECONDS);
    }
}

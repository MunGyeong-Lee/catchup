package com.moon.catchup.controller.generation;

import static org.assertj.core.api.Assertions.assertThat;

import com.moon.catchup.common.http.ErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 생성 작업 조회 예시의 상태별 구조와 공개 필드를 검증한다. */
public class GenerationJobStatusExamplesTest {

    private static final Set<String> JOB_FIELDS = Set.of(
            "job_id", "document_id", "requested_document_updated_at", "targets", "status");

    /** 대기·실행 예시가 공통 필드만 공개하는지 확인한다. */
    @Test
    public void verifiesPendingExamples() throws IOException {
        JsonNode examples = this.readExamples();

        this.verifyJob(examples.get("queued"), "QUEUED");
        this.verifyJob(examples.get("running"), "RUNNING");
    }

    /** 실패 예시가 고정 코드와 안내 문구만 담는지 확인한다. */
    @Test
    public void verifiesFailureExamples() throws IOException {
        JsonNode examples = this.readExamples();

        this.verifyFailure(examples.get("connection_failure"),
                "CONNECTION_UNAVAILABLE", "생성에 필요한 ChatGPT 연결을 확인해 주세요.");
        this.verifyFailure(examples.get("usage_limit_failure"),
                "USAGE_LIMIT_REACHED", "생성 사용 한도에 도달했어요.");
        this.verifyFailure(examples.get("generation_failure"),
                "GENERATION_FAILED", "초안을 생성하지 못했어요.");
    }

    /** 반영·충돌 예시가 대상 순서를 유지하며 검증된 새 본문만 공개하는지 확인한다. */
    @Test
    public void verifiesSuccessExamples() throws IOException {
        JsonNode examples = this.readExamples();

        this.verifyResult(examples.get("applied"), "APPLIED", "block_id");
        this.verifyResult(examples.get("edit_conflict"), "EDIT_CONFLICT", "paragraph_id");
    }

    /** 대상 없음과 소유 범위 밖의 예시를 공통 오류 응답으로 확인한다. */
    @Test
    public void verifiesHttpErrorExamples() throws IOException {
        JsonNode examples = this.readExamples();
        JsonNode missing = examples.get("missing");

        this.verifyError(missing, 404, "GENERATION_JOB_NOT_FOUND", "생성 작업을 찾을 수 없어요.");
        assertThat(examples.get("outside_owner_scope")).isEqualTo(missing);
        this.verifyCommonError(examples.get("invalid_id"), ErrorCode.INVALID_REQUEST);
        this.verifyCommonError(examples.get("internal_error"), ErrorCode.INTERNAL_ERROR);
    }

    private JsonNode readExamples() throws IOException {
        try (InputStream stream = this.getClass().getResourceAsStream(
                "/contracts/generation-job-status-examples.json")) {
            assertThat(stream).isNotNull();
            JsonNode examples = JsonMapper.builder().build().readTree(stream);
            assertThat(examples.propertyNames()).containsExactlyInAnyOrder(
                    "queued", "running", "connection_failure", "usage_limit_failure",
                    "generation_failure", "applied", "edit_conflict", "missing",
                    "outside_owner_scope", "invalid_id", "internal_error");
            return examples;
        }
    }

    private JsonNode verifyEnvelope(JsonNode example, int status) {
        assertThat(example.propertyNames()).containsExactlyInAnyOrder("http_status", "body");
        assertThat(example.get("http_status").isInt()).isTrue();
        assertThat(example.get("http_status").intValue()).isEqualTo(status);
        JsonNode body = example.get("body");
        assertThat(body.propertyNames()).containsExactlyInAnyOrder("error", "error_message", "response");
        return body;
    }

    private JsonNode verifyJob(JsonNode example, String status, String... stateFields) {
        JsonNode body = this.verifyEnvelope(example, 200);
        assertThat(body.get("error").isNull()).isTrue();
        assertThat(body.get("error_message").isNull()).isTrue();

        JsonNode job = body.get("response");
        Set<String> expectedFields = new HashSet<>(JOB_FIELDS);
        expectedFields.addAll(Set.of(stateFields));
        assertThat(job.propertyNames()).containsExactlyInAnyOrderElementsOf(expectedFields);
        assertThat(job.get("status").asString()).isEqualTo(status);

        String jobId = job.get("job_id").asString();
        assertThat(UUID.fromString(jobId).toString()).isEqualTo(jobId);
        assertThat(job.get("document_id").isIntegralNumber()).isTrue();
        assertThat(job.get("document_id").canConvertToLong()).isTrue();
        assertThat(job.get("document_id").longValue()).isPositive();
        String updatedAt = job.get("requested_document_updated_at").asString();
        assertThat(updatedAt).endsWith("Z");
        Instant.parse(updatedAt);

        JsonNode targets = job.get("targets");
        assertThat(targets.isArray()).isTrue();
        assertThat(targets.size()).isPositive();
        String idField = targets.get(0).has("block_id") ? "block_id" : "paragraph_id";
        Set<JsonNode> seenTargets = new HashSet<>();
        int previousPageNumber = 0;
        for (JsonNode target : targets) {
            assertThat(target.propertyNames()).containsExactlyInAnyOrder("page_number", idField);
            assertThat(target.get("page_number").isInt()).isTrue();
            assertThat(target.get("page_number").intValue()).isPositive().isGreaterThanOrEqualTo(previousPageNumber);
            assertThat(target.get(idField).isInt()).isTrue();
            assertThat(target.get(idField).intValue()).isPositive();
            assertThat(seenTargets.add(target)).isTrue();
            previousPageNumber = target.get("page_number").intValue();
        }
        return job;
    }

    private void verifyFailure(JsonNode example, String code, String message) {
        JsonNode failure = this.verifyJob(example, "FAILED", "failure").get("failure");
        assertThat(failure.propertyNames()).containsExactlyInAnyOrder("code", "message");
        assertThat(failure.get("code").asString()).isEqualTo(code);
        assertThat(failure.get("message").asString()).isEqualTo(message);
    }

    private void verifyResult(JsonNode example, String applicationStatus, String idField) {
        JsonNode job = this.verifyJob(example, "SUCCEEDED", "result");
        JsonNode targets = job.get("targets");
        JsonNode result = job.get("result");
        assertThat(result.propertyNames()).containsExactlyInAnyOrder("application_status", "drafts");
        assertThat(result.get("application_status").asString()).isEqualTo(applicationStatus);
        JsonNode drafts = result.get("drafts");
        assertThat(drafts.isArray()).isTrue();
        assertThat(drafts.size()).isEqualTo(targets.size());
        for (int index = 0; index < drafts.size(); index++) {
            JsonNode draft = drafts.get(index);
            assertThat(draft.propertyNames()).containsExactlyInAnyOrder("target", "content");
            assertThat(draft.get("target").has(idField)).isTrue();
            assertThat(draft.get("target")).isEqualTo(targets.get(index));
            assertThat(draft.get("content").isString()).isTrue();
        }
    }

    private void verifyCommonError(JsonNode example, ErrorCode errorCode) {
        this.verifyError(example, errorCode.getStatus().value(), errorCode.name(), errorCode.getUserMessage());
    }

    private void verifyError(JsonNode example, int status, String code, String message) {
        JsonNode body = this.verifyEnvelope(example, status);
        assertThat(body.get("error").asString()).isEqualTo(code);
        assertThat(body.get("error_message").asString()).isEqualTo(message);
        assertThat(body.get("response").isNull()).isTrue();
    }
}

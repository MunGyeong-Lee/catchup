package com.moon.catchup.domain.generation;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.moon.catchup.domain.BaseEntity;
import com.moon.catchup.domain.guid.GuidType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 접수 시 확정한 생성 입력과 작업의 실행 결과를 PostgreSQL에 보관한다.
 *
 * <p>가이드 삭제 시 FK만 비우고 삭제 직전 제목과 접수 당시의 문서 ID를 유지한다. 입력 복사본과 결과를
 * 복원할 수 있다. 요청자 UUID는 신뢰된 내부 호출자가 결정한다. 로컬 설치의 서버 관리
 * localUserId를 사용할 수 있으며, 운영 사용자 인증과 조회 권한 검증은 호출 계층에서 정한다.
 */
@Entity
@Table(name = "generation_jobs")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GenerationJobEntity extends BaseEntity {
    private static final JsonMapper JSON_MAPPER = JsonMapper.shared();
    private static final TypeReference<List<String>> DRAFT_CONTENTS_TYPE = new TypeReference<>() {};

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "job_id")
    private UUID jobId;

    @Column(name = "guid_id", updatable = false)
    private Long guidId;

    @Column(name = "guid_title", nullable = false, updatable = false)
    private String guidTitle;

    @Column(name = "event_id", nullable = false)
    private long eventId;

    @Column(name = "requester_id", nullable = false, updatable = false)
    private UUID requesterId;

    @Column(name = "connection_id", nullable = false, updatable = false)
    private UUID connectionId;

    @Column(name = "requested_document_updated_at", nullable = false, updatable = false)
    private Instant requestedDocumentUpdatedAt;

    @Getter(AccessLevel.NONE)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "input_snapshot", nullable = false, updatable = false)
    private String inputSnapshot;

    @Getter(AccessLevel.NONE)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "target_key", nullable = false, updatable = false)
    private String targetKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private GenerationJobStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "application_status")
    private GenerationJobApplicationStatus applicationStatus;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "draft_evidence")
    private List<GenerationEvidenceVo> evidenceList;

    @Getter(AccessLevel.NONE)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "draft_contents")
    private String draftContents;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_reason")
    private GenerationJobFailureReason failureReason;

    @Getter(AccessLevel.NONE)
    @Version
    @Column(name = "revision", nullable = false)
    private Long revision;

    /**
     * 검증한 입력 복사본과 고정 연결로 대기 작업을 만들고 대상 집합을 정규화한다.
     *
     * @param requesterId 신뢰된 내부 호출자가 결정한 요청자 UUID
     * @param connectionId 접수 시 선택한 연결 UUID
     * @param input 동일 가이드 저장 상태에서 구성한 불변 복사본
     * @throws IllegalArgumentException 가이드 식별자 또는 대상 목록이 올바르지 않은 경우
     * @throws NullPointerException 필수 식별자, 입력 또는 기준 수정 시각이 없는 경우
     */
    public GenerationJobEntity(UUID requesterId, UUID connectionId, GenerationInputVo input) {
        this.requesterId = Objects.requireNonNull(requesterId);
        this.connectionId = Objects.requireNonNull(connectionId);
        this.guidId = input.getDocumentId();
        this.guidTitle = Objects.requireNonNull(input.getTitle());
        this.requestedDocumentUpdatedAt = Objects.requireNonNull(input.getRequestedDocumentUpdatedAt());
        List<GenerationTargetVo> targetList = input.getTargetList().stream()
                .map(target -> target.getCurrent().getPosition()).toList();
        if (this.guidId <= 0 || targetList.isEmpty() || new HashSet<>(targetList).size() != targetList.size()) {
            throw new IllegalArgumentException("A valid document and distinct generation targets are required.");
        }
        boolean coverLetter = input.getGuidType() == GuidType.COVER_LETTER;
        List<String> targetKeyList = targetList.stream().map(target -> targetKey(target, coverLetter)).sorted().toList();
        this.targetKey = JSON_MAPPER.writeValueAsString(targetKeyList);
        this.inputSnapshot = JSON_MAPPER.writeValueAsString(input);
        this.status = GenerationJobStatus.QUEUED;
    }

    /**
     * 상세 상태 API가 사용할 접수 당시의 문서 식별자를 읽는다.
     * @return 가이드 삭제 후에도 입력 복사본에 남은 식별자
     */
    public long getDocumentId() {
        return this.guidId == null ? this.getInput().getDocumentId() : this.guidId;
    }

    /**
     * 작업 상태 전이와 함께 커밋할 이벤트 순번을 지정한다.
     * @param eventId DB 시퀀스로 발급한 양수 순번
     * @throws IllegalArgumentException 이전 순번과 같거나 작을 때
     */
    public void assignEventId(long eventId) {
        if (eventId <= this.eventId) {
            throw new IllegalArgumentException("Generation event ID must increase.");
        }
        this.eventId = eventId;
    }

    /**
     * 가이드 또는 소스를 다시 조회하지 않고 접수 시점의 생성 입력을 복원한다.
     * @return 저장 순서와 내용이 보존된 불변 생성 입력
     */
    public GenerationInputVo getInput() {
        return JSON_MAPPER.readValue(this.inputSnapshot, GenerationInputVo.class);
    }

    /**
     * 성공 상태의 대상별 초안 본문을 입력 대상 목록과 같은 순서로 복원한다.
     * @return 불변 초안 목록 또는 성공 결과가 없으면 빈 목록
     */
    public List<String> getDraftContentList() {
        return this.draftContents == null ? List.of()
                : List.copyOf(JSON_MAPPER.readValue(this.draftContents, DRAFT_CONTENTS_TYPE));
    }

    /**
     * 대기 작업의 실행 상태를 기록한다.
     * @throws IllegalStateException 대기 상태가 아닌 경우
     */
    public void markRunning() {
        this.requireStatus(GenerationJobStatus.QUEUED);
        this.status = GenerationJobStatus.RUNNING;
    }

    /**
     * 성공 결과와 같은 트랜잭션에서 대상별 출처를 보관한다.
     * @param evidenceList 대상 순서의 근거
     * @throws IllegalArgumentException 근거 수가 대상 수와 다른 경우
     * @throws IllegalStateException 실행 중인 작업이 아닌 경우
     */
    public void recordEvidence(List<GenerationEvidenceVo> evidenceList) {
        this.requireStatus(GenerationJobStatus.RUNNING);
        if (evidenceList.size() != this.getInput().getTargetList().size()) {
            throw new IllegalArgumentException("Evidence count must match the generation targets.");
        }
        this.evidenceList = List.copyOf(evidenceList);
    }

    /**
     * 실행 작업에 검증된 전체 대상 초안과 반영 결과를 기록한다.
     *
     * <p>{@link GenerationJobApplicationStatus#APPLIED 반영 성공}은 가이드 변경과 같은 트랜잭션에서 기록해야 한다.
     *
     * @param applicationStatus 가이드 반영 결과
     * @param draftContentList 입력 대상과 같은 순서의 검증된 본문 목록
     * @throws IllegalArgumentException 본문 수가 대상 수와 다른 경우
     * @throws IllegalStateException 실행 중인 작업이 아닌 경우
     * @throws NullPointerException 반영 상태, 본문 목록 또는 항목이 없는 경우
     */
    public void markSucceeded(GenerationJobApplicationStatus applicationStatus, List<String> draftContentList) {
        this.requireStatus(GenerationJobStatus.RUNNING);
        Objects.requireNonNull(applicationStatus);
        List<String> validatedContentList = List.copyOf(draftContentList);
        if (validatedContentList.size() != this.getInput().getTargetList().size()) {
            throw new IllegalArgumentException("Draft count must match the generation targets.");
        }
        this.draftContents = JSON_MAPPER.writeValueAsString(validatedContentList);
        this.applicationStatus = applicationStatus;
        this.status = GenerationJobStatus.SUCCEEDED;
    }

    /**
     * 실행 작업에 {@link GenerationJobFailureReason 고정 실패 분류}를 기록한다.
     * @param failureReason 사용자에게 공개할 실패 분류
     * @throws IllegalStateException 실행 중인 작업이 아닌 경우
     * @throws NullPointerException 실패 분류가 없는 경우
     */
    public void markFailed(GenerationJobFailureReason failureReason) {
        this.requireStatus(GenerationJobStatus.RUNNING);
        this.failureReason = Objects.requireNonNull(failureReason);
        this.status = GenerationJobStatus.FAILED;
    }

    /**
     * 현재 작업에 요청한 상태 전이를 적용할 수 있는지 확인한다.
     * @param expectedStatus 상태 전이에 필요한 현재 상태
     * @throws IllegalStateException 현재 상태가 기대 상태와 다른 경우
     */
    private void requireStatus(GenerationJobStatus expectedStatus) {
        if (this.status != expectedStatus) {
            throw new IllegalStateException("Generation job must be " + expectedStatus + '.');
        }
    }

    /**
     * #18의 대상 종류와 양의 위치 식별자를 중복 검사에 사용할 문자열로 만든다.
     * @param target 검사할 대상 위치
     * @param coverLetter 자기소개서 가이드 여부
     * @return 페이지, 종류, 대상 식별자가 포함된 키
     * @throws IllegalArgumentException 가이드 유형과 대상 종류가 다르거나 식별자가 양수가 아닌 경우
     */
    private static String targetKey(GenerationTargetVo target, boolean coverLetter) {
        Integer targetId = coverLetter ? target.getParagraphId() : target.getBlockId();
        Integer otherId = coverLetter ? target.getBlockId() : target.getParagraphId();
        if (target.getPageNumber() <= 0 || targetId == null || targetId <= 0 || otherId != null) {
            throw new IllegalArgumentException("Generation target does not match the document type or position.");
        }
        return target.getPageNumber() + (coverLetter ? ":paragraph:" : ":block:") + targetId;
    }
}

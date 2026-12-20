package com.moon.catchup.repository.generation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobSummaryVo;
import com.moon.catchup.repository.OwnedRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

/**
 * 생성 작업의 접수 기록과 실행 결과를 UUID로 저장하고 복원한다.
 *
 * <p>같은 요청자, 가이드, 대상 집합의 활성 작업은 PostgreSQL 부분 유일 인덱스로 제한한다.
 * 동시에 제출되어도 DB에서 중복을 판정하며 종료된 작업의 기록은 유지된다.
 */
public interface GenerationJobRepository extends JpaRepository<GenerationJobEntity, UUID> {
    /**
     * 다른 사람의 입력 스냅샷과 초안을 메모리에 읽지 않도록 요청자까지 조회 조건에 넣는다.
     * @param jobId 작업 식별자
     * @param requesterId 로그인 계정
     * @return 해당 사용자가 접수한 작업
     */
    public Optional<GenerationJobEntity> findByJobIdAndRequesterId(UUID jobId, UUID requesterId);

    /** 가이드가 삭제돼도 이력을 유지하며 AI 입력·결과 JSONB와 인증 정보는 가져오지 않는다. */
    public static final String SUMMARY = """
            SELECT new com.moon.catchup.domain.generation.GenerationJobSummaryVo(
                j.jobId, j.guidId, coalesce(g.title, j.guidTitle), j.createdAt, j.status,
                j.failureReason, j.applicationStatus, j.eventId)
            FROM GenerationJobEntity j LEFT JOIN GuidEntity g ON g.guidId = j.guidId
            AND g.ownerId IS NOT DISTINCT FROM
            """ + OwnedRepository.CURRENT_OWNER + " WHERE j.requesterId = :requesterId";

    /**
     * 작업 본문을 제외한 목록만 접수 시각과 작업 UUID 내림차순으로 조회한다.
     * @param requesterId 서버에서 확인한 요청자
     * @param pageable 페이지 범위
     * @return 본인 작업의 요약 페이지
     */
    @Query(value = SUMMARY + " ORDER BY j.createdAt DESC, j.jobId DESC",
            countQuery = "SELECT count(j) FROM GenerationJobEntity j WHERE j.requesterId = :requesterId")
    public Page<GenerationJobSummaryVo> getSummaries(UUID requesterId, Pageable pageable);

    /**
     * JPA 오프셋의 정수 범위보다 먼 페이지를 요청한 경우에 사용할 작업 개수를 센다.
     * @param requesterId 요청자
     * @return 본인 작업 수
     */
    public long countByRequesterId(UUID requesterId);

    /**
     * 첫 구독의 기준이 되는 요청자별 변경 순번을 조회한다.
     * @param requesterId 요청자
     * @return 작업이 없으면 0, 있으면 마지막 순번
     */
    @Query("SELECT coalesce(max(j.eventId), 0) FROM GenerationJobEntity j WHERE j.requesterId = :requesterId")
    public long getLastEventId(UUID requesterId);

    /**
     * 전송한 순번 이후 변경된 작업의 최신 상태만 조회해 대용량 본문과 중간 상태의 반복 전송을 피한다.
     * @param requesterId 요청자
     * @param after 클라이언트가 받은 마지막 순번
     * @param pageable 전송 한 번에 읽을 최대 건수
     * @return 변경 순번 오름차순의 상태 요약
     */
    @Query(SUMMARY + " AND j.eventId > :after ORDER BY j.eventId")
    public List<GenerationJobSummaryVo> getChanges(UUID requesterId, long after, Pageable pageable);

    /**
     * 같은 요청자와 연결에서 성공 또는 한도 초과가 확인된 작업 중 마지막 접수 건을 조회한다.
     * 재시도 중이거나 다른 이유로 실패한 작업은 한도 판단을 바꾸지 않는다.
     * 접수 시각이 같으면 작업 UUID로 정렬하고 본문과 입력 복사본은 읽지 않는다.
     * @param requesterId 로컬 설치 사용자
     * @param connectionId 현재 연결
     * @return 마지막 접수 건의 한도 초과 여부. 해당 이력이 없으면 빈 값
     */
    @Transactional(readOnly = true)
    @Query("""
            select case when job.failureReason = USAGE_LIMIT_REACHED then true else false end
            from GenerationJobEntity job
            where job.requesterId = :requesterId and job.connectionId = :connectionId
              and (job.status = SUCCEEDED or job.failureReason = USAGE_LIMIT_REACHED)
            order by job.createdAt desc, job.jobId desc
            limit 1
            """)
    public Optional<Boolean> findLatestUsageLimitReached(UUID requesterId, UUID connectionId);

    /**
     * 접수 순서의 대기 작업 한 건에 배타 잠금을 얻는다.
     *
     * <p>PostgreSQL의 SKIP LOCKED로 다른 워커가 선점 중인 행을 건너뛴다.
     * 대기 작업의 부분 인덱스 순서로 조회하며 접수 시간이 같으면 작업 UUID로 정렬한다.
     * 호출자는 같은 트랜잭션에서 실행 상태로 전환한다.
     *
     * @return 잠글 수 있는 첫 대기 작업 또는 빈 값
     */
    @NativeQuery("""
            SELECT * FROM generation_jobs
            WHERE status = 'QUEUED'
            ORDER BY created_at, job_id
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """)
    public Optional<GenerationJobEntity> findNextQueuedForUpdate();
}

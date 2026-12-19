package com.moon.catchup.repository.generation;

import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.domain.generation.GenerationJobEntity;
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

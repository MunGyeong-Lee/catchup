package com.moon.catchup.repository.generation;

import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.domain.generation.GenerationJobEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;

/**
 * 생성 작업의 접수 기록과 실행 결과를 UUID로 저장하고 복원한다.
 *
 * <p>같은 요청자, 가이드, 대상 집합의 활성 작업은 PostgreSQL 부분 유일 인덱스로 제한한다.
 * 동시에 제출되어도 DB에서 중복을 판정하며 종료된 작업의 기록은 유지된다.
 */
public interface GenerationJobRepository extends JpaRepository<GenerationJobEntity, UUID> {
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

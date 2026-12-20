package com.moon.catchup.repository.generation;

import java.util.UUID;

import com.moon.catchup.domain.generation.GenerationJobEntity;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 요청자의 작업 상태와 함께 커밋할 SSE 이벤트 번호를 발급한다. */
public interface GenerationEventRepository extends Repository<GenerationJobEntity, UUID> {
    /**
     * 요청자별 PostgreSQL 트랜잭션 잠금을 얻은 뒤 순번을 발급한다.
     *
     * <p>시퀀스만 사용하면 더 작은 번호가 뒤늦게 커밋되어 재접속 시 누락될 수 있다.
     * 상태 변경이 끝난 뒤 호출하며 트랜잭션 종료까지 같은 요청자의 다음 발급을 기다리게 한다.
     * 롤백으로 인한 번호의 빈칸은 허용한다.
     * @param requesterId 작업 소유자
     * @return 마지막으로 발급한 번호보다 큰 순번
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @NativeQuery("""
            WITH owner_lock AS MATERIALIZED (
                SELECT pg_advisory_xact_lock(hashtextextended(CAST(:requesterId AS text), 170))
            )
            SELECT nextval('generation_event_seq') FROM owner_lock
            """)
    public long nextEventId(UUID requesterId);
}

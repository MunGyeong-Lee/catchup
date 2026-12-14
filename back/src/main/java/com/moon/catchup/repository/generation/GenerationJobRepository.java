package com.moon.catchup.repository.generation;

import java.util.UUID;

import com.moon.catchup.domain.generation.GenerationJobEntity;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 생성 작업의 접수 기록과 실행 결과를 UUID로 저장하고 복원한다.
 *
 * <p>같은 요청자, 가이드, 대상 집합의 활성 작업은 PostgreSQL 부분 유일 인덱스로 제한한다.
 * 동시에 제출되어도 DB에서 중복을 판정하며 종료된 작업의 기록은 유지된다.
 */
public interface GenerationJobRepository extends JpaRepository<GenerationJobEntity, UUID> {
}

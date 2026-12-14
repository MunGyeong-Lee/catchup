package com.moon.catchup.service.generation;

import java.util.UUID;

import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 검증된 요청자와 연결 정보로 생성 입력 복사본을 대기 작업에 저장한다. */
@Service
@RequiredArgsConstructor
public class GenerationJobStorageService {
    private final GenerationJobRepository generationJobRepository;

    /**
     * 접수 트랜잭션에서 대기 작업을 저장하고 작업 UUID를 반환한다.
     *
     * <p>요청자, 가이드, 정규화한 대상 집합이 같은 대기 또는 실행 작업과는 중복된다.
     * 연결이나 가이드 기준 시각이 달라도 동일하게 판정한다. 대상 집합이 다르거나 기존 작업이
     * 종료 상태로 커밋된 뒤에는 다시 저장할 수 있다.
     *
     * @param requesterId 신뢰된 내부 호출자가 결정한 요청자 UUID
     * @param connectionId 접수 시 고정한 연결 UUID
     * @param input 검증한 가이드 기준 시각과 대상별 입력 복사본
     * @return 새 대기 작업의 UUID
     * @throws DataIntegrityViolationException 활성 중복 요청 등 DB 제약을 위반한 경우
     * @throws IllegalArgumentException 입력 가이드 식별자 또는 대상 목록이 올바르지 않은 경우
     * @throws NullPointerException 필수 식별자, 입력 또는 기준 수정 시각이 없는 경우
     */
    @Transactional
    public UUID create(UUID requesterId, UUID connectionId, GenerationInputVo input) {
        GenerationJobEntity job = new GenerationJobEntity(requesterId, connectionId, input);
        return this.generationJobRepository.saveAndFlush(job).getJobId();
    }
}

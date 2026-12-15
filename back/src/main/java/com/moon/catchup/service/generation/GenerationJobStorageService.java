package com.moon.catchup.service.generation;

import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.domain.generation.GenerationInputVo;
import com.moon.catchup.domain.generation.GenerationJobEntity;
import com.moon.catchup.domain.generation.GenerationJobFailureReason;
import com.moon.catchup.repository.generation.GenerationJobRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 가이드 생성 작업의 접수, 선점과 실패 상태를 기록한다. */
@Service
@RequiredArgsConstructor
public class GenerationJobStorageService {
    private final GenerationJobRepository generationJobRepository;
    private final ApplicationEventPublisher applicationEventPublisher;

    /**
     * 접수 트랜잭션에서 대기 작업을 저장하고 작업 UUID를 반환한다.
     *
     * <p>요청자, 가이드, 정규화한 대상 집합이 같은 대기 또는 실행 작업과는 중복된다.
     * 연결이나 가이드 기준 시각이 달라도 동일하게 판정한다. 대상 집합이 다르거나 기존 작업이
     * 종료 상태로 커밋된 뒤에는 다시 저장할 수 있다. 접수 이벤트는 커밋 이후 워커를 깨운다.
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
        UUID jobId = this.generationJobRepository.saveAndFlush(
                new GenerationJobEntity(requesterId, connectionId, input)).getJobId();
        this.applicationEventPublisher.publishEvent(new JobQueued(jobId));
        return jobId;
    }

    /**
     * 대기 작업 한 건을 선점하고 실행 상태를 독립 트랜잭션에서 커밋한다.
     *
     * @return 선점한 작업 또는 잠글 수 있는 대기 작업이 없으면 빈 값
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<GenerationJobEntity> claimNextQueued() {
        Optional<GenerationJobEntity> queuedJob = this.generationJobRepository.findNextQueuedForUpdate();
        queuedJob.ifPresent(GenerationJobEntity::markRunning);
        return queuedJob;
    }

    /**
     * 실행 실패를 독립 트랜잭션에 기록한다.
     *
     * @param jobId 선점한 작업 UUID
     * @param failureReason 공개 가능한 실패 분류
     * @throws java.util.NoSuchElementException 작업이 존재하지 않는 경우
     * @throws IllegalStateException 실행 중인 작업이 아닌 경우
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(UUID jobId, GenerationJobFailureReason failureReason) {
        this.generationJobRepository.findById(jobId).orElseThrow().markFailed(failureReason);
    }

    /**
     * 접수 커밋 후 실행기에 알릴 내부 이벤트를 나타낸다.
     *
     * @param jobId 접수된 작업 UUID
     */
    public record JobQueued(UUID jobId) {
    }
}

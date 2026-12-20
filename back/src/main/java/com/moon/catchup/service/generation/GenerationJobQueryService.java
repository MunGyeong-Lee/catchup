package com.moon.catchup.service.generation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.generation.GenerationJobStatusVo;
import com.moon.catchup.domain.generation.GenerationJobSummaryVo;
import org.springframework.data.domain.Page;

/** 로그인 사용자가 접수한 생성 작업을 조회한다. */
public interface GenerationJobQueryService {
    /** 재연결 시 한 번의 조회로 전송할 최대 작업 수 */
    public static final int EVENT_BATCH_SIZE = 100;

    /**
     * 현재 ChatGPT 연결의 변경이나 해제와 무관하게 로그인 사용자 소유의 작업 상태를 조회한다.
     * @param jobId 접수 시 발급한 작업 UUID
     * @return 접수 당시 대상과 실행 상태별 공개 결과
     * @throws ApiException 로그인 사용자 정보가 없거나 작업이 없거나 다른 요청자의 작업이면 GENERATION_JOB_NOT_FOUND
     */
    public GenerationJobStatusVo getStatus(UUID jobId);

    /**
     * 현재 로그인 사용자가 요청한 작업의 목록을 조회한다.
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 1~100 사이의 페이지 크기
     * @return 접수 시각과 작업 식별자 내림차순 페이지. 작업이 없으면 빈 페이지
     * @throws ApiException 페이지 범위가 잘못된 경우
     */
    public Page<GenerationJobSummaryVo> getPage(int pageNumber, int pageSize);

    /** @return 로그인 사용자 식별자. ChatGPT 연결 여부와 무관하다. */
    public Optional<UUID> getRequesterId();

    /**
     * 첫 구독에서 이력과 실시간 변경을 구분할 기준을 구한다.
     * @param requesterId 구독 시작 시 서버가 확인한 로그인 사용자
     * @return 현재 마지막 순번, 기록이 없으면 0
     */
    public long getLastEventId(UUID requesterId);

    /**
     * 재연결 또는 커밋 알림을 받은 구독에 보낼 요약을 조회한다.
     * @param requesterId 구독 시작 시 서버가 확인한 로그인 사용자
     * @param after 이미 전달한 마지막 순번
     * @return 작업별 최신 상태를 순번 오름차순으로 최대 100건
     */
    public List<GenerationJobSummaryVo> getChanges(UUID requesterId, long after);
}

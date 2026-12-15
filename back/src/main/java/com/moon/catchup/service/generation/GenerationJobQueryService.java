package com.moon.catchup.service.generation;

import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.generation.GenerationJobStatusVo;

/** 서버 설치 사용자가 접수한 생성 작업을 조회한다. */
public interface GenerationJobQueryService {
    /**
     * 현재 ChatGPT 연결의 변경이나 해제와 무관하게 설치 사용자 소유의 작업 상태를 조회한다.
     * @param jobId 접수 시 발급한 작업 UUID
     * @return 접수 당시 대상과 실행 상태별 공개 결과
     * @throws ApiException 설치 사용자 정보가 없거나 작업이 없거나 다른 요청자의 작업이면 GENERATION_JOB_NOT_FOUND
     */
    public GenerationJobStatusVo getStatus(UUID jobId);
}

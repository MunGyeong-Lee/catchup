package com.moon.catchup.service.guid;

import com.moon.catchup.domain.guid.JobAnalysisVo;

/** 지원회사 공고와 현재 사용자의 사실 자료를 비교한다. */
public interface JobMatchingService {
    /**
     * 명시적인 요청마다 공고만 분석하고 블록별 추천을 계산한다. 저장된 소재는 변경하지 않는다.
     * @param companyId 현재 사용자 지원회사 식별자
     * @param blockTitle 블록명 또는 문항. 서버에서만 사용한다.
     * @return 공고 조건과 일치 소스
     */
    public JobAnalysisVo analyze(long companyId, String blockTitle);
}

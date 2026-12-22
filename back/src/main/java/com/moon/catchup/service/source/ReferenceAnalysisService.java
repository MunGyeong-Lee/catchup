package com.moon.catchup.service.source;

import java.util.Map;
import java.util.UUID;

import com.moon.catchup.domain.source.ReferenceAnalysisVo;

/** 본인 소유 레퍼런스의 분석 상태와 편집본을 관리한다. */
public interface ReferenceAnalysisService {

    /**
     * 레퍼런스 분석 조회
     * <p>같은 규격에서는 조회로 재시도하지 않는다. 이전 규격은 새 분석을 예약한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @return 현재 분석 상태 및 결과
     */
    public ReferenceAnalysisVo get(long sourceId);

    /**
     * 레퍼런스 분석 편집
     * <p>진행 중이거나 실패해도 수동 편집본을 저장한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @param edit 다섯 항목의 전체 편집본
     * @return 현재 분석 상태 및 결과
     */
    public ReferenceAnalysisVo update(long sourceId, Map<String, String> edit);

    /**
     * 레퍼런스 재분석
     * <p>진행 중이면 중복 호출하지 않는다. 성공한 편집본은 유지한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @return 현재 분석 상태 및 결과
     */
    public ReferenceAnalysisVo retry(long sourceId);

    /**
     * 레퍼런스 분석 결과 적용
     * <p>조회한 작업의 성공 결과로 편집본을 교체한다.
     * @param sourceId 레퍼런스 소스 식별자
     * @param job 적용할 분석 작업 식별자
     * @return 현재 분석 상태 및 결과
     */
    public ReferenceAnalysisVo apply(long sourceId, UUID job);
}

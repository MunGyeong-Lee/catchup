package com.moon.catchup.service.guid;

import java.time.Instant;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.guid.GuidVersionSummaryVo;
import com.moon.catchup.domain.guid.GuidVo;
import org.springframework.data.domain.Page;

/** 가이드의 버전 이력과 특정 버전의 조회 및 복원 계약을 정의한다. */
public interface GuidVersionService {
    /**
     * 가이드의 이력을 최신 버전부터 조회한다.
     * @param guidId 가이드 식별자
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 1~100 사이의 페이지 크기
     * @return 버전 요약 페이지
     * @throws ApiException 가이드가 없거나 페이지 범위가 잘못된 경우
     */
    public Page<GuidVersionSummaryVo> list(long guidId, int pageNumber, int pageSize);

    /**
     * 해당 가이드가 소유한 버전만 상세 조회한다.
     * @param guidId 가이드 식별자
     * @param versionId 버전 식별자
     * @return 저장 당시의 가이드
     * @throws ApiException 가이드 또는 버전이 없는 경우
     */
    public GuidVo get(long guidId, long versionId);

    /**
     * 현재 문서의 수정 시각을 확인하고 선택 버전을 새 이력으로 복원한다.
     * <p>사본은 저장 당시의 본문을 유지하고 응답에서 삭제된 소스 연결을 제외한다.
     * @param guidId 가이드 식별자
     * @param versionId 복원할 버전 식별자
     * @param expectedUpdatedAt 현재 가이드를 마지막으로 조회한 수정 시각
     * @return 복원된 가이드. 현재 내용과 같으면 이력과 수정 시각을 유지한다.
     * @throws ApiException 가이드, 버전이나 원본 파일이 없거나 수정 시각이 일치하지 않는 경우
     */
    public GuidVo restore(long guidId, long versionId, Instant expectedUpdatedAt);
}

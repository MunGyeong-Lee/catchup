package com.moon.catchup.service.guid;

import java.time.Instant;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.guid.CompanyChangeVo;

/** 본인 문서를 독립적으로 복제하고 사본의 지원회사를 교체한다. */
public interface DocumentCopyService {
    /**
     * 원본 잠금 안에서 현재 파일과 최초 이력을 함께 저장한다.
     * @param documentId 원본 문서
     * @param updatedAt 목록에서 확인한 수정 시각
     * @return 새 문서 ID
     * @throws ApiException 원본 누락, 경합 또는 파일 복사 실패
     */
    public long create(long documentId, Instant updatedAt);

    /**
     * 사본과 사실 소스를 잠그고 검토한 시각이 일치할 때만 해당 소스의 승인을 새 버전에 기록한다.
     * @param documentId 사본
     * @param sourceId 연결된 사실 소스
     * @param updatedAt 사본 수정 시각
     * @param sourceUpdatedAt 확인한 소스 수정 시각
     * @return 사본의 저장 시각
     * @throws ApiException 소유권, 연결 또는 기준 시각 불일치
     */
    public Instant approveFact(long documentId, long sourceId, Instant updatedAt, Instant sourceUpdatedAt);

    /**
     * 선택한 회사와 위치만 변경하고 해당 위치의 계획 근거를 새로 수락한 추천으로 제한한다.
     * @param documentId 사본
     * @param req 검토한 회사와 추천 및 변경 위치
     * @return 선택 생성에 사용할 기준 시각
     * @throws ApiException 소유권, 회사, 위치 또는 기준 시각 불일치
     */
    public Instant updateCompany(long documentId, CompanyChangeVo req);
}

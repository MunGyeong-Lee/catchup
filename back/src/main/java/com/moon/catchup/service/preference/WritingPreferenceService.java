package com.moon.catchup.service.preference;

import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.controller.preference.dto.WritingPreferenceRequest;
import com.moon.catchup.domain.preference.WritingPreferenceVo;

/** 현재 계정의 설정만 조회하고 교체한다. */
public interface WritingPreferenceService {
    /** 삭제·유형 변경된 연결을 제외한다.
     * @param revision 문서 화면에서 본 버전 또는 null
     * @return 문서에 복사할 설정
     * @throws ApiException 화면을 연 뒤 설정이 달라진 경우
     */
    public WritingPreferenceVo get(UUID revision);

    /** 계정 잠금 후 버전과 소유권, 유형을 검사해 전체 교체한다.
     * @param req 새 설정
     * @return 교체 결과
     * @throws ApiException 버전 충돌 또는 잘못된 연결
     */
    public WritingPreferenceVo update(WritingPreferenceRequest req);
}

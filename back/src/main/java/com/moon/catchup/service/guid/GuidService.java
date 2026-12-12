package com.moon.catchup.service.guid;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;

/** 템플릿에 맞게 검증한 가이드를 등록한다. */
public interface GuidService {
    /**
     * 선택한 템플릿과 작성 설정을 작성 중 가이드로 저장한다.
     *
     * @param req Bean Validation을 통과한 가이드 등록 요청
     * @return 등록한 가이드 식별자
     * @throws ApiException 템플릿 또는 소스가 없거나 유형과 작성 위치가 유효하지 않은 경우
     */
    public long create(GuidCreateRequest req);
}

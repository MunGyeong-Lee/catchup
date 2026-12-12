package com.moon.catchup.service.guid;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.domain.guid.GuidSummaryVo;
import org.springframework.data.domain.Page;

/** 가이드 등록과 목록 조회를 제공한다. */
public interface GuidService {
    /**
     * 가이드 요약을 생성 시각 내림차순으로 페이지 조회한다.
     *
     * <p>생성 시각이 같으면 가이드 식별자 내림차순으로 정렬한다.
     * 조회 결과가 없거나 마지막 페이지를 지나면 전체 건수와 빈 항목을 반환한다.
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 페이지당 항목 수 (1~100)
     * @return 가이드 요약 페이지
     * @throws ApiException 페이지 번호 또는 크기가 허용 범위를 벗어난 경우
     */
    public Page<GuidSummaryVo> list(int pageNumber, int pageSize);

    /**
     * 선택한 템플릿과 작성 설정을 작성 중 가이드로 저장한다.
     *
     * @param req Bean Validation을 통과한 가이드 등록 요청
     * @return 등록한 가이드 식별자
     * @throws ApiException 템플릿 또는 소스가 없거나 유형과 작성 위치가 유효하지 않은 경우
     */
    public long create(GuidCreateRequest req);
}

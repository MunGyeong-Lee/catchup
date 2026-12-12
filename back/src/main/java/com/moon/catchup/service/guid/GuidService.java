package com.moon.catchup.service.guid;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.controller.guid.dto.GuidUpdateRequest;
import com.moon.catchup.domain.guid.GuidSummaryVo;
import com.moon.catchup.domain.guid.GuidVo;
import org.springframework.data.domain.Page;

/** 가이드 등록, 조회, 수정과 삭제를 제공한다. */
public interface GuidService {
    /**
     * 가이드 식별자로 저장된 상세 내용을 조회한다.
     *
     * <p>읽기 전용 트랜잭션에서 저장된 템플릿 복사본과 작성 설정을
     * 가이드 유형에 맞게 저장 순서대로 복원한다. 기존 소스 객체에서는 식별자만
     * 읽으며, 원본 템플릿과 소스를 다시 조회하지 않는다.
     *
     * @param guidId 조회할 가이드 식별자
     * @return 저장된 가이드 메타데이터와 복원한 콘텐츠
     * @throws ApiException 가이드가 존재하지 않는 경우 (GUID_NOT_FOUND)
     */
    public GuidVo get(long guidId);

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

    /**
     * 저장된 가이드의 제목과 작성 설정을 수정한다.
     *
     * <p>저장된 가이드 유형과 원본 템플릿 유형을 확인한 뒤 현재 원본의 페이지·블록·문단을
     * 기준으로 작성 위치와 순서를 검증한다. 소재와 문체도 검증하고 템플릿 복사본과 작성 설정을
     * 한 트랜잭션에서 함께 저장한다. 제목, 템플릿 구조와 작성 설정이 같으면 기존 JSONB와
     * 수정 시각을 유지한다. 작성 설정 비교에는 기존 소스 객체를 식별자로 복원한 값을 사용한다.
     *
     * @param guidId 수정할 가이드 식별자
     * @param req Bean Validation을 통과한 가이드 수정 요청
     * @throws ApiException 가이드, 원본 템플릿 또는 선택한 소스가 없거나 유형과 작성 위치가 유효하지 않은 경우
     */
    public void update(long guidId, GuidUpdateRequest req);

    /**
     * 식별자로 대상 가이드를 삭제한다.
     *
     * <p>쓰기 트랜잭션에서 대상 가이드 행만 삭제하여 원본 템플릿, 참조 소스와 첨부파일,
     * 다른 가이드를 보존한다. 같은 가이드에 대한 동시 삭제는 한 건만 성공한다.
     *
     * @param guidId 삭제할 가이드 식별자
     * @throws ApiException 대상이 처음부터 없거나 이미 삭제된 경우 (GUID_NOT_FOUND)
     */
    public void delete(long guidId);
}

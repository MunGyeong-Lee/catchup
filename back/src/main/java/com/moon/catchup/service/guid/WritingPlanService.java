package com.moon.catchup.service.guid;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.controller.guid.dto.DocumentDraftRequest;
import com.moon.catchup.controller.guid.dto.WritingPlanRequest;
import com.moon.catchup.domain.guid.WritingPlanVo;

/** 저장된 문서를 기준으로 작성 계획을 검토하고 확정한다. */
public interface WritingPlanService {
    /**
     * 트랜잭션 전에 항목을 설계한다. 수동 시작은 연결을 사용하지 않는다.
     * <p>레퍼런스를 지정하면 범위별 분석을 사용해 유형을 유지하고 빈 페이지와 작성 규칙을 함께 제안한다.
     * 개인 기본값은 문서에서 지정하지 않은 필드에 적용한다. 참조 ID와 원문을 설계 지침에 넣지 않는다.
     * 설계 중 설정이 변경되거나 제안에 실패하면 저장하지 않고 사용자의 다음 요청을 기다린다.
     * @param req 공통 작성 조건
     * @return 새 문서 식별자
     * @throws ApiException 구조 또는 소재 검증 실패
     */
    public long createDraft(DocumentDraftRequest req);

    /**
     * 수동 편집용 계획 또는 저장하지 않은 AI 제안을 만든다.
     * @param documentId 본인 문서
     * @param suggest 명시적으로 AI 제안을 요청했는지 여부
     * @return 문서 시각과 위치별 작성 계획
     */
    public WritingPlanVo get(long documentId, boolean suggest);

    /**
     * 검토한 버전의 위치와 소재를 다시 확인한 뒤 계획만 이력에 저장한다.
     * @param documentId 본인 문서
     * @param request 검토한 계획
     * @throws ApiException 버전 충돌 또는 허용되지 않은 위치나 소재
     */
    public void update(long documentId, WritingPlanRequest request);
}

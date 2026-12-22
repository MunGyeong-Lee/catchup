package com.moon.catchup.service.guid;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.controller.guid.dto.WritingPlanRequest;
import com.moon.catchup.domain.guid.WritingPlanVo;

/** 저장된 문서를 기준으로 작성 계획을 검토하고 확정한다. */
public interface WritingPlanService {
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

package com.moon.catchup.service.template;

import java.util.List;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.template.ReferenceTemplateVo;
import com.moon.catchup.domain.template.TemplateDocumentType;

/** 소유자별 레퍼런스 분석으로 재사용 가능한 빈 작성 영역을 제안한다. */
public interface ReferenceTemplateService {
    /**
     * 편집본을 우선하고 범위에 맞는 분석 항목만 현재 연결로 한 번 전달한다.
     * @param referenceList 중복 없는 본인 레퍼런스 ID
     * @param type 명시한 유형 또는 자동 추천 시 null
     * @param rules 사용자 작성 지침
     * @return 저장하지 않은 편집 구조
     * @throws ApiException 자료, 분석, 연결 또는 제안 검증 실패
     */
    public ReferenceTemplateVo suggest(List<Long> referenceList, TemplateDocumentType type, String rules);
}

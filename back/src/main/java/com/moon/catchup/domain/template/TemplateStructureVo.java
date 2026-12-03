package com.moon.catchup.domain.template;

import java.util.Map;

/** 문서 유형에 맞는 템플릿 편집 구조를 나타낸다. */
public sealed interface TemplateStructureVo permits GridTemplateStructureVo, ParagraphTemplateStructureVo {
    /**
     * 편집 구조를 기존 JSONB 저장 필드로 변환한다.
     *
     * @return 페이지 순서를 보존한 편집 구조 맵
     */
    public Map<String, Object> toStoredFields();
}

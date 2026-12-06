package com.moon.catchup.domain.template;

import lombok.Getter;

/** 템플릿 수정에 사용할 문서 유형, 제목과 전체 편집 구조를 담는다. */
@Getter
public final class TemplateUpdateVo {
    private final TemplateDocumentType documentType;
    private final String title;
    private final TemplateStructureUpdateVo structure;

    /**
     * 수정 입력의 문서 유형과 교체할 내용을 초기화한다.
     *
     * @param documentType 수정 입력에 지정한 문서 유형
     * @param title 교체할 제목
     * @param structure 교체할 전체 편집 구조
     */
    private TemplateUpdateVo(TemplateDocumentType documentType, String title, TemplateStructureUpdateVo structure) {
        this.documentType = documentType;
        this.title = title;
        this.structure = structure;
    }

    /**
     * 문서 유형과 교체할 제목 및 편집 구조로 수정 값을 만든다.
     *
     * @param documentType 수정 입력에 지정한 문서 유형
     * @param title 교체할 제목
     * @param structure 교체할 전체 편집 구조
     * @return 템플릿 수정 값
     */
    public static TemplateUpdateVo of(TemplateDocumentType documentType, String title, TemplateStructureUpdateVo structure) {
        return new TemplateUpdateVo(documentType, title, structure);
    }
}

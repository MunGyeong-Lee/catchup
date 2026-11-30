package com.moon.catchup.domain.template;

import java.time.Instant;

import lombok.Getter;

/** 템플릿 목록 조회에 필요한 식별자, 제목, 문서 유형과 등록 시각을 담는다. */
@Getter
public final class TemplateSummaryVo {
    private final Long templateId;
    private final String title;
    private final TemplateDocumentType documentType;
    private final Instant createdAt;

    /**
     * 조회한 템플릿 엔티티에서 목록 요약을 초기화한다.
     * @param template 저장소에서 조회한 템플릿 엔티티
     */
    private TemplateSummaryVo(TemplateEntity template) {
        this.templateId = template.getId();
        this.title = template.getTitle();
        this.documentType = template.getDocumentType();
        this.createdAt = template.getCreatedAt();
    }

    /**
     * 조회한 엔티티에서 목록에 표시할 요약을 만든다.
     * @param template 저장소에서 조회한 템플릿 엔티티
     * @return 템플릿 목록 요약
     */
    public static TemplateSummaryVo from(TemplateEntity template) {
        return new TemplateSummaryVo(template);
    }
}

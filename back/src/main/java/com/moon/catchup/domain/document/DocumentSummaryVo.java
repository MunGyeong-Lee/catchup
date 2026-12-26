package com.moon.catchup.domain.document;

import java.time.Instant;

import lombok.Getter;

/** 문서 목록 항목 정보를 보관한다. */
@Getter
public final class DocumentSummaryVo {
    private final Long documentId;
    private final String title;
    private final DocumentType documentType;
    private final Long templateId;
    private final Long revision;
    private final Instant updatedAt;

    private DocumentSummaryVo(DocumentEntity entity) {
        this.documentId = entity.getId();
        this.title = entity.getTitle();
        this.documentType = entity.getDocumentType();
        this.templateId = entity.getTemplateId();
        this.revision = entity.getRevision();
        this.updatedAt = entity.getUpdatedAt();
    }

    /** 문서 목록 항목 정보를 변환한다.
     * @param entity 저장된 엔티티
     * @return 문서 목록 항목
     */
    public static DocumentSummaryVo from(DocumentEntity entity) {
        return new DocumentSummaryVo(entity);
    }
}

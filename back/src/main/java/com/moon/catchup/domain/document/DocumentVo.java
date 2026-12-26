package com.moon.catchup.domain.document;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 문서 상세 정보를 보관한다. */
@Getter
public final class DocumentVo {
    private final Long documentId;
    private final String title;
    private final DocumentType documentType;
    private final Long templateId;
    private final Long revision;
    private final Instant updatedAt;
    private final Map<String, Object> content;
    private final List<Long> sourceIds;

    private DocumentVo(DocumentEntity entity, List<Long> sourceIds) {
        this.documentId = entity.getId();
        this.title = entity.getTitle();
        this.documentType = entity.getDocumentType();
        this.templateId = entity.getTemplateId();
        this.revision = entity.getRevision();
        this.updatedAt = entity.getUpdatedAt();
        this.content = entity.getContent();
        this.sourceIds = List.copyOf(sourceIds);
    }

    /** 문서 상세 정보를 변환한다.
     * @param entity 저장된 엔티티
     * @param sourceIds 연결 순서의 소스 식별자
     * @return 문서 상세
     */
    public static DocumentVo from(DocumentEntity entity, List<Long> sourceIds) {
        return new DocumentVo(entity, sourceIds);
    }
}

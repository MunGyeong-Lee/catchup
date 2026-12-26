package com.moon.catchup.domain.document;

import java.time.Instant;
import java.util.Map;

import lombok.Getter;

/** 자유배치 템플릿 조회 결과를 보관한다. */
@Getter
public final class DocumentTemplateVo {
    /** 템플릿 식별자 */
    private final Long templateId;

    /** 템플릿 제목 */
    private final String title;

    /** 자기소개서를 제외한 문서 유형 */
    private final DocumentType documentType;

    /** schemaVersion 1의 페이지와 블록 배열, A4 여백 안쪽 mm 좌표, 색상과 글꼴 및 빈 표 */
    private final Map<String, Object> structure;

    /** 수정·삭제 시 확인하는 버전 */
    private final Long revision;

    /** 마지막 변경 시각 */
    private final Instant updatedAt;

    private DocumentTemplateVo(DocumentTemplateEntity entity) {
        this.templateId = entity.getId();
        this.title = entity.getTitle();
        this.documentType = entity.getDocumentType();
        this.structure = entity.getContent();
        this.revision = entity.getRevision();
        this.updatedAt = entity.getUpdatedAt();
    }

    /** 조회한 템플릿을 변환한다.
     * @param entity 소유권을 확인한 템플릿
     * @return 템플릿 조회 값 */
    public static DocumentTemplateVo from(DocumentTemplateEntity entity) {
        return new DocumentTemplateVo(entity);
    }
}

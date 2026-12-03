package com.moon.catchup.domain.template;

import java.time.Instant;
import java.util.Map;

import lombok.Getter;

/**
 * 등록 입력 또는 조회 결과의 템플릿 값을 담는다.
 *
 * <p>편집 구조는 문서 유형에 맞는 구조 VO로 보관한다. 엔티티를 읽거나 만들 때
 * JSONB 필드 맵과 편집 구조를 변환한다.
 */
@Getter
public final class TemplateVo {
    private final Long templateId;
    private final TemplateDocumentType documentType;
    private final String title;
    private final TemplateStructureVo structure;
    private final Instant createdAt;

    /**
     * 등록할 템플릿의 값과 구조를 초기화한다.
     *
     * @param documentType 문서 유형
     * @param title 템플릿 제목
     * @param structure 문서 유형에 맞는 편집 구조
     */
    private TemplateVo(TemplateDocumentType documentType, String title, TemplateStructureVo structure) {
        this.templateId = null;
        this.documentType = documentType;
        this.title = title;
        this.structure = structure;
        this.createdAt = null;
    }

    /**
     * 검증된 편집 구조로 등록용 템플릿을 만든다.
     *
     * @param documentType 문서 유형
     * @param title 템플릿 제목
     * @param structure 문서 유형에 맞는 편집 구조
     * @return 등록용 템플릿
     */
    public static TemplateVo of(TemplateDocumentType documentType, String title, TemplateStructureVo structure) {
        return new TemplateVo(documentType, title, structure);
    }

    /**
     * 조회한 엔티티의 메타데이터와 문서 유형에 맞는 편집 구조를 초기화한다.
     *
     * @param template DB에서 조회한 템플릿 엔티티
     */
    private TemplateVo(TemplateEntity template) {
        this.templateId = template.getId();
        this.documentType = template.getDocumentType();
        this.title = template.getTitle();
        this.structure = switch (this.documentType.getLayoutType()) {
            case GRID -> GridTemplateStructureVo.from(template.getStructure());
            case PARAGRAPH -> ParagraphTemplateStructureVo.from(template.getStructure());
        };
        this.createdAt = template.getCreatedAt();
    }

    /**
     * 조회한 엔티티에서 상세 응답에 사용할 템플릿 값을 만든다.
     *
     * @param template 조회한 템플릿
     * @return 저장된 템플릿 값
     */
    public static TemplateVo from(TemplateEntity template) {
        return new TemplateVo(template);
    }

    /**
     * 문서 유형별 편집 구조를 JSONB 저장 필드로 변환한다.
     *
     * @return 페이지 순서를 보존한 편집 구조 맵
     */
    public Map<String, Object> toStoredStructure() {
        return this.structure.toStoredFields();
    }

    /**
     * 식별자와 등록 시각을 DB가 생성하는 새 템플릿을 만든다.
     *
     * @return 등록에 사용할 템플릿 엔티티
     */
    public TemplateEntity convertToTemplateEntity() {
        return new TemplateEntity(this);
    }
}

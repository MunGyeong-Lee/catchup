package com.moon.catchup.domain.template;

import java.time.Instant;
import java.util.Map;

import lombok.Getter;

/**
 * 등록 입력 또는 조회 결과의 템플릿 값을 담는다.
 *
 * <p>편집 구조는 문서 유형에 맞는 구조 VO로 보관하고, 등록할 때 JSONB 필드 맵으로 변환한다.
 */
@Getter
public final class TemplateVo {
    private final Long templateId;
    private final TemplateDocumentType documentType;
    private final String title;
    private final Map<String, Object> writingSettings;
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
        this.writingSettings = Map.of();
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
     * @param structure 저장된 문서 유형에 맞게 읽은 편집 구조
     * @param writingSettings 확인된 범위별 작성 설정
     */
    private TemplateVo(TemplateEntity template, TemplateStructureVo structure, Map<String, Object> writingSettings) {
        this.writingSettings = writingSettings;
        this.templateId = template.getId();
        this.documentType = template.getDocumentType();
        this.title = template.getTitle();
        this.structure = structure;
        this.createdAt = template.getCreatedAt();
    }

    /**
     * 조회한 템플릿의 메타데이터와 복원한 편집 구조로 상세 값을 만든다.
     *
     * @param template 조회한 템플릿
     * @param structure 복원한 문서 유형별 편집 구조
     * @return 저장된 템플릿 값
     */
    public static TemplateVo from(TemplateEntity template, TemplateStructureVo structure) {
        return from(template, structure, Map.of());
    }

    /**
     * 소유자와 연결 상태를 확인한 작성 설정을 상세 조회에 포함한다.
     * @param template 원본 엔티티
     * @param structure 편집 구조
     * @param writingSettings 범위별 설정과 연결 상태
     * @return 상세 조회 값
     */
    public static TemplateVo from(TemplateEntity template, TemplateStructureVo structure, Map<String, Object> writingSettings) {
        return new TemplateVo(template, structure, writingSettings);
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

package com.moon.catchup.domain.template;

import java.util.HashMap;
import java.util.Map;

import com.moon.catchup.domain.OwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 템플릿의 유형, 제목, 편집 구조를 DB에 매핑한다. */
@Entity
@Table(name = "templates")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TemplateEntity extends OwnedEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "template_id")
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "document_type", nullable = false)
    private TemplateDocumentType documentType;

    @Column(name = "title", nullable = false)
    private String title;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "structure", nullable = false)
    private Map<String, Object> structure;

    /**
     * 저장할 요청 값을 템플릿 엔티티에 담는다.
     *
     * @param template 저장할 문서 유형, 제목, JSON 객체
     */
    public TemplateEntity(TemplateVo template) {
        this.documentType = template.getDocumentType();
        this.title = template.getTitle();
        this.structure = template.toStoredStructure();
    }

    /**
     * 검증한 제목과 편집 구조를 저장 필드에 반영한다.
     *
     * @param title 앞뒤 공백을 제거한 제목
     * @param structure 저장된 문서 유형에 맞는 전체 편집 구조
     */
    public void updateTemplate(String title, TemplateStructureVo structure) {
        this.title = title;
        Object settings = this.structure.get("writingSettings");
        this.structure = new HashMap<>(structure.toStoredFields());
        if (settings != null) this.structure.put("writingSettings", settings);
    }

    /** 원래 배치를 보존하고 범위별 설정만 교체한다.
     * @param settings 검증된 작성 설정 */
    public void updateWritingSettings(Map<String, Object> settings) {
        this.structure = new HashMap<>(this.structure);
        if (settings.isEmpty()) this.structure.remove("writingSettings");
        else this.structure.put("writingSettings", settings);
    }
}

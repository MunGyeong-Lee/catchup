package com.moon.catchup.domain.document;

import java.time.Instant;
import java.util.Map;

import com.moon.catchup.domain.OwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

/** 독립 복사할 자유배치 템플릿을 저장한다. */
@Entity
@Table(name = "templates_v2")
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DocumentTemplateEntity extends OwnedEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "template_id")
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "document_type", nullable = false, updatable = false)
    private DocumentType documentType;

    @Column(nullable = false)
    private String title;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private Map<String, Object> content;

    @Version
    private Long revision;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** 등록과 수정 시 유형별 본문 항목의 식별자를 검증한다. */
    @PrePersist
    @PreUpdate
    private void validateContent() {
        this.documentType.validateContent(this.content);
    }

    /**
     * 호출자가 요청 버전을 확인한 뒤 제목과 전체 내용을 교체한다.
     *
     * @param title 검증한 제목
     * @param content 문서 유형에 맞게 검증한 schemaVersion 1 본문
     */
    public void update(String title, Map<String, Object> content) {
        this.title = title;
        this.content = content;
    }
}

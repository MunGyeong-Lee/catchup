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
import org.hibernate.type.SqlTypes;

/** 문서와 선택적인 템플릿 출처를 저장한다. */
@Entity
@Table(name = "documents")
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DocumentEntity extends OwnedEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "document_id")
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "document_type", nullable = false, updatable = false)
    private DocumentType documentType;

    @Column(name = "template_id")
    private Long templateId;

    @Column(nullable = false)
    private String title;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private Map<String, Object> content;

    @Version
    private Long revision;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** 첫 저장 시 수정 시각을 초기화한다. */
    @PrePersist
    private void initializeUpdatedAt() {
        this.updatedAt = Instant.now();
        this.validateContent();
    }

    /** 등록과 수정 시 유형별 본문 항목의 식별자를 검증한다. */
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
        this.update(title, content, this.templateId);
    }

    /**
     * 본문과 템플릿 출처를 교체하고 소스만 바뀐 경우에도 수정 시각을 갱신해 낙관 잠금을 적용한다.
     *
     * @param title 검증한 제목
     * @param content 검증한 전체 본문
     * @param templateId 템플릿 출처 또는 연결을 해제할 때 null
     */
    public void update(String title, Map<String, Object> content, Long templateId) {
        this.templateId = templateId;
        Instant now = Instant.now();
        this.updatedAt = this.updatedAt == null || now.isAfter(this.updatedAt) ? now : this.updatedAt.plusNanos(1000);
        this.title = title;
        this.content = content;
    }
}

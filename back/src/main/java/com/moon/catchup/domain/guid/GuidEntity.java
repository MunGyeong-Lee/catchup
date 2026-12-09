package com.moon.catchup.domain.guid;

import java.time.Instant;
import java.util.Map;

import com.moon.catchup.domain.BaseEntity;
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
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 가이드의 공통 정보와 작성 구조를 DB에 매핑한다.
 *
 * <p>원본 템플릿을 삭제한 뒤에도 작성 구조를 복원할 수 있도록 템플릿 식별자와 구조 복사본을 보관한다.
 */
@Entity
@Table(name = "guids")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuidEntity extends BaseEntity {
    /** 현재 저장할 수 있는 가이드 작성 상태를 정의한다. */
    public enum GuidStatus {
        DRAFT
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "guid_id")
    private Long guidId;

    @Enumerated(EnumType.STRING)
    @Column(name = "guid_type", nullable = false)
    private GuidType guidType;

    @Column(name = "template_id", nullable = false)
    private Long templateId;

    @Column(name = "title", nullable = false)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private GuidStatus status;

    @Column(name = "structure_version", nullable = false)
    private int structureVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "content", nullable = false)
    private Map<String, Object> content;

    @Generated
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * 최초 저장할 가이드의 작성 상태와 구조 버전을 초기화한다.
     *
     * @param guidType 검증한 가이드 유형
     * @param templateId 작성에 사용한 원본 템플릿 식별자
     * @param title 검증한 가이드 제목
     * @param content 복사한 템플릿 구조와 작성 설정의 저장 필드
     */
    public GuidEntity(GuidType guidType, Long templateId, String title, Map<String, Object> content) {
        this.guidType = guidType;
        this.templateId = templateId;
        this.title = title;
        this.status = GuidStatus.DRAFT;
        this.structureVersion = 1;
        this.content = Map.copyOf(content);
    }
}

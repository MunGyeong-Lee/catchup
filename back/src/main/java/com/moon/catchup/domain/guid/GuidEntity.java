package com.moon.catchup.domain.guid;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import com.moon.catchup.domain.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 가이드의 공통 정보와 작성 구조를 DB에 매핑한다.
 *
 * <p>원본 템플릿을 삭제한 뒤에도 작성 구조를 복원할 수 있도록 템플릿 식별자와 구조 복사본을 보관한다.
 * <p>구조 버전은 JSONB 형식을 나타내며, 편집 버전은 0부터 시작해 JPA에서 저장 충돌을 감지한다.
 */
@Entity
@Table(name = "guids")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuidEntity extends BaseEntity {
    private static final JsonMapper JSON_MAPPER = JsonMapper.shared();
    private static final TypeReference<Map<String, Object>> CONTENT_TYPE = new TypeReference<>() {};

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

    @Version
    @Column(name = "edit_version", nullable = false)
    private long editVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "content", nullable = false)
    private Map<String, Object> content;

    @Generated
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * 최초 저장할 가이드의 작성 상태와 구조 버전을 초기화한다. 편집 버전은 0에서 시작한다.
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
        this.content = normalizeContent(content);
    }

    /**
     * 검증한 제목과 콘텐츠를 적용한다.
     *
     * <p>제목과 콘텐츠가 모두 같으면 변경하지 않는다. 실제 변경을 저장하면 JPA가
     * 편집 버전을 올리고 수정 시각을 갱신한다.
     *
     * @param title 검증한 가이드 제목
     * @param content 복사한 템플릿 구조와 검증한 작성 설정의 저장 필드
     */
    public void update(String title, Map<String, Object> content) {
        Map<String, Object> normalizedContent = normalizeContent(content);
        if (Objects.equals(this.title, title) && this.content.equals(normalizedContent)) {
            return;
        }
        this.content = normalizedContent;
        this.title = title;
    }

    /**
     * 저장 필드를 JSONB를 읽을 때와 같은 Java 타입으로 변환한다.
     *
     * <p>같은 소스 ID가 Long과 Integer로 표현되더라도 JPA가 변경으로 감지하지 않도록 한다.
     *
     * @param content 검증한 콘텐츠의 저장 필드
     * @return JSON을 읽어 변환한 저장 필드
     */
    private static Map<String, Object> normalizeContent(Map<String, Object> content) {
        return Map.copyOf(JSON_MAPPER.readValue(JSON_MAPPER.writeValueAsBytes(content), CONTENT_TYPE));
    }

    /** JPA가 변경을 DB에 쓰기 전에 수정 시각을 기록한다. */
    @PreUpdate
    private void updateTimestamp() {
        this.updatedAt = Instant.now();
    }
}

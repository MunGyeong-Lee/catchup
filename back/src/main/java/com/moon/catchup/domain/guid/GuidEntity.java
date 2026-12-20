package com.moon.catchup.domain.guid;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import com.moon.catchup.domain.OwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OptimisticLockType;
import org.hibernate.annotations.OptimisticLocking;
import org.hibernate.type.SqlTypes;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 가이드의 공통 정보와 작성 구조를 DB에 매핑한다.
 *
 * <p>템플릿 구조 복사본, 작성 설정과 대상별 본문을 JSONB에 보관한다. JPA는 변경 시 읽었던 행의
 * 값을 비교하여 같은 JSONB의 작성 설정과 본문을 동시에 수정한 요청 간의 덮어쓰기를 방지한다.
 */
@Entity
@Table(name = "guids")
@DynamicUpdate
@OptimisticLocking(type = OptimisticLockType.ALL)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuidEntity extends OwnedEntity {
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

    @Column(name = "title", nullable = false)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private GuidStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "content", nullable = false)
    private Map<String, Object> content;

    @Generated
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * 최초 저장할 가이드의 작성 상태를 초기화한다.
     *
     * @param guidType 검증한 가이드 유형
     * @param title 검증한 가이드 제목
     * @param content 복사한 템플릿 구조와 작성 설정의 저장 필드
     */
    public GuidEntity(GuidType guidType, String title, Map<String, Object> content) {
        this.guidType = guidType;
        this.title = title;
        this.status = GuidStatus.DRAFT;
        this.content = normalizeContent(content);
    }

    /**
     * 검증한 제목과 콘텐츠를 적용한다.
     *
     * <p>제목과 콘텐츠가 모두 같으면 변경하지 않는다. 실제 변경을 저장하면 수정 시각을 갱신한다.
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

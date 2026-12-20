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
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 가이드의 특정 저장 시점 제목, 설정, 디자인과 본문을 함께 보관한다.
 *
 * <p>가이드 유형과 등록 시각은 불변이므로 가이드에서 읽는다. 블록의 PNG는 불변 식별자를
 * 유지하고 분석용 레퍼런스 원본은 현재 가이드에서 별도로 관리한다.
 */
@Entity
@Table(name = "guid_versions")
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GuidVersionEntity extends BaseEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "version_id")
    private Long versionId;

    @Column(name = "guid_id", nullable = false)
    private long guidId;

    @Column(name = "title", nullable = false)
    private String title;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "content", nullable = false)
    private Map<String, Object> content;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false)
    private GuidVersionReason reason;

    @Column(name = "restored_from")
    private Long restoredFrom;

    @Column(name = "document_updated_at", nullable = false)
    private Instant documentUpdatedAt;

    /**
     * 변경 시 콘텐츠 맵을 통째로 교체하는 가이드에서 현재 상태를 고정한다.
     * @param guid 저장된 가이드
     * @param reason 저장 사유
     * @param restoredFrom 복원 대상 버전 식별자. 그 외에는 null
     * @param documentUpdatedAt 해당 시점 가이드의 DB 수정 시각
     */
    public GuidVersionEntity(GuidEntity guid, GuidVersionReason reason, Long restoredFrom, Instant documentUpdatedAt) {
        this.guidId = guid.getGuidId();
        this.title = guid.getTitle();
        this.content = guid.getContent();
        this.reason = reason;
        this.restoredFrom = restoredFrom;
        this.documentUpdatedAt = documentUpdatedAt;
    }

    /**
     * 저장 결과가 이전 상태와 동일한지 확인한다.
     * @param guid 변경을 적용한 가이드
     * @return 제목과 전체 콘텐츠의 일치 여부
     */
    public boolean matches(GuidEntity guid) {
        return this.title.equals(guid.getTitle()) && this.content.equals(guid.getContent());
    }
}

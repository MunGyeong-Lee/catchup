package com.moon.catchup.domain.source;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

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

/**
 * 소스의 식별자, 유형과 {@code sources.details} JSONB를 DB에 매핑한다.
 *
 * <p>생성 시각은 PostgreSQL의 {@code timestamptz DEFAULT CURRENT_TIMESTAMP}로 정한다.
 * 등록·수정 입력에는 생성 시각을 사용하지 않는다.
 */
@Entity
@Table(name = "sources")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SourceEntity extends OwnedEntity {
    /** 유형 변경 후 같은 ID를 다시 레퍼런스로 사용해도 과거 연결을 살리지 않는 식별자 */
    private UUID referenceGeneration;
    private UUID analysisJob;
    private Instant analysisRequestedAt;
    private Integer analysisVersion;
    private String analysisStatus;
    private String analysisKey;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, String> analysisResult;

    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, String> analysisEdit;

    /**
     * 새 분석을 예약하고 이전 작업의 쓰기 권한을 폐기한다.
     * @param version 분석 규격
     * @param changed 원본 또는 규격이 바뀌어 기존 AI 결과를 비울지 여부
     */
    public void beginAnalysis(int version, boolean changed) {
        this.analysisJob = UUID.randomUUID();
        this.analysisRequestedAt = Instant.now();
        this.analysisVersion = version;
        this.analysisStatus = "RUNNING";
        if (changed) {
            this.analysisKey = null;
            this.analysisResult = null;
        }
    }

    /** 다른 소스 유형으로 전환할 때 캐시와 편집본을 함께 제거한다. */
    private void clearAnalysis() {
        this.analysisJob = null;
        this.analysisRequestedAt = null;
        this.analysisVersion = null;
        this.analysisStatus = null;
        this.analysisKey = null;
        this.analysisResult = null;
        this.analysisEdit = null;
    }

    /**
     * 성공한 AI 결과만 재사용하도록 저장한다. 실패하면 마지막 성공본을 유지한다.
     * @param status 성공 또는 실패 사유
     * @param key 분석 입력 해시
     * @param result 성공한 결과 또는 null
     */
    public void finishAnalysis(String status, String key, Map<String, String> result) {
        this.analysisStatus = status;
        if (result != null) {
            this.analysisKey = key;
            this.analysisResult = Map.copyOf(result);
        }
    }

    /**
     * 원본 AI 결과와 별도로 수동 편집 내용을 보관한다.
     * @param edit 편집본 또는 최신 AI 결과를 적용할 때 null
     */
    public void updateAnalysisEdit(Map<String, String> edit) {
        this.analysisEdit = edit == null ? null : Map.copyOf(edit);
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "source_id")
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type")
    private SourceType type;

    @Column(name = "name", nullable = false)
    private String name;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "details")
    private Map<String, Object> details;

    @Column(name = "updated_at", nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;

    /**
     * 검증된 상세 입력으로 새 소스를 만든다.
     *
     * @param details 유형별 상세 입력
     */
    public SourceEntity(SourceDetailsVo details) {
        updateDetails(details);
    }

    /**
     * 저장할 유형, 이름, 상세 입력이 달라졌으면 교체한다.
     *
     * @param details 유형별 상세 입력
     * @return 저장할 소스 필드가 바뀌었으면 true
     */
    public boolean updateDetails(SourceDetailsVo details) {
        Map<String, Object> storedFields = details.toStoredFields();
        if (this.type == details.getType() && Objects.equals(this.name, details.getName())
                && Objects.equals(this.details, storedFields)) {
            return false;
        }
        if (this.type == SourceType.REFERENCE && details.getType() != SourceType.REFERENCE) {
            this.referenceGeneration = UUID.randomUUID();
        }
        this.type = details.getType();
        if (this.type != SourceType.REFERENCE) clearAnalysis();
        this.name = details.getName();
        this.details = storedFields;
        return true;
    }

    /**
     * 가이드에서 문체로 사용할 수 있는 자료인지 판정한다.
     *
     * @return 문체 범위를 명시한 레퍼런스이면 true
     */
    public boolean supportsWritingStyle() {
        return this.type == SourceType.REFERENCE && this.details.get("referenceScopes") instanceof List<?> scopes
                && scopes.contains("WRITING_STYLE");
    }
}

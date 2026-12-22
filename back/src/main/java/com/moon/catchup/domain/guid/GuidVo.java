package com.moon.catchup.domain.guid;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import com.moon.catchup.domain.guid.GuidEntity.GuidStatus;
import lombok.Getter;

/** 검증한 가이드의 공통 정보와 유형별 콘텐츠를 담는다. */
@Getter
public final class GuidVo {
    private final boolean documentCopy;
    private final Map<?, ?> approvedFacts;
    private final Map<Long, Instant> changedFacts;
    private final Long guidId;
    private final GuidType guidType;
    private final String title;
    private final Map<String, Object> writingSettings;
    private final Map<?, ?> writingPlan;
    private final GuidStatus status;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final GuidContentVo content;
    private final List<GuidBodyVo> bodyList;

    /**
     * 등록할 가이드의 값을 초기화한다.
     *
     * @param guidType 가이드 유형
     * @param title 검증한 제목
     * @param content 유형별 콘텐츠
     */
    private GuidVo(GuidType guidType, String title, GuidContentVo content) {
        this.documentCopy = false;
        this.approvedFacts = Map.of();
        this.changedFacts = Map.of();
        this.guidId = null;
        this.guidType = guidType;
        this.title = title;
        this.writingSettings = Map.of();
        this.writingPlan = Map.of();
        this.status = GuidStatus.DRAFT;
        this.createdAt = null;
        this.updatedAt = null;
        this.content = content;
        this.bodyList = List.of();
    }

    /**
     * 저장된 가이드의 공통 정보와 복원한 콘텐츠를 초기화한다.
     *
     * @param guid 저장된 가이드 엔티티
     * @param content 유형에 맞게 복원한 콘텐츠
     * @param writingSettings 확인된 범위별 작성 설정
     * @param writingPlan 연결을 확인한 작성 계획
     * @param factVersions 현재 연결된 사실 소스의 수정 시각
     */
    private GuidVo(GuidEntity guid, GuidContentVo content, Map<String, Object> writingSettings, Object writingPlan,
                   Map<Long, Instant> factVersions) {
        this.writingSettings = writingSettings;
        this.approvedFacts = guid.getContent().get("approvedFacts") instanceof Map<?, ?> saved ? Map.copyOf(saved) : Map.of();
        this.changedFacts = factVersions.entrySet().stream()
                .filter(entry -> !entry.getValue().toString().equals(this.approvedFacts.get(entry.getKey().toString())))
                .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
        this.documentCopy = Boolean.TRUE.equals(guid.getContent().get("documentCopy"));
        this.guidId = guid.getGuidId();
        this.guidType = guid.getGuidType();
        this.title = guid.getTitle();
        this.writingPlan = writingPlan instanceof Map<?, ?> plan ? plan : Map.of();
        this.status = guid.getStatus();
        this.createdAt = guid.getCreatedAt();
        this.updatedAt = guid.getUpdatedAt();
        this.content = content;
        this.bodyList = GuidBodyVo.restoreList(guid.getContent());
    }

    /**
     * 가이드의 불변 메타데이터와 지정한 시점의 내용을 결합한다.
     * @param guid 원본 가이드
     * @param version 해당 가이드가 보유한 이력
     * @param updatedAt 조회한 시점 또는 복원 후의 DB 수정 시각
     */
    private GuidVo(GuidEntity guid, GuidVersionEntity version, Instant updatedAt) {
        this.documentCopy = Boolean.TRUE.equals(guid.getContent().get("documentCopy"));
        this.guidId = guid.getGuidId();
        this.guidType = guid.getGuidType();
        this.title = version.getTitle();
        this.approvedFacts = version.getContent().get("approvedFacts") instanceof Map<?, ?> saved ? Map.copyOf(saved) : Map.of();
        this.changedFacts = Map.of();
        this.writingPlan = version.getContent().get("writingPlan") instanceof Map<?, ?> plan ? plan : Map.of();
        this.writingSettings = version.getContent().get("writingSettings") instanceof Map<?, ?> stored
                ? stored.entrySet().stream().collect(Collectors.toMap(
                        entry -> entry.getKey().toString(), Map.Entry::getValue)) : Map.of();
        this.status = guid.getStatus();
        this.createdAt = guid.getCreatedAt();
        this.updatedAt = updatedAt;
        this.content = switch (this.guidType) {
            case COVER_LETTER -> CoverLetterGuidContentVo.from(version.getContent());
            case RESUME, CAREER_DESCRIPTION, PORTFOLIO -> GridGuidContentVo.from(version.getContent());
        };
        this.bodyList = GuidBodyVo.restoreList(version.getContent());
    }

    /**
     * 저장된 이력에서 일반 상세 조회와 같은 가이드를 만든다.
     * @param guid 원본 가이드
     * @param version 해당 가이드가 보유한 이력
     * @param updatedAt 상세 응답에 표시할 DB 수정 시각
     * @return 지정한 시점의 가이드
     */
    public static GuidVo from(GuidEntity guid, GuidVersionEntity version, Instant updatedAt) {
        return new GuidVo(guid, version, updatedAt);
    }

    /**
     * 등록할 가이드를 작성 중 상태로 만든다.
     *
     * @param guidType 가이드 유형
     * @param title 검증한 가이드 제목
     * @param content 가이드 유형에 맞는 콘텐츠
     * @return 등록할 가이드
     */
    public static GuidVo of(GuidType guidType, String title, GuidContentVo content) {
        return new GuidVo(Objects.requireNonNull(guidType, "guidType"),
                Objects.requireNonNull(title, "title"),
                Objects.requireNonNull(content, "content"));
    }

    /**
     * 같은 엔티티에서 읽은 공통 정보, 구조와 작성 설정, 본문을 결합한다.
     *
     * @param guid 저장된 가이드 엔티티
     * @param content 저장된 유형에 맞는 콘텐츠
     * @return 복원한 가이드
     */
    public static GuidVo from(GuidEntity guid, GuidContentVo content) {
        return from(guid, content, Map.of());
    }

    /**
     * 소유자와 연결 상태를 확인한 작성 설정을 상세 조회에 포함한다.
     * @param guid 원본 엔티티
     * @param content 편집 구조
     * @param writingSettings 범위별 설정과 연결 상태
     * @return 상세 조회 값
     */
    public static GuidVo from(GuidEntity guid, GuidContentVo content, Map<String, Object> writingSettings) {
        return from(guid, content, writingSettings, guid.getContent().get("writingPlan"), Map.of());
    }

    /**
     * 현재 소유자가 사용할 수 있는 연결만 포함해 상세 정보를 만든다.
     * @param guid 저장된 문서
     * @param content 편집 구조
     * @param writingSettings 범위별 설정
     * @param writingPlan 연결을 확인한 작성 계획
     * @param factVersions 현재 연결된 사실 소스의 수정 시각
     * @return 상세 조회 값
     */
    public static GuidVo from(GuidEntity guid, GuidContentVo content, Map<String, Object> writingSettings,
                              Object writingPlan, Map<Long, Instant> factVersions) {
        return new GuidVo(guid, content, writingSettings, writingPlan, factVersions);
    }

    /**
     * 등록 값을 DB가 식별자와 일시를 생성하는 새 엔티티로 변환한다.
     *
     * @return 등록에 사용할 가이드 엔티티
     * @throws IllegalStateException 이미 저장한 가이드를 다시 등록하려는 경우
     */
    public GuidEntity convertToGuidEntity() {
        if (this.guidId != null) {
            throw new IllegalStateException("Only a new guid can be converted to a new entity");
        }
        return new GuidEntity(this.guidType, this.title, this.content.toStoredFields());
    }
}

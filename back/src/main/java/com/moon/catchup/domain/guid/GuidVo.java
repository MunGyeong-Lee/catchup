package com.moon.catchup.domain.guid;

import java.time.Instant;
import java.util.Objects;

import com.moon.catchup.domain.guid.GuidEntity.GuidStatus;
import lombok.Getter;

/** 검증한 가이드의 공통 정보와 유형별 콘텐츠를 담는다. */
@Getter
public final class GuidVo {
    private static final int INITIAL_STRUCTURE_VERSION = 1;

    private final Long guidId;
    private final GuidType guidType;
    private final Long templateId;
    private final String title;
    private final GuidStatus status;
    private final int structureVersion;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final GuidContentVo content;

    /**
     * 등록할 가이드의 값을 초기화한다.
     *
     * @param guidType 가이드 유형
     * @param templateId 원본 템플릿 식별자
     * @param title 검증한 제목
     * @param content 유형별 콘텐츠
     */
    private GuidVo(GuidType guidType, Long templateId, String title, GuidContentVo content) {
        this.guidId = null;
        this.guidType = guidType;
        this.templateId = templateId;
        this.title = title;
        this.status = GuidStatus.DRAFT;
        this.structureVersion = INITIAL_STRUCTURE_VERSION;
        this.createdAt = null;
        this.updatedAt = null;
        this.content = content;
    }

    /**
     * 저장된 가이드의 공통 정보와 복원한 콘텐츠를 초기화한다.
     *
     * @param guid 저장된 가이드 엔티티
     * @param content 유형과 구조 버전에 맞게 복원한 콘텐츠
     */
    private GuidVo(GuidEntity guid, GuidContentVo content) {
        this.guidId = guid.getGuidId();
        this.guidType = guid.getGuidType();
        this.templateId = guid.getTemplateId();
        this.title = guid.getTitle();
        this.status = guid.getStatus();
        this.structureVersion = guid.getStructureVersion();
        this.createdAt = guid.getCreatedAt();
        this.updatedAt = guid.getUpdatedAt();
        this.content = content;
    }

    /**
     * 등록할 가이드를 작성 중 상태와 초기 구조 버전으로 만든다.
     *
     * @param guidType 가이드 유형
     * @param templateId 유효한 원본 템플릿 식별자
     * @param title 검증한 가이드 제목
     * @param content 가이드 유형에 맞는 콘텐츠
     * @return 등록할 가이드
     */
    public static GuidVo of(GuidType guidType, Long templateId, String title, GuidContentVo content) {
        return new GuidVo(Objects.requireNonNull(guidType, "guidType"),
                Objects.requireNonNull(templateId, "templateId"), Objects.requireNonNull(title, "title"),
                Objects.requireNonNull(content, "content"));
    }

    /**
     * 저장된 공통 정보와 이미 복원한 콘텐츠를 결합한다.
     *
     * @param guid 저장된 가이드 엔티티
     * @param content 저장된 유형과 구조 버전에 맞는 콘텐츠
     * @return 복원한 가이드
     */
    public static GuidVo from(GuidEntity guid, GuidContentVo content) {
        return new GuidVo(guid, content);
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
        return new GuidEntity(this.guidType, this.templateId, this.title, this.content.toStoredFields());
    }
}

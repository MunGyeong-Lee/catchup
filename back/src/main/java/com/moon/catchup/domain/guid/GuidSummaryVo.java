package com.moon.catchup.domain.guid;

import java.time.Instant;

import com.moon.catchup.domain.guid.GuidEntity.GuidStatus;
import lombok.Getter;

/** 가이드 목록에 표시할 식별자, 유형, 제목, 작성 상태와 수정 시각을 담는다. */
@Getter
public final class GuidSummaryVo {
    private final long guidId;
    private final GuidType guidType;
    private final String title;
    private final GuidStatus status;
    private final Instant updatedAt;

    /**
     * 저장된 가이드의 목록 표시 필드를 초기화한다.
     *
     * @param entity 저장소에서 조회한 가이드 엔티티
     */
    private GuidSummaryVo(GuidEntity entity) {
        this.guidId = entity.getGuidId();
        this.guidType = entity.getGuidType();
        this.title = entity.getTitle();
        this.status = entity.getStatus();
        this.updatedAt = entity.getUpdatedAt();
    }

    /**
     * 조회한 가이드 엔티티에서 목록 요약을 만든다.
     *
     * @param entity 저장소에서 조회한 가이드 엔티티
     * @return 가이드 목록 요약
     */
    public static GuidSummaryVo from(GuidEntity entity) {
        return new GuidSummaryVo(entity);
    }
}

package com.moon.catchup.domain.guid;

import java.time.Instant;

import lombok.Getter;

/** 이력 목록 조회 시 문서 본문과 이미지 데이터 없이 버전의 식별 정보만 담는다. */
@Getter
public final class GuidVersionSummaryVo {
    private final long versionId;
    private final String title;
    private final Instant createdAt;
    private final GuidVersionReason reason;
    private final Long restoredFrom;

    /**
     * 목록 조회에 필요한 버전 정보를 초기화한다.
     * @param versionId 버전 식별자
     * @param title 저장 당시 제목
     * @param createdAt 버전 등록 시각
     * @param reason 저장 사유
     * @param restoredFrom 복원한 버전 식별자
     */
    private GuidVersionSummaryVo(long versionId, String title, Instant createdAt, GuidVersionReason reason,
                                 Long restoredFrom) {
        this.versionId = versionId;
        this.title = title;
        this.createdAt = createdAt;
        this.reason = reason;
        this.restoredFrom = restoredFrom;
    }
}

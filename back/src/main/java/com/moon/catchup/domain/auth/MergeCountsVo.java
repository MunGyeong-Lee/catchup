package com.moon.catchup.domain.auth;

import lombok.EqualsAndHashCode;
import lombok.Getter;

/** 통합 전후 수량 검증에 사용할 불변 자료 수를 담는다. */
@Getter
@EqualsAndHashCode
public final class MergeCountsVo {
    private final long sources;
    private final long templates;
    private final long guides;
    private final long jobs;

    private MergeCountsVo(long sources, long templates, long guides, long jobs) {
        this.sources = sources;
        this.templates = templates;
        this.guides = guides;
        this.jobs = jobs;
    }

    /** @return 소스, 템플릿, 가이드, 생성 이력 집계 */
    public static MergeCountsVo of(long sources, long templates, long guides, long jobs) {
        return new MergeCountsVo(sources, templates, guides, jobs);
    }
}

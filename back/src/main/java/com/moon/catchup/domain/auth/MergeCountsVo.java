package com.moon.catchup.domain.auth;

import lombok.EqualsAndHashCode;
import lombok.Getter;

/** 통합 전후 수량 검증에 사용할 불변 자료 수를 담는다. */
@Getter
@EqualsAndHashCode
public final class MergeCountsVo {
    private final long sources;
    private final long templates;
    private final long documents;

    private MergeCountsVo(long sources, long templates, long documents) {
        this.sources = sources;
        this.templates = templates;
        this.documents = documents;
    }

    /** @return 소스, 템플릿, 문서 집계 */
    public static MergeCountsVo of(long sources, long templates, long documents) {
        return new MergeCountsVo(sources, templates, documents);
    }
}

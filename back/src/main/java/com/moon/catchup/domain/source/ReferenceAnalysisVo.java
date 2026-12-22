package com.moon.catchup.domain.source;

import java.util.Map;
import java.util.UUID;

import lombok.Getter;

/** 편집본을 우선하는 현재 값과 사용자가 적용할 수 있는 새 결과를 제공한다. */
@Getter
public final class ReferenceAnalysisVo {
    private final UUID job;
    private final String status;
    private final Map<String, String> current;
    private final Map<String, String> candidate;
    private final boolean edited;

    private ReferenceAnalysisVo(SourceEntity source) {
        this.job = source.getAnalysisJob();
        this.status = source.getAnalysisStatus() == null ? "IDLE" : source.getAnalysisStatus();
        this.edited = source.getAnalysisEdit() != null;
        this.current = this.edited ? source.getAnalysisEdit() : source.getAnalysisResult();
        this.candidate = this.edited && "READY".equals(this.status) ? source.getAnalysisResult() : null;
    }

    /**
     * 소유권을 확인한 레퍼런스를 변환한다.
     * @param source 조회한 레퍼런스
     * @return 분석 상태와 편집 내용
     */
    public static ReferenceAnalysisVo from(SourceEntity source) {
        return new ReferenceAnalysisVo(source);
    }
}

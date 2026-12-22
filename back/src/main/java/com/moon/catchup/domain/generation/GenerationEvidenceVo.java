package com.moon.catchup.domain.generation;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;

/** 한 작성 위치에서 실제로 사용한 소스와 생략 여부를 접수 당시 값으로 보관한다. */
@Getter
public final class GenerationEvidenceVo {
    private final Map<Long, String> sourceFacts;
    private final boolean omitted;
    private final GenerationQualityVo quality;
    private final Integer appliedPage;
    private final Instant resultUpdatedAt;

    /**
     * 저장한 검증 결과를 복원한다.
     * @param sourceFacts 출처별로 사용한 문구
     * @param resultUpdatedAt 결과 확정 시점의 가이드 수정 시각
     * @param appliedPage 새 페이지로 이동한 경우 실제 페이지 번호
     * @param quality 문제를 발견한 위치의 진단. 이전 작업은 null
     * @param omitted 근거 부족으로 생략한 항목이 있는지 여부
     */
    @JsonCreator
    private GenerationEvidenceVo(@JsonProperty("sourceFacts") Map<Long, String> sourceFacts,
                                 @JsonProperty("omitted") boolean omitted,
                                 @JsonProperty("quality") GenerationQualityVo quality,
                                 @JsonProperty("appliedPage") Integer appliedPage,
                                 @JsonProperty("resultUpdatedAt") Instant resultUpdatedAt) {
        this.resultUpdatedAt = resultUpdatedAt;
        this.appliedPage = appliedPage;
        this.quality = quality;
        this.sourceFacts = Collections.unmodifiableMap(new LinkedHashMap<>(sourceFacts));
        this.omitted = omitted;
    }

    /**
     * 블록에 사용한 실제 문구를 소스별로 보관한다.
     * @param sourceFacts 소스 ID별 사용 문구
     * @param omitted 생략 여부
     * @return 대상별 근거
     */
    public static GenerationEvidenceVo of(Map<Long, String> sourceFacts, boolean omitted) {
        return new GenerationEvidenceVo(sourceFacts, omitted, null, null, null);
    }

    /**
     * 같은 위치의 진단을 출처와 함께 저장한다.
     * @param quality 재검사 기록 또는 정상인 경우 null
     * @return 진단이 포함된 근거
     */
    public GenerationEvidenceVo withQuality(GenerationQualityVo quality) {
        return new GenerationEvidenceVo(this.sourceFacts, this.omitted, quality, this.appliedPage, this.resultUpdatedAt);
    }

    /**
     * 원래 접수 위치와 분리해 저장을 마친 페이지를 기록한다.
     * @param page 이동 후 페이지 번호
     * @return 적용 위치가 있는 출처
     */
    public GenerationEvidenceVo withAppliedPage(int page) {
        return new GenerationEvidenceVo(this.sourceFacts, this.omitted, this.quality, page, this.resultUpdatedAt);
    }

    /** @return 사용 순서의 소스 ID */
    @JsonIgnore
    public List<Long> getSourceIds() {
        return List.copyOf(this.sourceFacts.keySet());
    }

    /**
     * 결과와 이후 편집을 구분하는 시각을 기록한다.
     * @param updatedAt 가이드 저장 시각
     * @return 보완 요청의 기준 시각이 포함된 근거
     */
    public GenerationEvidenceVo withResultUpdatedAt(Instant updatedAt) {
        return new GenerationEvidenceVo(this.sourceFacts, this.omitted, this.quality, this.appliedPage, updatedAt);
    }
}

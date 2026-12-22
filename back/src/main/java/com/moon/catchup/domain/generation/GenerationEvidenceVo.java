package com.moon.catchup.domain.generation;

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

    /**
     * 저장한 검증 결과를 복원한다.
     * @param sourceFacts 출처별로 사용한 문구
     * @param omitted 근거 부족으로 생략한 항목이 있는지 여부
     */
    @JsonCreator
    private GenerationEvidenceVo(@JsonProperty("sourceFacts") Map<Long, String> sourceFacts,
                                 @JsonProperty("omitted") boolean omitted) {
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
        return new GenerationEvidenceVo(sourceFacts, omitted);
    }

    /** @return 사용 순서의 소스 ID */
    @JsonIgnore
    public List<Long> getSourceIds() {
        return List.copyOf(this.sourceFacts.keySet());
    }
}

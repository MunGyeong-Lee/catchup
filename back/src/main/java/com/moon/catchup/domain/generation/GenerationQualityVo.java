package com.moon.catchup.domain.generation;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;

/** 한 위치에서 발견한 원인과 마지막 재검사 결과를 원문 없이 보관한다. */
@Getter
public final class GenerationQualityVo {
    private final List<String> detected;
    private final List<String> remaining;
    private final int attempts;

    /**
     * 저장된 위치별 보정 기록을 복원한다.
     * @param detected 처음부터 발견한 원인
     * @param remaining 마지막 검사에서 해결되지 않은 원인
     * @param attempts 해당 위치의 추가 호출 수
     */
    @JsonCreator
    private GenerationQualityVo(@JsonProperty("detected") List<String> detected,
                                @JsonProperty("remaining") List<String> remaining,
                                @JsonProperty("attempts") int attempts) {
        this.detected = List.copyOf(detected);
        this.remaining = List.copyOf(remaining);
        this.attempts = attempts;
    }

    /**
     * 보정 호출 수와 진단을 고정한다.
     * @param detected 발견한 원인
     * @param remaining 미해결 원인
     * @param attempts 추가 호출 수
     * @return 위치별 품질 기록
     * @throws IllegalArgumentException 호출 수가 작업 한도를 벗어나면 발생
     */
    public static GenerationQualityVo of(List<String> detected, List<String> remaining, int attempts) {
        if (attempts < 0 || attempts > 2) throw new IllegalArgumentException("Invalid correction count");
        return new GenerationQualityVo(detected, remaining, attempts);
    }
}

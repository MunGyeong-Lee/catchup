package com.moon.catchup.domain.guid;

import java.util.List;

import lombok.Getter;

/** 사실 소스와 공고 일치 근거를 담는다. */
@Getter
public final class JobMatchVo {
    private final long sourceId;
    private final String name;
    private final int score;
    private final List<String> keywordList;

    /**
     * 분석 결과를 초기화한다.
     * @param sourceId 출처 식별자
     * @param name 출처 이름
     * @param score 공고 핵심어 일치율(%)
     * @param keywordList 출처와 공고에 공통으로 등장한 핵심어
     */
    private JobMatchVo(long sourceId, String name, int score, List<String> keywordList) {
        this.sourceId = sourceId;
        this.name = name;
        this.score = score;
        this.keywordList = keywordList;
    }

    /**
     * 분석 결과를 만든다.
     * @param sourceId 출처 식별자
     * @param name 출처 이름
     * @param score 공고 핵심어 일치율(%)
     * @param keywordList 출처와 공고에 공통으로 등장한 핵심어
     * @return 사실 소스와 공고 일치 근거
     */
    public static JobMatchVo of(long sourceId, String name, int score, List<String> keywordList) {
        return new JobMatchVo(sourceId, name, score, List.copyOf(keywordList));
    }
}

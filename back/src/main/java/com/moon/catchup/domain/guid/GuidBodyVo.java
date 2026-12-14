package com.moon.catchup.domain.guid;

import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 가이드의 한 페이지에 속한 블록 또는 문단의 본문을 담는다. */
@Getter
public final class GuidBodyVo {
    /** 가이드 JSONB에서 작성 설정과 별도로 보관하는 본문 목록의 키. */
    public static final String STORED_LIST_KEY = "bodies";

    private final int pageNumber;
    private final int targetId;
    private final String text;

    /**
     * 본문의 위치와 문자열을 초기화한다.
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param targetId 가이드 유형에 따른 블록 또는 문단 식별자
     * @param text 저장할 본문
     */
    private GuidBodyVo(int pageNumber, int targetId, String text) {
        this.pageNumber = pageNumber;
        this.targetId = targetId;
        this.text = text;
    }

    /**
     * 한 대상의 본문 값을 만든다.
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param targetId 가이드 유형에 따른 블록 또는 문단 식별자
     * @param text 빈 문자열을 포함해 그대로 저장할 본문
     * @return 대상 위치와 본문 값
     */
    public static GuidBodyVo of(int pageNumber, int targetId, String text) {
        return new GuidBodyVo(pageNumber, targetId, text);
    }

    /**
     * 저장된 본문을 저장 순서대로 복원한다.
     *
     * @param storedFields 가이드 JSONB의 저장 필드
     * @return 불변 본문 목록. 본문 키가 없는 가이드는 빈 목록
     */
    public static List<GuidBodyVo> restoreList(Map<String, Object> storedFields) {
        List<?> storedBodyList = (List<?>) storedFields.getOrDefault(STORED_LIST_KEY, List.of());
        return storedBodyList.stream()
                .map(storedBody -> {
                    Map<?, ?> fields = (Map<?, ?>) storedBody;
                    return new GuidBodyVo((Integer) fields.get("pageNumber"), (Integer) fields.get("targetId"),
                            (String) fields.get("text"));
                })
                .toList();
    }

    /**
     * 본문 위치와 문자열을 JSONB 저장 필드로 변환한다.
     *
     * @return 본문의 저장 필드
     */
    public Map<String, Object> toStoredFields() {
        return Map.of("pageNumber", this.pageNumber, "targetId", this.targetId, "text", this.text);
    }
}

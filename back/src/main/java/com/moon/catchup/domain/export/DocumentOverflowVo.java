package com.moon.catchup.domain.export;

import java.util.List;

import lombok.Getter;
import tools.jackson.databind.json.JsonMapper;

/** 원본 문서에서 작성 영역을 넘은 블록과 초과 길이를 담는다. */
@Getter
public final class DocumentOverflowVo {
    /** 다운로드 오류와 미리보기에서 공통으로 제공하는 블록 초과 정보. */
    public static final String HEADER = "X-Document-Overflow";
    private static final JsonMapper JSON = JsonMapper.shared();
    private final int page;
    private final int block;
    private final float excess;

    /**
     * 미리보기에서 편집할 위치를 초기화한다.
     * @param page 원본 페이지 번호
     * @param block 블록 식별자
     * @param excess 초과 길이(포인트)
     */
    private DocumentOverflowVo(int page, int block, float excess) {
        this.page = page;
        this.block = block;
        this.excess = excess;
    }

    /**
     * 출력 배치 검사 결과를 만든다.
     * @param page 원본 페이지 번호
     * @param block 블록 식별자
     * @param excess 초과 길이(포인트)
     * @return 초과 위치와 길이
     */
    public static DocumentOverflowVo of(int page, int block, float excess) {
        return new DocumentOverflowVo(page, block, excess);
    }
    /**
     * HTTP 응답 헤더 크기 제한을 고려해 문서 순서로 최대 80건을 전달한다.
     * @param overflowList 전체 검사 결과
     * @return 원본 위치와 초과 포인트만 포함한 JSON
     */
    public static String toHeader(List<DocumentOverflowVo> overflowList) {
        return JSON.writeValueAsString(overflowList.stream().limit(80).toList());
    }
}

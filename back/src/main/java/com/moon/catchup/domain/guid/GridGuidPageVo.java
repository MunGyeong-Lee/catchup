package com.moon.catchup.domain.guid;

import java.util.List;
import java.util.Map;

import lombok.Getter;

/** 그리드형 가이드의 페이지와 블록별 작성 설정을 담는다. */
@Getter
public final class GridGuidPageVo {
    private final int pageNumber;
    private final List<GuidBlockVo> blocks;

    /**
     * 페이지 번호와 블록별 작성 설정을 초기화한다.
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param blocks 블록별 작성 설정 목록
     */
    private GridGuidPageVo(int pageNumber, List<GuidBlockVo> blocks) {
        this.pageNumber = pageNumber;
        this.blocks = blocks;
    }

    /**
     * 페이지 번호와 블록별 작성 설정을 담는 값 객체를 만든다.
     *
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param blocks 블록별 작성 설정 목록
     * @return 초기화한 값 객체
     */
    public static GridGuidPageVo of(int pageNumber, List<GuidBlockVo> blocks) {
        return new GridGuidPageVo(pageNumber, List.copyOf(blocks));
    }

    /**
     * 저장 필드로 값 객체를 초기화한다.
     *
     * @param fields JSONB에 저장한 필드
     */
    private GridGuidPageVo(Map<?, ?> fields) {
        this.pageNumber = (Integer) fields.get("pageNumber");
        List<?> storedBlockList = (List<?>) fields.get("blocks");
        this.blocks = storedBlockList.stream()
                .map(block -> GuidBlockVo.from((Map<?, ?>) block))
                .toList();
    }

    /**
     * 저장 필드에서 페이지 번호와 블록별 작성 설정을 복원한다.
     *
     * @param fields JSONB에 저장한 필드
     * @return 복원한 값 객체
     */
    public static GridGuidPageVo from(Map<?, ?> fields) {
        return new GridGuidPageVo(fields);
    }

    /**
     * 페이지 번호와 블록별 작성 설정을 JSONB 저장 필드로 변환한다.
     *
     * @return 작성 설정의 저장 필드
     */
    public Map<String, Object> toStoredFields() {
        return Map.of("pageNumber", this.pageNumber,
                "blocks", this.blocks.stream().map(GuidBlockVo::toStoredFields).toList());
    }
}

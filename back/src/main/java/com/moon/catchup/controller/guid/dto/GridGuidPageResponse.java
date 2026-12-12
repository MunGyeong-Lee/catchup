package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.GridGuidPageVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 그리드 페이지의 블록별 작성 설정을 전달한다. */
@Getter
@Schema(description = "그리드 페이지 작성 설정")
public final class GridGuidPageResponse {
    /** 1부터 시작하는 페이지 번호 */
    @JsonProperty("page_number")
    @Schema(description = "1부터 시작하는 페이지 번호", requiredMode = Schema.RequiredMode.REQUIRED)
    private final int pageNumber;

    /** 저장 순서의 블록별 작성 설정 */
    @Schema(description = "저장 순서의 블록별 작성 설정", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<GuidBlockResponse> blocks;

    /**
     * 저장된 페이지 작성 정보를 순서대로 응답에 담는다.
     *
     * @param page 저장된 작성 페이지
     */
    private GridGuidPageResponse(GridGuidPageVo page) {
        this.pageNumber = page.getPageNumber();
        this.blocks = page.getBlocks().stream().map(GuidBlockResponse::from).toList();
    }

    /**
     * 저장된 페이지의 작성 설정 응답을 만든다.
     *
     * @param page 저장된 작성 페이지
     * @return 페이지별 작성 설정 응답
     */
    public static GridGuidPageResponse from(GridGuidPageVo page) {
        return new GridGuidPageResponse(page);
    }
}

package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.GuidTableVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 저장한 표 정보를 전달한다. */
@Getter
@Schema(description = "저장한 표")
public final class GuidTableResponse {
    /** 페이지 번호 */
    @JsonProperty("page_number")
    @Schema(description = "페이지 번호", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Integer pageNumber;

    /** 블록 식별자 */
    @JsonProperty("block_id")
    @Schema(description = "블록 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Integer blockId;

    /** 머리글 셀 목록. 없으면 빈 배열 */
    @Schema(description = "머리글 셀 목록. 없으면 빈 배열", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<String> header;

    /** 행별 셀 목록. 1~1000행, 1~30열, 머리글과 같은 열 수, 셀당 1만 자, 표 전체 100만 자 이하 */
    @Schema(description = "행별 셀 목록. 1~1000행, 1~30열, 머리글과 같은 열 수, 셀당 1만 자, 표 전체 100만 자 이하", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<List<String>> rows;

    /**
     * 저장한 표 값을 응답에 담는다.
     *
     * @param vo 조회한 값
     */
    private GuidTableResponse(GuidTableVo vo) {
        this.pageNumber = vo.getPageNumber();
        this.blockId = vo.getBlockId();
        this.header = vo.getHeader();
        this.rows = vo.getRows();
    }

    /**
     * 저장한 표 응답을 만든다.
     *
     * @param vo 조회한 값
     * @return 위치가 포함된 응답
     */
    public static GuidTableResponse from(GuidTableVo vo) {
        return new GuidTableResponse(vo);
    }
}

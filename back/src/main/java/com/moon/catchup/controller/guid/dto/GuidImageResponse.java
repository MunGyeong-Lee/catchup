package com.moon.catchup.controller.guid.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.GuidImageVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 저장한 이미지 정보를 전달한다. */
@Getter
@Schema(description = "저장한 이미지")
public final class GuidImageResponse {
    /** 페이지 번호 */
    @JsonProperty("page_number")
    @Schema(description = "페이지 번호", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Integer pageNumber;

    /** 블록 식별자 */
    @JsonProperty("block_id")
    @Schema(description = "블록 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Integer blockId;

    /** 불변 PNG 사본 식별자 */
    @JsonProperty("image_id")
    @Schema(description = "불변 PNG 사본 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    private final UUID imageId;

    /** 대체 설명 */
    @Schema(description = "대체 설명", requiredMode = Schema.RequiredMode.REQUIRED)
    private final String alt;

    /** 가로 픽셀 수 */
    @Schema(description = "가로 픽셀 수", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Integer width;

    /** 세로 픽셀 수 */
    @Schema(description = "세로 픽셀 수", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Integer height;

    /**
     * 저장한 이미지 값을 응답에 담는다.
     *
     * @param vo 조회한 값
     */
    private GuidImageResponse(GuidImageVo vo) {
        this.pageNumber = vo.getPageNumber();
        this.blockId = vo.getBlockId();
        this.imageId = vo.getImageId();
        this.alt = vo.getAlt();
        this.width = vo.getWidth();
        this.height = vo.getHeight();
    }

    /**
     * 저장한 이미지 응답을 만든다.
     *
     * @param vo 조회한 값
     * @return 위치가 포함된 응답
     */
    public static GuidImageResponse from(GuidImageVo vo) {
        return new GuidImageResponse(vo);
    }
}

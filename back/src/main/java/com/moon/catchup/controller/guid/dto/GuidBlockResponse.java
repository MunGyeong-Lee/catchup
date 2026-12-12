package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.GuidBlockVo;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import com.moon.catchup.domain.guid.GuidWritingStyleVo;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 그리드 블록의 작성 설정을 전달한다. */
@Getter
@Schema(description = "그리드 블록의 작성 설정")
public final class GuidBlockResponse {
    /** 블록 식별자 */
    @JsonProperty("block_id")
    @Schema(description = "블록 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    private final int blockId;

    /** 블록의 소재. 저장된 설정이 없으면 null */
    @Schema(description = "블록의 소재. 저장된 설정이 없으면 null", nullable = true)
    private final GuidMaterialsResponse materials;

    /** 블록의 문체. 저장된 설정이 없으면 null */
    @JsonProperty("writing_style")
    @Schema(description = "블록의 문체. 저장된 설정이 없으면 null", nullable = true)
    private final GuidWritingStyleResponse writingStyle;

    /** 블록의 예시. 저장된 예시가 없으면 null */
    @Schema(description = "블록의 예시. 저장된 예시가 없으면 null", nullable = true)
    private final String example;

    /**
     * 저장된 값을 응답 필드에 담는다.
     *
     * @param vo 저장된 작성 정보
     */
    private GuidBlockResponse(GuidBlockVo vo) {
        GuidMaterialsVo materials = vo.getMaterials();
        GuidWritingStyleVo writingStyle = vo.getWritingStyle();

        this.blockId = vo.getBlockId();
        this.materials = materials == null ? null : GuidMaterialsResponse.from(materials);
        this.writingStyle = writingStyle == null ? null : GuidWritingStyleResponse.from(writingStyle);
        this.example = vo.getExample();
    }

    /**
     * 저장된 작성 정보로 응답을 만든다.
     *
     * @param vo 저장된 작성 정보
     * @return 변환한 응답
     */
    public static GuidBlockResponse from(GuidBlockVo vo) {
        return new GuidBlockResponse(vo);
    }
}

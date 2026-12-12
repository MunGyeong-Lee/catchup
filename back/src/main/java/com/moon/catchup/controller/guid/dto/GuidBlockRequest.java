package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;

/** 그리드형 가이드의 블록별 작성 설정을 받는다. */
@Getter
@Schema(description = "그리드형 가이드 블록 작성 설정")
public final class GuidBlockRequest {
    /** 설정을 적용할 템플릿 블록 식별자 */
    @JsonProperty("block_id")
    @Schema(description = "설정을 적용할 템플릿 블록 식별자", minimum = "1",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Positive
    private Integer blockId;

    /** 블록 작성에 사용할 소재 */
    @JsonProperty
    @Schema(description = "블록 작성에 사용할 소재")
    @Valid
    private GuidMaterialsRequest materials;

    /** 블록 작성에 사용할 문체 및 어투 */
    @JsonProperty("writing_style")
    @Schema(description = "블록 작성에 사용할 문체 및 어투")
    @Valid
    private GuidWritingStyleRequest writingStyle;

    /** 블록의 작성 예시 */
    @JsonProperty
    @Schema(description = "블록의 작성 예시")
    private String example;
}

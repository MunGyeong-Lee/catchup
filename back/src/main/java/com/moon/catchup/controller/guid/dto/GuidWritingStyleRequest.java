package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Positive;
import lombok.Getter;

/** 선택한 문체 및 어투와 직접 입력한 문체를 받는다. */
@Getter
@Schema(description = "가이드 문체 및 어투")
public final class GuidWritingStyleRequest {
    /** WRITING_STYLE 범위를 지정한 REFERENCE 소스 식별자 */
    @JsonProperty("source_id")
    @Schema(description = "WRITING_STYLE 범위를 지정한 REFERENCE 소스 식별자", minimum = "1")
    @Positive
    private Long sourceId;

    /** 직접 입력한 문체 및 어투 */
    @JsonProperty("direct_input")
    @Schema(description = "직접 입력한 문체 및 어투")
    private String directInput;
}

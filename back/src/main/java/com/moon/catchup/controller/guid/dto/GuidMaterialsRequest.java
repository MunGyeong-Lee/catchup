package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;

/** 선택한 소재와 직접 입력한 소재를 받는다. */
@Getter
@Schema(description = "가이드 작성 소재")
public final class GuidMaterialsRequest {
    /** 소재로 선택한 기존 소스 식별자 목록 */
    @JsonProperty("source_ids")
    @Schema(description = "소재로 선택한 기존 소스 식별자 목록")
    private List<@NotNull @Positive Long> sourceIds;

    /** 직접 입력한 작성 소재 */
    @JsonProperty("direct_input")
    @Schema(description = "직접 입력한 작성 소재")
    private String directInput;
}

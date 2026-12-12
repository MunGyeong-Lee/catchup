package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

/** 등록된 가이드의 식별자를 전달한다. */
@Getter
@AllArgsConstructor
@Schema(description = "가이드 등록 결과")
public final class GuidCreateResponse {
    /** 등록한 가이드 식별자 */
    @JsonProperty("guid_id")
    @Schema(description = "등록한 가이드 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    private final long guidId;
}

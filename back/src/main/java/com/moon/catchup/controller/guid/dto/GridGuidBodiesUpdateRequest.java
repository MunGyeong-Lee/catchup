package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 그리드 텍스트 블록의 본문 일괄 저장 요청을 담는다. */
@Getter
@Schema(description = "그리드 텍스트 블록의 본문 일괄 저장 요청")
public final class GridGuidBodiesUpdateRequest extends GuidBodiesUpdateRequest {
    /** 같은 가이드에 일괄 저장할 본문 목록 */
    @JsonProperty("bodies")
    @ArraySchema(minItems = 1, arraySchema = @Schema(description = "같은 가이드에 일괄 저장할 본문 목록",
            requiredMode = Schema.RequiredMode.REQUIRED))
    @NotEmpty
    private List<@NotNull @Valid GridGuidBodyItemRequest> bodyList;
}

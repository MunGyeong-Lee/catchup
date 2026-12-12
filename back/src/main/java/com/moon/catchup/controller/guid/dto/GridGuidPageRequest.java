package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;

/** 그리드형 가이드 한 페이지의 블록별 작성 설정을 받는다. */
@Getter
@Schema(description = "그리드형 가이드 페이지 작성 설정")
public final class GridGuidPageRequest {
    /** 설정을 적용할 템플릿 페이지 번호 */
    @JsonProperty("page_number")
    @Schema(description = "설정을 적용할 템플릿 페이지 번호", minimum = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Positive
    private Integer pageNumber;

    /** 해당 페이지의 블록별 작성 설정 목록 */
    @JsonProperty("blocks")
    @Schema(description = "해당 페이지의 블록별 작성 설정 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private List<@Valid @NotNull GuidBlockRequest> blockList;
}

package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 이력서, 경력기술서와 포트폴리오 가이드의 수정 입력을 받는다. */
@Getter
@Schema(description = "그리드형 가이드 수정 요청")
public final class GridGuidUpdateRequest extends GuidUpdateRequest {
    /** 페이지별 그리드 블록 작성 설정 목록 */
    @JsonProperty("pages")
    @Schema(description = "페이지별 그리드 블록 작성 설정 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private List<@Valid @NotNull GridGuidPageRequest> pageList;
}

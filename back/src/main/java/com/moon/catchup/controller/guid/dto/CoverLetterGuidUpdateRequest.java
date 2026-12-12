package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 자기소개서 가이드의 수정 입력을 받는다. */
@Getter
@Schema(description = "자기소개서 가이드 수정 요청")
public final class CoverLetterGuidUpdateRequest extends GuidUpdateRequest {
    /** 페이지별 자기소개서 문항 작성 설정 목록 */
    @JsonProperty("pages")
    @Schema(description = "페이지별 자기소개서 문항 작성 설정 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private List<@Valid @NotNull CoverLetterPageRequest> pageList;
}

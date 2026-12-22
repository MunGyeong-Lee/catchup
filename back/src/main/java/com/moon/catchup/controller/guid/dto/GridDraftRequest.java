package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import lombok.Getter;

/** 템플릿을 사용하지 않는 그리드 문서 작성 조건을 받는다. */
@Getter
@Schema(description = "그리드 문서 시작 설정")
public final class GridDraftRequest extends DocumentDraftRequest {
    /** 그리드 문체 */
    @JsonProperty("writing_style")
    @Schema(description = "그리드 문체")
    @Valid
    private GuidWritingStyleRequest writingStyle;

    /** 그리드 작성 예시 */
    @JsonProperty("example")
    @Schema(description = "그리드 작성 예시")
    private String example;
}

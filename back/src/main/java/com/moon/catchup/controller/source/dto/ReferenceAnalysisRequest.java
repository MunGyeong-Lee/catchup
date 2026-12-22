package com.moon.catchup.controller.source.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 다섯 분석 항목의 수동 편집본을 받는다. */
@Getter
@Schema(description = "레퍼런스 편집본 전체. 사용하지 않는 항목은 빈 문자열")
public final class ReferenceAnalysisRequest {
    /** 레이아웃 */
    @Schema(description = "레이아웃", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Size(max = 1000)
    private String layout;

    /** 문체 및 어투 */
    @Schema(description = "문체 및 어투", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Size(max = 1000)
    private String style;

    /** 정보 순서 */
    @Schema(description = "정보 순서", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Size(max = 1000)
    private String sequence;

    /** 크기 */
    @Schema(description = "크기", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Size(max = 1000)
    private String size;

    /** 색상 */
    @Schema(description = "색상", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Size(max = 1000)
    private String color;
}

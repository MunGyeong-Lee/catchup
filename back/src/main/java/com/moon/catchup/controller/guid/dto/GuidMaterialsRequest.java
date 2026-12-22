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
    /** 지원회사 식별자 */
    @JsonProperty("company_id")
    @Schema(description = "지원회사 식별자")
    @Positive
    private Long companyId;

    /** 선택한 추천 소재 식별자. source_ids의 부분집합 */
    @JsonProperty("recommended_ids")
    @Schema(description = "선택한 추천 소재 식별자. source_ids의 부분집합")
    private List<@NotNull @Positive Long> recommendedIds;

    /** 추천에서 제외한 사실 소스 식별자 */
    @JsonProperty("excluded_source_ids")
    @Schema(description = "추천에서 제외한 사실 소스 식별자")
    private List<@NotNull @Positive Long> excludedIds;

    /** 소재로 선택한 기존 소스 식별자 목록 */
    @JsonProperty("source_ids")
    @Schema(description = "소재로 선택한 기존 소스 식별자 목록")
    private List<@NotNull @Positive Long> sourceIds;

    /** 직접 입력한 작성 소재 */
    @JsonProperty("direct_input")
    @Schema(description = "직접 입력한 작성 소재")
    private String directInput;
}

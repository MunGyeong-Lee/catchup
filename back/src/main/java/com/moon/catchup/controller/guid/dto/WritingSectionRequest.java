package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 사용자가 검토한 위치별 작성 계획을 받는다. */
@Getter
@Schema(description = "위치별 작성 계획")
public class WritingSectionRequest {
    /** 현재 위치에서 선택한 사실 소스 ID 목록 */
    @JsonProperty
    @Schema(description = "현재 위치에서 선택한 사실 소스 ID 목록")
    @NotNull
    private List<@NotNull Long> sourceIds;

    /** 작성 방향 */
    @JsonProperty
    @Schema(description = "작성 방향")
    @NotNull
    @Size(max = 300)
    private String direction;

    /** 문체 */
    @JsonProperty
    @Schema(description = "문체")
    @NotNull
    @Size(max = 300)
    private String tone;

    /** 분량 */
    @JsonProperty
    @Schema(description = "분량")
    @NotNull
    @Size(max = 300)
    private String length;

    /** 부족한 정보 */
    @JsonProperty
    @Schema(description = "부족한 정보")
    @NotNull
    @Size(max = 300)
    private String missing;
}

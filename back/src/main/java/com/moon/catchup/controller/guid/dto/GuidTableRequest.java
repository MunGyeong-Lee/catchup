package com.moon.catchup.controller.guid.dto;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 표 저장 정보를 전달한다. */
@Getter
@Schema(description = "표 저장")
public final class GuidTableRequest extends GuidBlockTargetRequest {
    /** 머리글 셀 목록. 없으면 빈 배열 */
    @Schema(description = "머리글 셀 목록. 없으면 빈 배열", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    @NotNull
    private List<String> header = List.of();

    /** 행별 셀 목록. 1~1000행, 1~30열, 머리글과 같은 열 수, 셀당 1만 자, 표 전체 100만 자 이하 */
    @Schema(description = "행별 셀 목록. 1~1000행, 1~30열, 머리글과 같은 열 수, 셀당 1만 자, 표 전체 100만 자 이하", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private List<List<String>> rows;
}

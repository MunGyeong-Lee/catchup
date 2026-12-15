package com.moon.catchup.controller.guid.dto;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 그리드 저장 위치 정보를 전달한다. */
@Getter
@Schema(description = "그리드 저장 위치")
public class GuidBlockTargetRequest {
    /** 페이지 번호 */
    @JsonProperty("page_number")
    @Schema(description = "페이지 번호", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Positive
    private Integer pageNumber;

    /** 블록 식별자 */
    @JsonProperty("block_id")
    @Schema(description = "블록 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Positive
    private Integer blockId;

    /** 상세 조회의 updated_at 시각 */
    @JsonProperty("expected_updated_at")
    @JsonDeserialize(using = GuidBodiesUpdateRequest.UpdatedAtDeserializer.class)
    @Schema(description = "상세 조회의 updated_at 시각", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private Instant expectedUpdatedAt;
}

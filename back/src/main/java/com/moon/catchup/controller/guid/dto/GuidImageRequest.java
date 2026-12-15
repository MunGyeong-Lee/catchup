package com.moon.catchup.controller.guid.dto;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 첨부 이미지 복사 정보를 전달한다. */
@Getter
@Schema(description = "첨부 이미지 복사")
public final class GuidImageRequest extends GuidBlockTargetRequest {
    /** 복사할 소스 첨부 식별자 */
    @JsonProperty("attachment_id")
    @Schema(description = "복사할 소스 첨부 식별자", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private UUID attachmentId;

    /** 대체 설명 */
    @Schema(description = "대체 설명", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank
    @Size(max = 500)
    private String alt;
}

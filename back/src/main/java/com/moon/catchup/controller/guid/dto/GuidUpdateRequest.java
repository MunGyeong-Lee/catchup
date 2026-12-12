package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.moon.catchup.domain.guid.GuidType;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 가이드 수정 공통 필드를 받고 가이드 유형에 맞는 하위 요청으로 바인딩한다. */
@Getter
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "guid_type", visible = true)
@JsonSubTypes({
        @JsonSubTypes.Type(value = GridGuidUpdateRequest.class, name = "RESUME"),
        @JsonSubTypes.Type(value = GridGuidUpdateRequest.class, name = "CAREER_DESCRIPTION"),
        @JsonSubTypes.Type(value = GridGuidUpdateRequest.class, name = "PORTFOLIO"),
        @JsonSubTypes.Type(value = CoverLetterGuidUpdateRequest.class, name = "COVER_LETTER")
})
@Schema(description = "가이드 유형별 제목 및 작성 설정 수정 요청", discriminatorProperty = "guid_type",
        oneOf = {GridGuidUpdateRequest.class, CoverLetterGuidUpdateRequest.class},
        discriminatorMapping = {
                @DiscriminatorMapping(value = "RESUME", schema = GridGuidUpdateRequest.class),
                @DiscriminatorMapping(value = "CAREER_DESCRIPTION", schema = GridGuidUpdateRequest.class),
                @DiscriminatorMapping(value = "PORTFOLIO", schema = GridGuidUpdateRequest.class),
                @DiscriminatorMapping(value = "COVER_LETTER", schema = CoverLetterGuidUpdateRequest.class)
        })
public abstract sealed class GuidUpdateRequest permits GridGuidUpdateRequest, CoverLetterGuidUpdateRequest {
    /** 저장된 가이드와 일치해야 하는 유형 */
    @JsonProperty("guid_type")
    @Schema(description = "저장된 가이드와 일치해야 하는 유형", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private GuidType guidType;

    /** 가이드 제목 */
    @JsonProperty
    @Schema(description = "가이드 제목", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank
    private String title;
}

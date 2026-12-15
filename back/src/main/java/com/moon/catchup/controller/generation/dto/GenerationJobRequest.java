package com.moon.catchup.controller.generation.dto;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;

/** 생성 범위에 따라 전체 또는 선택 요청으로 바인딩한다. */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "scope", visible = true)
@JsonSubTypes({
        @JsonSubTypes.Type(value = AllGenerationJobRequest.class, name = "ALL"),
        @JsonSubTypes.Type(value = SelectedGenerationJobRequest.class, name = "SELECTED")
})
@Schema(description = "가이드 생성 범위별 요청", discriminatorProperty = "scope",
        oneOf = {AllGenerationJobRequest.class, SelectedGenerationJobRequest.class},
        discriminatorMapping = {
                @DiscriminatorMapping(value = "ALL", schema = AllGenerationJobRequest.class),
                @DiscriminatorMapping(value = "SELECTED", schema = SelectedGenerationJobRequest.class)
        })
public abstract sealed class GenerationJobRequest permits AllGenerationJobRequest, SelectedGenerationJobRequest {
}

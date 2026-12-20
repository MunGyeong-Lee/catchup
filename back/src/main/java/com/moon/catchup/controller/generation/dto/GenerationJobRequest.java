package com.moon.catchup.controller.generation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.Nulls;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;

/** 생성 범위에 따라 전체 또는 선택 요청으로 바인딩한다. */
@Getter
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
    /** 재생성에서 변경 가능한 범위 */
    @JsonProperty("regeneration_mode")
    @JsonSetter(nulls = Nulls.FAIL)
    @Pattern(regexp = "BODY|DESIGN|BLOCKS|ALL")
    @Schema(description = "생략하면 최초 생성. ALL은 전체, 나머지는 선택 범위에서만 지원",
            allowableValues = {"BODY", "DESIGN", "BLOCKS", "ALL"})
    private String regenerationMode;

    /** 재생성에만 적용할 추가 요청 */
    @JsonProperty("instructions")
    @JsonSetter(nulls = Nulls.FAIL)
    @Size(max = 2000)
    @Schema(description = "재생성에 적용하는 추가 지침", maxLength = 2000)
    private String instructions;
}

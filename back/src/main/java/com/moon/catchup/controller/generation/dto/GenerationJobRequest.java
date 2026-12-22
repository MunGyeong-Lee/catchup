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
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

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
    /** 출력 경계를 넘는 작성 블록의 같은 페이지 내 조정 허용 여부 */
    @JsonProperty("allow_layout_adjustment")
    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = PermissionDeserializer.class)
    @Schema(description = "잘리는 자유 배치 블록의 크기·위치 조정 허용. BODY에서는 사용 불가", defaultValue = "false")
    private boolean allowLayoutAdjustment;

    /** 같은 페이지에서 해결되지 않을 때 해당 블록의 새 페이지 이동 허용 여부 */
    @JsonProperty("allow_page_addition")
    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = PermissionDeserializer.class)
    @Schema(description = "배치 조정도 허용하고 기존 페이지에 공간이 없을 때 새 페이지로 이동", defaultValue = "false")
    private boolean allowPageAddition;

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

    /** 문자열이나 숫자의 자동 변환으로 배치 변경에 동의하는 일을 막는다. */
    public static final class PermissionDeserializer extends ValueDeserializer<Boolean> {
        /**
         * JSON 불리언만 읽는다.
         * @param parser 입력 파서
         * @param context 잘못된 타입 처리
         * @return 요청에서 명시한 권한
         */
        @Override
        public Boolean deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.hasToken(JsonToken.VALUE_TRUE)) return true;
            if (parser.hasToken(JsonToken.VALUE_FALSE)) return false;
            return (Boolean) context.handleUnexpectedToken(Boolean.class, parser);
        }
    }
}

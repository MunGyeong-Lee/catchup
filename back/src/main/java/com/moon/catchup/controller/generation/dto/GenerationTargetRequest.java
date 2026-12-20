package com.moon.catchup.controller.generation.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 한 페이지에서 생성할 텍스트 블록 또는 문단 위치를 담는다. */
@Getter
@Schema(description = "block_id와 paragraph_id 중 하나만 지정", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
public final class GenerationTargetRequest {
    /** 페이지 번호 */
    @JsonProperty("page_number")
    @JsonDeserialize(using = PositionDeserializer.class)
    @Schema(description = "1부터 시작하는 페이지 번호", minimum = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Positive
    private Integer pageNumber;

    /** 그리드 텍스트 블록 식별자 */
    @JsonProperty("block_id")
    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = PositionDeserializer.class)
    @Schema(description = "그리드 가이드의 텍스트 블록 ID", minimum = "1")
    @Positive
    private Integer blockId;

    /** 포트폴리오에서 변경할 작성 영역 식별자 */
    @JsonProperty("area_ids")
    @JsonSetter(nulls = Nulls.FAIL)
    @Schema(description = "포트폴리오 AI 블록에서 생성할 중복 없는 영역 ID 목록. 생략하면 블록 전체")
    @Size(min = 1)
    private List<@NotBlank String> areaIds;

    /** 자기소개서 문단 식별자 */
    @JsonProperty("paragraph_id")
    @JsonSetter(nulls = Nulls.FAIL)
    @JsonDeserialize(using = PositionDeserializer.class)
    @Schema(description = "자기소개서의 문단 ID", minimum = "1")
    @Positive
    private Integer paragraphId;

    /**
     * 두 종류의 위치 중 하나만 지정했는지 확인한다.
     * @return 블록 또는 문단 하나를 지정했으면 true
     */
    @JsonIgnore
    @AssertTrue(message = "블록 또는 문단 하나를 지정해 주세요.")
    public boolean isSingleTarget() {
        return this.blockId == null ? this.paragraphId != null && this.areaIds == null : this.paragraphId == null;
    }

    /** 소수점 절삭으로 다른 위치에 생성하는 일을 막기 위해 정수 토큰만 읽는다. */
    public static final class PositionDeserializer extends ValueDeserializer<Integer> {
        /**
         * 위치를 변환 없이 정수로 읽는다.
         * @param parser 입력 파서
         * @param context 잘못된 JSON 타입을 처리할 컨텍스트
         * @return 정수 위치
         */
        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return parser.getIntValue();
            }
            return (Integer) context.handleUnexpectedToken(Integer.class, parser);
        }
    }
}

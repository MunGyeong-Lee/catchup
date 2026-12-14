package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 가이드의 한 텍스트 블록 또는 문단의 본문 저장 요청을 담는다. */
@Getter
@Schema(description = "페이지와 가이드 유형에 맞는 대상 키 하나를 지정하는 본문 저장 요청")
public class GuidBodyUpdateRequest {
    /** 1부터 시작하는 페이지 번호. */
    @JsonProperty("page_number")
    @Schema(description = "1부터 시작하는 페이지 번호", minimum = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Positive
    private Integer pageNumber;

    /** 그리드형 가이드의 텍스트 블록 식별자. */
    @JsonProperty("block_id")
    @JsonSetter(nulls = Nulls.FAIL)
    @Schema(description = "그리드형 가이드에만 필요한 텍스트 블록 식별자", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private Integer blockId;

    /** 자기소개서 가이드의 문단 식별자. */
    @JsonProperty("paragraph_id")
    @JsonSetter(nulls = Nulls.FAIL)
    @Schema(description = "자기소개서 가이드에만 필요한 문단 식별자", requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private Integer paragraphId;

    /** 빈 문자열과 공백을 포함해 그대로 저장할 본문. */
    @JsonDeserialize(using = ContentDeserializer.class)
    @Schema(description = "빈 문자열과 공백을 그대로 저장하는 본문", type = "string",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private String content;

    /**
     * 블록과 문단 중 한 대상만 지정했는지 확인한다.
     *
     * @return 대상 식별자 하나만 입력했는지 여부
     */
    @JsonIgnore
    @AssertTrue(message = "block_id 또는 paragraph_id 중 하나를 입력해 주세요.")
    public boolean isSingleTarget() {
        return (this.blockId == null) != (this.paragraphId == null);
    }

    /** 이 요청의 본문에 Jackson의 숫자와 불리언 문자열 변환을 적용하지 않는다. */
    public static class ContentDeserializer extends ValueDeserializer<String> {
        /**
         * 문자열 토큰을 원문 그대로 읽고 다른 JSON 타입을 거부한다.
         *
         * @param parser 본문 토큰을 읽는 파서
         * @param context 바인딩 오류를 보고할 컨텍스트
         * @return JSON 문자열의 값
         */
        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.hasToken(JsonToken.VALUE_STRING)) {
                return parser.getString();
            }
            return (String) context.handleUnexpectedToken(String.class, parser);
        }
    }
}

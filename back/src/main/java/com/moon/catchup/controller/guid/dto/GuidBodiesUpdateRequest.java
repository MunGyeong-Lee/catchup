package com.moon.catchup.controller.guid.dto;

import java.time.Instant;
import java.time.format.DateTimeParseException;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.moon.catchup.domain.guid.GuidType;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/** 본문 일괄 저장의 공통 필드를 받고 가이드 유형에 맞는 하위 요청으로 바인딩한다. */
@Getter
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "guid_type", visible = true)
@JsonSubTypes({
        @JsonSubTypes.Type(value = GridGuidBodiesUpdateRequest.class, name = "RESUME"),
        @JsonSubTypes.Type(value = GridGuidBodiesUpdateRequest.class, name = "CAREER_DESCRIPTION"),
        @JsonSubTypes.Type(value = GridGuidBodiesUpdateRequest.class, name = "PORTFOLIO"),
        @JsonSubTypes.Type(value = CoverLetterGuidBodiesUpdateRequest.class, name = "COVER_LETTER")
})
@Schema(description = "가이드 유형별 본문 일괄 저장 요청", discriminatorProperty = "guid_type",
        oneOf = {GridGuidBodiesUpdateRequest.class, CoverLetterGuidBodiesUpdateRequest.class},
        discriminatorMapping = {
                @DiscriminatorMapping(value = "RESUME", schema = GridGuidBodiesUpdateRequest.class),
                @DiscriminatorMapping(value = "CAREER_DESCRIPTION", schema = GridGuidBodiesUpdateRequest.class),
                @DiscriminatorMapping(value = "PORTFOLIO", schema = GridGuidBodiesUpdateRequest.class),
                @DiscriminatorMapping(value = "COVER_LETTER", schema = CoverLetterGuidBodiesUpdateRequest.class)
        })
public abstract sealed class GuidBodiesUpdateRequest permits GridGuidBodiesUpdateRequest, CoverLetterGuidBodiesUpdateRequest {
    /** 저장된 가이드와 일치해야 하는 유형 */
    @JsonProperty("guid_type")
    @Schema(description = "저장된 가이드와 일치해야 하는 유형", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private GuidType guidType;

    /** 상세 조회 응답에서 받은 저장 버전의 수정 시각 */
    @JsonProperty("expected_updated_at")
    @JsonDeserialize(using = UpdatedAtDeserializer.class)
    @Schema(description = "상세 응답의 updated_at 값. 소수점 이하 정밀도를 유지해야 함",
            type = "string", format = "date-time", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private Instant expectedUpdatedAt;

    /** 상세 응답과 같은 ISO 8601 문자열을 원래 정밀도의 시각으로 읽는다. */
    public static final class UpdatedAtDeserializer extends ValueDeserializer<Instant> {
        /**
         * 타임스탬프를 숫자로 자동 변환하지 않고 시각 문자열을 파싱한다.
         *
         * @param parser 수정 시각 토큰을 읽는 파서
         * @param context 바인딩 오류를 보고할 컨텍스트
         * @return 파싱한 수정 시각
         */
        @Override
        public Instant deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return (Instant) context.handleUnexpectedToken(Instant.class, parser);
            }
            String updatedAt = parser.getString();
            try {
                return Instant.parse(updatedAt);
            } catch (DateTimeParseException exception) {
                return (Instant) context.handleWeirdStringValue(Instant.class, updatedAt,
                        "expected_updated_at must be an ISO 8601 instant");
            }
        }
    }
}

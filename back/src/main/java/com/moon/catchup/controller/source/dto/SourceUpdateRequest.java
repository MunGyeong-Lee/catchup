package com.moon.catchup.controller.source.dto;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.Nulls;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/**
 * 소스 수정 요청의 공통 입력과 유형별 바인딩을 정의한다.
 *
 * <p>DTO에 선언되지 않은 키는 Jackson에서 거절한다. 선언된 값의 원래 형태는
 * 서비스 검증 순서에 맞춰 형식과 필수 여부를 확인할 수 있도록 보존한다.
 * JSON 본문과 multipart의 source 파트에 동일한 최상위 필드와 필수 입력을 적용한다.
 */
@Getter
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "source_type", visible = true, defaultImpl = SourceUpdateRequest.class)
@JsonSubTypes({
        @JsonSubTypes.Type(value = CareerHistoryUpdateRequest.class, name = "CAREER_HISTORY"),
        @JsonSubTypes.Type(value = ExperienceUpdateRequest.class, name = "EXPERIENCE"),
        @JsonSubTypes.Type(value = CertificationUpdateRequest.class, name = "CERTIFICATION"),
        @JsonSubTypes.Type(value = TargetCompanyUpdateRequest.class, name = "TARGET_COMPANY"),
        @JsonSubTypes.Type(value = ReferenceUpdateRequest.class, name = "REFERENCE"),
        @JsonSubTypes.Type(value = ReferenceUpdateRequest.class, name = "WRITING_STYLE"),
        @JsonSubTypes.Type(value = OtherTextUpdateRequest.class, name = "GUIDE"),
        @JsonSubTypes.Type(value = OtherTextUpdateRequest.class, name = "OTHER_TEXT")
})
@Schema(description = "소스 유형별 수정 요청", discriminatorProperty = "source_type",
        oneOf = {CareerHistoryUpdateRequest.class, ExperienceUpdateRequest.class, CertificationUpdateRequest.class,
                TargetCompanyUpdateRequest.class, ReferenceUpdateRequest.class, OtherTextUpdateRequest.class},
        discriminatorMapping = {
                @DiscriminatorMapping(value = "CAREER_HISTORY", schema = CareerHistoryUpdateRequest.class),
                @DiscriminatorMapping(value = "EXPERIENCE", schema = ExperienceUpdateRequest.class),
                @DiscriminatorMapping(value = "CERTIFICATION", schema = CertificationUpdateRequest.class),
                @DiscriminatorMapping(value = "TARGET_COMPANY", schema = TargetCompanyUpdateRequest.class),
                @DiscriminatorMapping(value = "WRITING_STYLE", schema = ReferenceUpdateRequest.class),
                @DiscriminatorMapping(value = "REFERENCE", schema = ReferenceUpdateRequest.class),
                @DiscriminatorMapping(value = "GUIDE", schema = OtherTextUpdateRequest.class),
                @DiscriminatorMapping(value = "OTHER_TEXT", schema = OtherTextUpdateRequest.class)
        })
public sealed class SourceUpdateRequest
        permits CareerHistoryUpdateRequest, ExperienceUpdateRequest, CertificationUpdateRequest,
                TargetCompanyUpdateRequest, ReferenceUpdateRequest, OtherTextUpdateRequest {
    /** 소스 유형 */
    @JsonProperty("source_type")
    @Schema(description = "소스 유형", requiredMode = Schema.RequiredMode.REQUIRED,
            allowableValues = {"CAREER_HISTORY", "EXPERIENCE", "CERTIFICATION",
                    "TARGET_COMPANY", "REFERENCE", "WRITING_STYLE", "GUIDE", "OTHER_TEXT"})
    private String sourceType;

    /** 공통 소스 이름 */
    @JsonProperty
    @Schema(description = "공통 소스 이름", type = "string", requiredMode = Schema.RequiredMode.REQUIRED)
    private Object name;

    /** 저장 후 유지할 기존 첨부 식별자 목록 */
    @JsonProperty("attachment_ids")
    @JsonSetter(contentNulls = Nulls.FAIL)
    @Schema(description = "유지할 기존 첨부 식별자 목록. 빈 목록이면 기존 첨부를 모두 제거합니다.",
            requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "유지할 첨부 파일 목록을 보내 주세요.")
    private List<UUID> attachmentIds;

    /**
     * 최상위 상세 입력을 기존 내부 검증 및 저장 모델에 연결한다.
     *
     * @return 유형별 입력을 담은 변경 가능한 맵
     */
    public Map<String, Object> toDetails() {
        Map<String, Object> details = new HashMap<>();
        addDetails(details);
        return details;
    }

    /**
     * 선언된 유형별 필드를 내부 상세 입력에 추가한다.
     *
     * @param details 요청 검증에 사용할 상세 입력
     */
    protected void addDetails(Map<String, Object> details) {
        // 유형을 바인딩하지 못한 요청은 서비스에서 소스 유형 오류로 처리한다.
    }
}

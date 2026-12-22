package com.moon.catchup.controller.guid.dto;

import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.moon.catchup.controller.template.dto.WritingScopeRequest;
import com.moon.catchup.domain.guid.GuidType;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;

/** 가이드 등록 공통 필드를 받고 가이드 유형에 맞는 하위 요청으로 바인딩한다. */
@Getter
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "guid_type", visible = true)
@JsonSubTypes({
        @JsonSubTypes.Type(value = GridGuidCreateRequest.class, name = "RESUME"),
        @JsonSubTypes.Type(value = GridGuidCreateRequest.class, name = "CAREER_DESCRIPTION"),
        @JsonSubTypes.Type(value = GridGuidCreateRequest.class, name = "PORTFOLIO"),
        @JsonSubTypes.Type(value = CoverLetterGuidCreateRequest.class, name = "COVER_LETTER")
})
@Schema(description = "가이드 유형별 등록 요청", discriminatorProperty = "guid_type",
        oneOf = {GridGuidCreateRequest.class, CoverLetterGuidCreateRequest.class},
        discriminatorMapping = {
                @DiscriminatorMapping(value = "RESUME", schema = GridGuidCreateRequest.class),
                @DiscriminatorMapping(value = "CAREER_DESCRIPTION", schema = GridGuidCreateRequest.class),
                @DiscriminatorMapping(value = "PORTFOLIO", schema = GridGuidCreateRequest.class),
                @DiscriminatorMapping(value = "COVER_LETTER", schema = CoverLetterGuidCreateRequest.class)
        })
public abstract sealed class GuidCreateRequest permits GridGuidCreateRequest, CoverLetterGuidCreateRequest {
    /** 새 문서에 적용할 개인 설정의 조회 버전 */
    @JsonProperty("preference_revision")
    @Schema(description = "생략하면 현재 기본값을 복사한다. 화면과 다른 버전은 409. 템플릿은 직접 선택한 경로를 유지한다.")
    private UUID preferenceRevision;

    /** 미지정 위치의 사실 후보 자동 선택 여부 */
    @JsonProperty("auto_materials")
    @Schema(description = "소재를 생략한 위치에 본인 사실 후보 최대 3개를 연결한다. 명시한 빈 목록과 직접 입력은 유지한다.",
            defaultValue = "false")
    private boolean autoMaterials;

    /** 작성할 가이드 유형 */
    @JsonProperty("guid_type")
    @Schema(description = "작성할 가이드 유형", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private GuidType guidType;

    /** 작성 구조를 가져올 템플릿 식별자 */
    @JsonProperty("template_id")
    @Schema(description = "작성 구조를 가져올 템플릿 식별자", minimum = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Positive
    private Long templateId;

    /** 가이드 제목 */
    @JsonProperty
    @Schema(description = "가이드 제목", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotBlank
    private String title;

    /** 범위별 작성 설정 */
    @JsonProperty("writing_settings")
    @Schema(description = "global, b{블록ID}, p{소제목ID}_{문단번호}별 설정. 생략하면 기존 값 유지, 빈 객체는 초기화")
    private Map<String, WritingScopeRequest> writingSettings;
}

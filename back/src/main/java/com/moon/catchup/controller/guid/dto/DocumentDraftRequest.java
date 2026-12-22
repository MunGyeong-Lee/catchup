package com.moon.catchup.controller.guid.dto;

import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.moon.catchup.controller.template.dto.WritingScopeRequest;
import com.moon.catchup.domain.guid.GuidType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 템플릿 없는 새 문서의 공통 작성 조건을 받는다. */
@Getter
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "guid_type", visible = true)
@JsonSubTypes({
        @JsonSubTypes.Type(value = GridDraftRequest.class, name = "RESUME"),
        @JsonSubTypes.Type(value = GridDraftRequest.class, name = "CAREER_DESCRIPTION"),
        @JsonSubTypes.Type(value = GridDraftRequest.class, name = "PORTFOLIO"),
        @JsonSubTypes.Type(value = CoverLetterDraftRequest.class, name = "COVER_LETTER")
})
@Schema(description = "문서 유형만 필수인 독립 문서", discriminatorProperty = "guid_type",
        oneOf = {GridDraftRequest.class, CoverLetterDraftRequest.class})
public abstract sealed class DocumentDraftRequest permits GridDraftRequest, CoverLetterDraftRequest {
    /** 새 문서에 적용할 개인 설정의 조회 버전 */
    @JsonProperty("preference_revision")
    @Schema(description = "생략하면 현재 기본값을 복사한다. 화면과 다른 버전은 409. 템플릿은 직접 선택한 경로를 유지한다.")
    private UUID preferenceRevision;

    /** 미지정 위치의 사실 후보 자동 선택 여부 */
    @JsonProperty("auto_materials")
    @Schema(description = "소재를 생략한 위치에 본인 사실 후보 최대 3개를 연결한다. 명시한 빈 목록과 직접 입력은 유지한다.",
            defaultValue = "true")
    private boolean autoMaterials = true;

    /** 문서 유형 */
    @JsonProperty("guid_type")
    @Schema(description = "문서 유형", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private GuidType guidType;

    /** AI 없이 직접 작성할지 여부 */
    @JsonProperty("manual")
    @Schema(description = "true이면 AI 호출 없이 단일 항목으로 시작", defaultValue = "false")
    private boolean manual;

    /** 빈 제목은 문서 유형으로 대체 */
    @JsonProperty("title")
    @Schema(description = "빈 제목은 문서 유형으로 대체")
    private String title;

    /** 항목에 공통 적용할 소재와 지원회사 */
    @JsonProperty("materials")
    @Schema(description = "항목에 공통 적용할 소재와 지원회사")
    @Valid
    private GuidMaterialsRequest materials;

    /** 전체 및 첫 위치 작성 조건 */
    @JsonProperty("writing_settings")
    @Schema(description = "전체 및 첫 위치 작성 조건")
    private Map<String, WritingScopeRequest> writingSettings;
}

package com.moon.catchup.controller.guid.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Getter;

/** 자기소개서 가이드 한 페이지의 문항과 문단별 작성 설정을 받는다. */
@Getter
@Schema(description = "자기소개서 가이드 페이지 작성 설정")
public final class CoverLetterPageRequest {
    /** 설정을 적용할 템플릿 페이지 번호 */
    @JsonProperty("page_number")
    @Schema(description = "설정을 적용할 템플릿 페이지 번호", minimum = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    @Positive
    private Integer pageNumber;

    /** 자기소개서 문항 원문 */
    @JsonProperty
    @Schema(description = "자기소개서 문항 원문")
    private String question;

    /** 문항에 사용할 소재 */
    @JsonProperty
    @Schema(description = "문항에 사용할 소재")
    @Valid
    private GuidMaterialsRequest materials;

    /** 문항 전체의 작성 가이드 및 주의사항 */
    @JsonProperty
    @Schema(description = "문항 전체의 작성 가이드 및 주의사항")
    private String guidelines;

    /** 해당 페이지의 문단별 작성 설정 목록 */
    @JsonProperty("paragraphs")
    @Schema(description = "해당 페이지의 문단별 작성 설정 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private List<@Valid @NotNull CoverLetterParagraphRequest> paragraphList;
}

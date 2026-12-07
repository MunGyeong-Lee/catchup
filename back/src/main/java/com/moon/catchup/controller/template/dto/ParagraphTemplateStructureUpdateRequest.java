package com.moon.catchup.controller.template.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 교체할 문단형 템플릿의 문항별 페이지를 받는다. */
@Getter
@Schema(description = "문단형 템플릿 수정 구조")
public final class ParagraphTemplateStructureUpdateRequest {
    /** 표시 순서의 전체 문항 페이지 목록 */
    @JsonProperty
    @Schema(description = "문항 페이지 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull(message = "필수 입력 항목입니다.")
    private List<@NotNull(message = "필수 입력 항목입니다.") @Valid Page> pages;


    /** 문항의 소제목 식별자와 표시 순서대로 나열한 문단 번호를 받는다. */
    @Getter
    @Schema(name = "ParagraphTemplatePageUpdateRequest")
    public static final class Page {
        /** 소제목 자리 식별자 */
        @JsonProperty("heading_id")
        @Schema(description = "문항의 소제목 자리 식별자", requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1")
        @NotNull(message = "필수 입력 항목입니다.")
        private Integer headingId;

        /** 1부터 이어지는 문단 번호 목록 */
        @JsonProperty("paragraph_ids")
        @Schema(description = "표시 순서에 따른 문단 번호 목록", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "필수 입력 항목입니다.")
        private List<@NotNull(message = "필수 입력 항목입니다.") Integer> paragraphIds;
    }
}

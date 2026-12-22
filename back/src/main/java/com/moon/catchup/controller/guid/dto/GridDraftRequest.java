package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import lombok.Getter;

/** 템플릿을 사용하지 않는 그리드 문서 작성 조건을 받는다. */
@Getter
@Schema(description = "그리드 문서 시작 설정")
public final class GridDraftRequest extends DocumentDraftRequest {
    /** 초안 디자인 요청 */
    @JsonProperty("design_brief")
    @Schema(description = "비우면 작성 계획에 맞춰 공통 서식을 설계합니다.")
    private String designBrief;

    /** 두 열 배치 선택 */
    @JsonProperty("two_columns")
    @Schema(description = "AI 초안의 빈 블록을 두 열로 배치합니다.", defaultValue = "false")
    private boolean twoColumns;

    /** 프로젝트 블록 반복 허용 */
    @JsonProperty("repeat_projects")
    @Schema(description = "AI 초안의 프로젝트 블록을 선택한 경험별로 나눕니다.", defaultValue = "false")
    private boolean repeatProjects;

    /** 그리드 문체 */
    @JsonProperty("writing_style")
    @Schema(description = "그리드 문체")
    @Valid
    private GuidWritingStyleRequest writingStyle;

    /** 그리드 작성 예시 */
    @JsonProperty("example")
    @Schema(description = "그리드 작성 예시")
    private String example;
}

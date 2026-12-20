package com.moon.catchup.controller.guid.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

/** 이력서, 경력기술서와 포트폴리오 가이드의 등록 입력을 받는다. */
@Getter
@Schema(description = "그리드형 가이드 등록 요청")
public final class GridGuidCreateRequest extends GuidCreateRequest {
    /** 페이지별 그리드 블록 작성 설정 목록 */
    @JsonProperty("pages")
    @Schema(description = "페이지별 그리드 블록 작성 설정 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    @NotNull
    private List<@Valid @NotNull GridGuidPageRequest> pageList;

    /** 템플릿 원본에 영향을 주지 않는 가이드별 디자인 */
    @Schema(description = "페이지 번호별 디자인. 첫 페이지에 designBrief, 각 블록에 designRequest와 areas를 지정합니다.")
    private Map<Integer, @NotNull Map<String, Object>> designs;
}

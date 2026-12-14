package com.moon.catchup.controller.guid.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 가이드에서 직접 편집할 수 있는 한 블록 또는 문단의 저장된 본문을 전달한다. */
@Getter
@Schema(description = "페이지와 블록 또는 문단 식별자로 구분하는 저장된 본문")
public final class GuidBodyResponse {
    /** 1부터 시작하는 페이지 번호 */
    @JsonProperty("page_number")
    @Schema(description = "1부터 시작하는 페이지 번호", minimum = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private final int pageNumber;

    /** 그리드 가이드의 텍스트 블록 식별자 */
    @JsonProperty("block_id")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "그리드 가이드에서만 반환하는 텍스트 블록 식별자", minimum = "1")
    private final Integer blockId;

    /** 자기소개서 가이드의 문단 식별자 */
    @JsonProperty("paragraph_id")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(description = "자기소개서 가이드에서만 반환하는 문단 식별자", minimum = "1")
    private final Integer paragraphId;

    /** 빈 문자열과 공백을 포함한 저장된 본문 */
    @Schema(description = "빈 문자열과 공백을 포함한 저장된 본문", requiredMode = Schema.RequiredMode.REQUIRED)
    private final String content;

    /**
     * 저장된 위치와 본문을 가이드 유형에 맞게 초기화한다.
     *
     * @param body 저장된 본문
     * @param guidType 가이드 유형
     */
    private GuidBodyResponse(GuidBodyVo body, GuidType guidType) {
        this.pageNumber = body.getPageNumber();
        this.blockId = guidType == GuidType.COVER_LETTER ? null : body.getTargetId();
        this.paragraphId = guidType == GuidType.COVER_LETTER ? body.getTargetId() : null;
        this.content = body.getText();
    }

    /**
     * 저장된 본문을 상세 응답 항목으로 변환한다.
     *
     * @param body 저장된 본문
     * @param guidType 가이드 유형
     * @return 위치와 저장된 문자열을 담은 본문 항목
     */
    public static GuidBodyResponse from(GuidBodyVo body, GuidType guidType) {
        return new GuidBodyResponse(body, guidType);
    }
}

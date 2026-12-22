package com.moon.catchup.controller.source.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

/** 레퍼런스 등록의 유형별 입력을 받는다. */
@Getter
@Schema(description = "레퍼런스 소스 등록 요청")
public final class ReferenceRegisterRequest extends SourceRegisterRequest {
    /** 참고 본문 */
    @JsonProperty
    @Schema(description = "참고 본문", type = "string")
    private Object content;

    /** 참고 범위 목록 */
    @JsonProperty("reference_scopes")
    @Schema(description = "생략하면 AUTO 단독. 직접 지정 시 LAYOUT, STRUCTURE, WRITING_STYLE, VISUAL_STYLE 중 하나 이상")
    private List<String> referenceScopes;

    /**
     * 레퍼런스 등록의 최상위 입력을 상세 저장 키에 연결한다.
     *
     * @param details 요청 검증에 사용할 상세 입력
     */
    @Override
    protected void addDetails(Map<String, Object> details) {
        details.put("content", this.content);
        details.put("referenceScopes", this.referenceScopes);
    }
}
